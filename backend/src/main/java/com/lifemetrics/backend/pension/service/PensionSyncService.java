package com.lifemetrics.backend.pension.service;

import com.lifemetrics.backend.pension.entity.PensionNumber;
import com.lifemetrics.backend.pension.repository.PensionRepository;
import com.lifemetrics.backend.pension.service.PensionResultParser.ParsedRound;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Connection;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.nio.charset.Charset;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * 연금복권720+ 당첨번호 동기화.
 *
 * <p>DB 에 없는 회차를 "회차 → 추첨일" 계산({@link PensionDrawCalendar})으로 정확히 알아낸 뒤, 그 회차만 받아 온다.
 * <ol>
 *   <li>결과 페이지 {@code /pt720/result} 를 한 번 받아 슬라이드에 있는 회차를 채운다.</li>
 *   <li>남은 회차는 {@code /gameResult.do?method=win720&Round=N} 회차별 페이지로 하나씩 받는다.</li>
 * </ol>
 * draw_date 는 페이지 값이 아니라 회차로 계산한 yyyy-MM-dd 로 저장한다.
 */
@Slf4j
@Service
public class PensionSyncService {

    static final String RESULT_URL = "https://www.dhlottery.co.kr/pt720/result";
    static final String ROUND_URL = "https://www.dhlottery.co.kr/gameResult.do?method=win720&Round=";
    private static final String ROUND_REFERER = "https://www.dhlottery.co.kr/gameResult.do?method=win720";
    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    /** 회차별 페이지가 연속으로 이만큼 실패하면 그 주소가 막힌 것으로 보고 멈춘다. */
    static final int MAX_CONSECUTIVE_FAILURES = 5;

    private final PensionRepository pensionRepository;
    private final Clock clock;
    private final long requestDelayMs;

    @Autowired
    public PensionSyncService(PensionRepository pensionRepository) {
        this(pensionRepository, Clock.system(KST), 300);
    }

    PensionSyncService(PensionRepository pensionRepository, Clock clock, long requestDelayMs) {
        this.pensionRepository = pensionRepository;
        this.clock = clock;
        this.requestDelayMs = requestDelayMs;
    }

    /** 한 번 동기화한 결과. */
    public record SyncResult(int expectedLatestRound, int missingBefore, int saved, List<Integer> stillMissing) {
    }

    /** 최신 동기화: DB 최신 회차 다음부터 지금 나와 있어야 할 회차까지. (스케줄러·POST /api/pension/sync) */
    public SyncResult syncAll() {
        int expected = expectedLatestRound();
        int dbLatest = pensionRepository.findLatestRound().map(PensionNumber::getRoundNumber).orElse(0);
        Set<Integer> missing = new TreeSet<>();
        for (int r = dbLatest + 1; r <= expected; r++) missing.add(r);
        log.info("🎰 연금복권 동기화: DB 최신 {}회, 나와 있어야 할 최신 {}회, 받을 회차 {}개", dbLatest, expected, missing.size());
        return fill(expected, missing);
    }

    /** 백필: 1회부터 지금 나와 있어야 할 회차까지 DB 에 없는 회차를 모두. (POST /api/pension/backfill) */
    public SyncResult backfillAllRounds() {
        int expected = expectedLatestRound();
        Set<Integer> existing = pensionRepository.findAllRoundNumbers();
        Set<Integer> missing = new TreeSet<>();
        for (int r = 1; r <= expected; r++) {
            if (!existing.contains(r)) missing.add(r);
        }
        log.info("🎰 연금복권 백필: 1~{}회 중 빈 회차 {}개 {}", expected, missing.size(), preview(missing));
        return fill(expected, missing);
    }

    int expectedLatestRound() {
        return PensionDrawCalendar.latestReleasedRound(LocalDateTime.now(clock));
    }

