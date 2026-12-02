package com.lifemetrics.backend.pension.service;

import com.lifemetrics.backend.pension.entity.PensionNumber;
import com.lifemetrics.backend.pension.repository.PensionRepository;
import com.lifemetrics.backend.pension.service.PensionResultParser.ParsedRound;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.*;

class PensionSyncServiceTest {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    // ---- 회차 ↔ 날짜 ----

    @Test
    void drawDate_회차기준() {
        assertThat(PensionDrawCalendar.drawDate(1)).isEqualTo(LocalDate.of(2020, 5, 7));
        assertThat(PensionDrawCalendar.drawDateText(332)).isEqualTo("2026-09-10");
        assertThat(PensionDrawCalendar.drawDateText(343)).isEqualTo("2026-11-26");
    }

    @Test
    void latestReleasedRound_목요일20시기준() {
        assertThat(PensionDrawCalendar.latestReleasedRound(LocalDateTime.of(2026, 12, 2, 12, 0))).isEqualTo(343);
        assertThat(PensionDrawCalendar.latestReleasedRound(LocalDateTime.of(2026, 12, 3, 19, 30))).isEqualTo(343);
        assertThat(PensionDrawCalendar.latestReleasedRound(LocalDateTime.of(2026, 12, 3, 20, 0))).isEqualTo(344);
        assertThat(PensionDrawCalendar.latestReleasedRound(LocalDateTime.of(2026, 12, 4, 20, 0))).isEqualTo(344);
        assertThat(PensionDrawCalendar.latestReleasedRound(LocalDateTime.of(2020, 5, 6, 12, 0))).isEqualTo(0);
    }

    // ---- 파서 ----

    static String slide(int round, String joHtml, String first, String bonus) {
        StringBuilder sb = new StringBuilder("<div class='swiper-slide'><span class='psltEpsd'>" + round + "회차</span>");
        sb.append("<div class='result-wfBall'>").append(joHtml);
        for (char c : first.toCharArray()) sb.append("<span class='wf-ball wf-").append(c).append("'>").append(c).append("</span>");
        sb.append("</div><div class='result-wfBall'><span class='bonus-label'>각조</span>");
        for (char c : bonus.toCharArray()) sb.append("<span class='wf-ball'>").append(c).append("</span>");
        return sb.append("</div></div>").toString();
    }

    @Test
    void parseResultSlides_새결과페이지() {
        Document doc = Jsoup.parse("<div class='swiper-wrapper'>"
                + slide(343, "<span class='wf-ball pension-jo'>4조</span>", "039582", "715304")
                + slide(342, "<span class='pension-jo'><em>2</em>조</span>", "123456", "000001")
                + "<div class='swiper-slide'>광고</div></div>");
        List<ParsedRound> rounds = PensionResultParser.parseResultSlides(doc);
        assertThat(rounds).containsExactly(
                new ParsedRound(343, 4, "039582", "715304"),
                new ParsedRound(342, 2, "123456", "000001"));
        assertThat(rounds.get(0).winningNumbers()).isEqualTo("4039582");
    }

    static String gameResultHtml(int shownRound, String first7, String bonus6) {
        StringBuilder sb = new StringBuilder("<div class='win_result'><h4><strong>" + shownRound + "회</strong> 당첨결과</h4>"
                + "<p class='desc'>(2026년 11월 26일 추첨)</p><div class='win_num_wrap'><div class='num'>");
        for (char c : first7.toCharArray()) sb.append("<span class='num al720_color").append(c).append("'>").append(c).append("</span>");
        sb.append("<span>조</span></div></div><div class='win_num_wrap'><div class='num'><span>각</span>");
        for (char c : bonus6.toCharArray()) sb.append("<span>").append(c).append("</span>");
        return sb.append("</div></div></div>").toString();
    }

    @Test
    void parseGameResultPage_회차별페이지() {
        Document doc = Jsoup.parse(gameResultHtml(343, "4039582", "715304"));
        assertThat(PensionResultParser.parseGameResultPage(doc, 343))
                .isEqualTo(new ParsedRound(343, 4, "039582", "715304"));
        // 없는 회차를 요청해 다른(최신) 회차가 보이면 버린다
        assertThat(PensionResultParser.parseGameResultPage(doc, 344)).isNull();
        assertThat(PensionResultParser.parseGameResultPage(Jsoup.parse("<html></html>"), 343)).isNull();
    }

    // ---- 동기화 ----

    /** 네트워크 대신 미리 준비한 HTML 을 돌려주는 서비스. */
    static class FakeService extends PensionSyncService {
        Document resultPage;
        final Map<Integer, Document> roundPages = new HashMap<>();
        final List<Integer> requestedRounds = new ArrayList<>();

