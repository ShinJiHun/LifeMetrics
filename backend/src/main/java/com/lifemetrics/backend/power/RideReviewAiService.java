package com.lifemetrics.backend.power;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lifemetrics.backend.service.ClaudeClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 라이딩 목표 화면 "과거 기록 vs 목표" 패널의 AI 분석.
 * 라이딩 1회의 파워·심박·케이던스 기록을 목표치와 비교해, 지표마다 무엇이 부족했는지와 그 지표의 뜻을
 * 초보자도 이해하게 풀어서 JSON 으로 받는다. 같은 라이딩·같은 목표면 서버 메모리에 캐시(호출 비용 절약).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RideReviewAiService {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    static final Set<String> VERDICTS = Set.of("good", "near", "short", "na");

    private final PowerProfileService powerService;
    private final RideGoalService goalService;
    private final ClaudeClient claudeClient;
    private final ObjectMapper objectMapper;
    private final Map<String, Review> cache = new ConcurrentHashMap<>();

    /** 화면에서 보내는 비교 기준 (진행 중 목표 또는 입력 중인 값) */
    public record Targets(String label, Integer ftp, Double weight, Integer cadence,
                          String startDate, String targetDate, Integer startFtp) {}

    public record Metric(String metric, String verdict, String gap, String meaning, String reason, String tip) {}

    public record Review(String rideType, String summary, List<Metric> metrics, List<String> takeaways,
                         List<String> studyTerms) {}

    static final String SYSTEM_PROMPT = """
            당신은 장거리 로드 사이클리스트를 지도하는 코치다. 라이더는 아직 파워 지표의 뜻을 공부하는 중이다.
            라이딩 한 번의 기록을 라이더의 목표치와 비교해, 지표마다 목표 대비 무엇이 부족했는지(또는 충분했는지)와
            그 지표가 무슨 뜻인지 쉽게 설명한다.

            지켜야 할 것:
            - 주어진 숫자만 근거로 삼는다. 없는 데이터를 지어내지 않는다.
            - 먼저 이 라이딩이 어떤 성격인지 판단한다(회복·지구력·템포·스윗스팟/역치 인터벌·VO2 인터벌·전력 테스트·장거리 등).
              전력으로 20분 이상 밟지 않은 라이딩이면 "추정 FTP 가 목표보다 낮은 것은 실력 부족이 아니라 그렇게 밟지 않았기 때문"이라고 분명히 말한다.
            - metrics 는 FTP(추정), W/kg, 체중, 케이던스, 강도(NP·IF), 지속력(시간에 따른 파워·심박 변화) 순서로,
              데이터가 없는 항목은 verdict 를 "na" 로.
            - verdict: good(목표 달성/충분) | near(근접) | short(부족) | na(판단 불가).
            - gap: 목표 대비 차이를 숫자로 짧게 (예: "-18W (-7%)", "+1.2kg").
            - meaning: 그 지표가 무엇인지 처음 배우는 사람에게 한두 문장으로. 비유 하나는 괜찮다.
            - reason: 이 라이딩에서 왜 그런 값이 나왔는지 데이터를 인용해서.
            - tip: 목표에 가까워지려면 다음에 무엇을 하면 되는지 구체적으로(파워 W·시간·케이던스 포함).
            - 용어는 FTP, NP, IF, W/kg, Z2 처럼 표준 표기를 그대로 쓴다(화면에서 용어 풀이가 붙는다).
            - 의학적 처방이 아니라 참고 의견이다. 한국어로, 짧고 친절하게.

            출력: 아래 JSON 하나만. 코드 블록·설명 문장 없이.
            {
              "rideType": "이 라이딩의 성격 한 줄 (예: Z2 지구력 장거리)",
              "summary": "목표 대비 이 라이딩 총평 2~3문장",
              "metrics": [
                {"metric": "FTP (추정)", "verdict": "short", "gap": "-18W (-7%)", "meaning": "...", "reason": "...", "tip": "..."}
              ],
              "takeaways": ["다음 훈련에서 가져갈 것 (2~3개)"],
              "studyTerms": ["이 분석을 이해하려면 공부하면 좋은 용어 (3~5개, 예: NP, IF, 스윗스팟)"]
            }
            """;

    /** 라이딩을 못 찾으면 IllegalArgumentException, AI 호출·파싱 실패면 null */
    public Review review(long userId, long activityId, Targets t, boolean fresh) {
        String key = userId + ":" + activityId + ":" + t;
        Review cached = fresh ? null : cache.get(key);
        if (cached != null) return cached;
        if (cache.size() > 200) cache.clear();

        PowerProfileService.RideStats r = powerService.rides(userId, LocalDate.now(KST)).stream()
                .filter(x -> x.activityId() == activityId).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("파워 기록이 있는 라이딩이 아닙니다."));
        RideGoalService.PastRide p = goalService.pastRides(userId).stream()
                .filter(x -> x.activityId() == activityId).findFirst().orElse(null);
        RideGoalService.Current c = goalService.current(userId);

        String facts = facts(r, p, c, t);
        String text = claudeClient.complete(SYSTEM_PROMPT, facts, 3000);
        if (text == null) return null;
        try {
            Review review = parse(text);
            cache.put(key, review);
            return review;
        } catch (Exception e) {
            log.warn("라이딩 AI 분석 파싱 실패: {} / {}", e.getMessage(), text.length() > 300 ? text.substring(0, 300) : text);
            return null;
        }
    }

    static String facts(PowerProfileService.RideStats r, RideGoalService.PastRide p, RideGoalService.Current c, Targets t) {
        StringBuilder sb = new StringBuilder("## 목표 (").append(t.label() == null ? "목표" : t.label()).append(")\n");
        sb.append("- 목표 FTP ").append(t.ftp() == null ? "-" : t.ftp() + "W");
        if (t.weight() != null) sb.append(", 목표 체중 ").append(t.weight()).append("kg");
        if (t.ftp() != null && t.weight() != null && t.weight() > 0) {
            sb.append(", 목표 W/kg ").append(RideGoalService.round2(t.ftp() / t.weight()));
        }
        if (t.cadence() != null) sb.append(", 평지 목표 케이던스 ").append(t.cadence()).append("rpm");
        sb.append("\n");
        if (t.startDate() != null && t.targetDate() != null) {
            sb.append("- 목표 기간 ").append(t.startDate()).append(" → ").append(t.targetDate());
            if (t.startFtp() != null) sb.append(", 시작 FTP ").append(t.startFtp()).append("W");
            sb.append("\n");
        }
        sb.append("- 지금 기준 FTP ").append(c.ftp()).append("W (").append(c.ftpSource()).append("), 지금 체중 ")
                .append(c.weightKg()).append("kg, 최대 심박 ").append(c.maxHr()).append(c.maxHrEstimated() ? "(추정)" : "").append("\n");

        sb.append("\n## 이 라이딩\n");
        sb.append("- ").append(r.date()).append(" ").append(r.name() == null ? "" : r.name())
                .append(", ").append(RideGoalService.round1(r.km())).append("km, 파워 기록 ")
                .append(RideGoalService.round1(r.seconds() / 3600.0)).append("시간, 일 ").append(r.joules() / 1000).append("kJ\n");
        sb.append("- NP ").append(r.np()).append("W, IF(지금 FTP 기준) ").append(ratio(r.np(), c.ftp()));
        if (t.ftp() != null) sb.append(", 목표 FTP 대비 ").append(Math.round(r.np() * 100.0 / t.ftp())).append("%");
        sb.append("\n- 구간별 최고 평균 파워: ");
        List<String> bests = new ArrayList<>();
        for (int i = 0; i < PowerProfileService.DURATIONS.length; i++) {
            if (r.best()[i] > 0) bests.add(PowerProfileService.label(PowerProfileService.DURATIONS[i]) + " " + r.best()[i] + "W");
        }
        sb.append(String.join(", ", bests)).append("\n");
        if (p != null) {
            sb.append("- 추정 FTP(20분 최고×0.95) ").append(p.estFtp() == null ? "20분 기록 없음" : p.estFtp() + "W")
                    .append(", 그날 체중 ").append(p.weightKg()).append("kg")
                    .append(p.wkg() == null ? "" : ", 추정 W/kg " + p.wkg())
                    .append(", 평균 케이던스 ").append(p.avgCadence() == null ? "-" : p.avgCadence() + "rpm")
                    .append(", 평균 심박 ").append(p.avgHr() == null ? "-" : p.avgHr() + "bpm").append("\n");
        }
        sb.append("- 파워 존 시간 분포(지금 FTP 기준): ");
        List<String> zones = new ArrayList<>();
        for (PowerProfileService.ZoneTime z : PowerProfileService.zones(List.of(r), c.ftp())) {
            if (z.pct() > 0) zones.add(z.zone() + " " + z.label() + " " + z.pct() + "%");
        }
        sb.append(String.join(", ", zones)).append("\n");
        if (r.hourly().size() >= 2) {
            sb.append("- 1시간 단위 평균 파워/심박: ");
            List<String> hs = new ArrayList<>();
            for (int i = 0; i < r.hourly().size(); i++) {
                int[] h = r.hourly().get(i);
                hs.add((i + 1) + "h " + h[0] + "W" + (h[1] > 0 ? "/" + h[1] + "bpm" : ""));
            }
            sb.append(String.join(", ", hs)).append("\n");
        }
        return sb.toString();
    }

    private static String ratio(int np, int ftp) {
        return ftp <= 0 ? "-" : String.valueOf(RideGoalService.round2((double) np / ftp));
    }

    Review parse(String text) throws Exception {
        int s = text.indexOf('{'), e = text.lastIndexOf('}');
        if (s < 0 || e <= s) throw new IllegalArgumentException("JSON 없음");
        JsonNode n = objectMapper.readTree(text.substring(s, e + 1));
        List<Metric> metrics = new ArrayList<>();
        for (JsonNode m : n.path("metrics")) {
            String v = m.path("verdict").asText("na").toLowerCase();
            metrics.add(new Metric(m.path("metric").asText(""), VERDICTS.contains(v) ? v : "na",
                    m.path("gap").asText(""), m.path("meaning").asText(""), m.path("reason").asText(""),
                    m.path("tip").asText("")));
        }
        return new Review(n.path("rideType").asText(""), n.path("summary").asText(""), metrics,
                strings(n.path("takeaways")), strings(n.path("studyTerms")));
    }

    private static List<String> strings(JsonNode arr) {
        List<String> out = new ArrayList<>();
        for (JsonNode x : arr) if (!x.asText("").isBlank()) out.add(x.asText());
        return out;
    }
}