    private SyncResult fill(int expected, Set<Integer> missing) {
        int before = missing.size();
        int saved = 0;
        if (missing.isEmpty()) {
            return new SyncResult(expected, 0, 0, List.of());
        }

        // 1) 결과 페이지 슬라이드
        Document resultPage = fetchResultPage();
        if (resultPage != null) {
            List<ParsedRound> slides = PensionResultParser.parseResultSlides(resultPage);
            log.info("📄 {} 에서 회차 {}개 읽음 {}", RESULT_URL, slides.size(),
                    slides.stream().map(ParsedRound::round).toList());
            for (ParsedRound r : slides) {
                if (missing.contains(r.round()) && save(r)) {
                    missing.remove(r.round());
                    saved++;
                }
            }
        }

        // 2) 남은 회차는 회차별 페이지로
        int consecutiveFailures = 0;
        for (Integer round : List.copyOf(missing)) {
            if (consecutiveFailures >= MAX_CONSECUTIVE_FAILURES) {
                log.warn("⚠️ 회차별 페이지가 {}번 연속 실패해 중단 ({}회부터 남음)", consecutiveFailures, round);
                break;
            }
            sleepBetweenRequests();
            Document page = fetchRoundPage(round);
            ParsedRound r = page == null ? null : PensionResultParser.parseGameResultPage(page, round);
            if (r != null && save(r)) {
                missing.remove(round);
                saved++;
                consecutiveFailures = 0;
            } else {
                log.warn("⚠️ {}회 회차별 페이지에서 결과를 읽지 못함", round);
                consecutiveFailures++;
            }
        }

        List<Integer> still = List.copyOf(missing);
        log.info("📈 연금복권 동기화 끝: 저장 {}개, 남은 빈 회차 {}개 {}", saved, still.size(), preview(missing));
        return new SyncResult(expected, before, saved, still);
    }

    private boolean save(ParsedRound r) {
        try {
            if (pensionRepository.findByRoundNumber(r.round()).isPresent()) return false;
            pensionRepository.save(PensionNumber.builder()
                    .roundNumber(r.round())
                    .winningJo(r.jo())
                    .winningNumbers(r.winningNumbers())
                    .bonusNumber(r.bonus())
                    .drawDate(PensionDrawCalendar.drawDateText(r.round()))
                    .build());
            log.info("✅ 연금복권 {}회 저장: {}조 {} 보너스 {}", r.round(), r.jo(), r.numbers(), r.bonus());
            return true;
        } catch (Exception e) {
            log.error("❌ 연금복권 {}회 저장 실패: {}", r.round(), e.getMessage());
            return false;
        }
    }

    /** /pt720/result (UTF-8). 실패하면 null. */
    Document fetchResultPage() {
        try {
            return Jsoup.connect(RESULT_URL)
                    .userAgent(USER_AGENT)
                    .header("Accept-Language", "ko-KR,ko;q=0.9,en-US;q=0.8,en;q=0.7")
                    .header("Referer", "https://www.dhlottery.co.kr/")
                    .timeout(10000)
                    .get();
        } catch (Exception e) {
            log.error("❌ {} 요청 실패: {}", RESULT_URL, e.getMessage());
            return null;
        }
    }

    /** /gameResult.do?method=win720&Round=N. 문자셋이 응답에 없으면 EUC-KR 로 읽는다. 실패하면 null. */
    Document fetchRoundPage(int round) {
        String url = ROUND_URL + round;
        try {
            Connection.Response resp = Jsoup.connect(url)
                    .userAgent(USER_AGENT)
                    .header("Accept-Language", "ko-KR,ko;q=0.9,en-US;q=0.8,en;q=0.7")
                    .header("Referer", ROUND_REFERER)
                    .timeout(10000)
                    .execute();
            String cs = resp.charset();
            Charset charset = cs != null && Charset.isSupported(cs) ? Charset.forName(cs) : Charset.forName("EUC-KR");
            return Jsoup.parse(new String(resp.bodyAsBytes(), charset), url);
        } catch (Exception e) {
            log.error("❌ {} 요청 실패: {}", url, e.getMessage());
            return null;
        }
    }

    private void sleepBetweenRequests() {
        if (requestDelayMs <= 0) return;
        try {
            Thread.sleep(requestDelayMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String preview(Set<Integer> rounds) {
        if (rounds.size() <= 20) return rounds.toString();
        return rounds.stream().limit(20).toList() + " …";
    }
}