        FakeService(PensionRepository repo, LocalDateTime nowKst) {
            super(repo, Clock.fixed(nowKst.atZone(KST).toInstant(), KST), 0);
        }

        @Override
        Document fetchResultPage() {
            return resultPage;
        }

        @Override
        Document fetchRoundPage(int round) {
            requestedRounds.add(round);
            return roundPages.get(round);
        }
    }

    static PensionRepository repoWith(Set<Integer> existing, List<PensionNumber> saved) {
        PensionRepository repo = mock(PensionRepository.class);
        Set<Integer> all = new TreeSet<>(existing);
        when(repo.findAllRoundNumbers()).thenAnswer(inv -> new HashSet<>(all));
        when(repo.findLatestRound()).thenAnswer(inv -> all.isEmpty() ? Optional.empty()
                : Optional.of(PensionNumber.builder().roundNumber(((TreeSet<Integer>) all).last()).build()));
        when(repo.findByRoundNumber(anyInt())).thenAnswer(inv -> all.contains((Integer) inv.getArgument(0))
                ? Optional.of(new PensionNumber()) : Optional.empty());
        when(repo.save(any(PensionNumber.class))).thenAnswer(inv -> {
            PensionNumber p = inv.getArgument(0);
            all.add(p.getRoundNumber());
            saved.add(p);
            return p;
        });
        return repo;
    }

    @Test
    void syncAll_DB최신다음부터_계산된최신까지만_채운다() {
        Set<Integer> existing = new HashSet<>();
        for (int r = 1; r <= 341; r++) existing.add(r);
        List<PensionNumber> saved = new ArrayList<>();
        FakeService svc = new FakeService(repoWith(existing, saved), LocalDateTime.of(2026, 12, 2, 12, 0));
        svc.resultPage = Jsoup.parse(slide(343, "<span class='pension-jo'>4조</span>", "039582", "715304")
                + slide(341, "<span class='pension-jo'>1조</span>", "111111", "222222"));
        svc.roundPages.put(342, Jsoup.parse(gameResultHtml(342, "2123456", "000001")));

        PensionSyncService.SyncResult result = svc.syncAll();

        assertThat(result.expectedLatestRound()).isEqualTo(343);
        assertThat(result.saved()).isEqualTo(2);
        assertThat(result.stillMissing()).isEmpty();
        assertThat(svc.requestedRounds).containsExactly(342); // 343 은 결과 페이지에서 채움
        assertThat(saved).extracting(PensionNumber::getRoundNumber).containsExactly(343, 342);
        PensionNumber r343 = saved.get(0);
        assertThat(r343.getWinningJo()).isEqualTo(4);
        assertThat(r343.getWinningNumbers()).isEqualTo("4039582");
        assertThat(r343.getBonusNumber()).isEqualTo("715304");
        assertThat(r343.getDrawDate()).isEqualTo("2026-11-26");
        assertThat(saved.get(1).getDrawDate()).isEqualTo("2026-11-19");
    }

    @Test
    void syncAll_빈회차없으면_요청하지않는다() {
        Set<Integer> existing = new HashSet<>();
        for (int r = 1; r <= 343; r++) existing.add(r);
        FakeService svc = new FakeService(repoWith(existing, new ArrayList<>()), LocalDateTime.of(2026, 12, 2, 12, 0));
        PensionSyncService.SyncResult result = svc.syncAll();
        assertThat(result.missingBefore()).isZero();
        assertThat(svc.requestedRounds).isEmpty();
    }

    @Test
    void backfill_중간빈회차까지_채우고_연속실패하면_멈춘다() {
        Set<Integer> existing = new HashSet<>();
        for (int r = 1; r <= 332; r++) if (r != 100) existing.add(r);
        List<PensionNumber> saved = new ArrayList<>();
        FakeService svc = new FakeService(repoWith(existing, saved), LocalDateTime.of(2026, 12, 2, 12, 0));
        svc.resultPage = null; // 결과 페이지 실패
        svc.roundPages.put(100, Jsoup.parse(gameResultHtml(100, "3000100", "123123")));
        svc.roundPages.put(333, Jsoup.parse(gameResultHtml(333, "5333333", "999999")));
        // 334~343 은 응답 없음

        PensionSyncService.SyncResult result = svc.backfillAllRounds();

        assertThat(result.missingBefore()).isEqualTo(12); // 100, 333~343
        assertThat(saved).extracting(PensionNumber::getRoundNumber).containsExactly(100, 333);
        assertThat(svc.requestedRounds).containsExactly(100, 333, 334, 335, 336, 337, 338);
        assertThat(result.stillMissing()).containsExactly(334, 335, 336, 337, 338, 339, 340, 341, 342, 343);
    }
}
