package com.lifemetrics.backend.power;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lifemetrics.backend.service.AthleteContextService;
import com.lifemetrics.backend.service.ClaudeClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 라이딩 목표 AI 추천. 애슐리트 챗과 같은 전체 맥락(체성분·라이딩·파워 프로필·랜도너스·치료·부상)에
 * 케이던스 분포와 규칙 기반 제안을 더해 Claude 에게 목표치를 JSON 으로 받는다.
 * 값은 서버에서 한 번 더 범위를 잘라(clamp) 돌려준다 — 화면은 폼에 채우기만 하고, 저장은 사용자가 한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RideGoalAiService {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    static final Set<String> FOCUS = Set.of("FTP", "ENDURANCE", "CLIMB", "VO2");

    private final RideGoalService goalService;
    private final AthleteContextService contextService;
    private final ClaudeClient claudeClient;
    private final ObjectMapper objectMapper;

    public record Request(String focus, Integer weeks, Double weeklyHours, String request) {}

    public record KeySession(String title, String detail) {}

    public record Recommendation(String focus, int weeks, double weeklyHours, int targetFtp, double targetWeight,
                                 double targetWkg, int targetCadence, String summary, List<String> reasons,
                                 List<String> cautions, List<KeySession> keySessions) {}

    static final String SYSTEM_PROMPT = """
            당신은 랜도너스·장거리 로드 사이클리스트를 지도하는 코치다.
            아래 라이더 데이터만 근거로 다음 훈련 블록의 목표치를 정한다.

            지켜야 할 것:
            - 주어진 숫자만 근거로 삼는다. 없는 데이터를 지어내지 않는다. 기록이 적으면 그렇다고 말하고 보수적으로 잡는다.
            - FTP 목표는 지금 FTP 대비 현실적인 범위(보통 블록당 +3~10%)로. 치료·부상이 진행 중이면 더 낮게 잡고 cautions 에 쓴다.
            - 체중 목표는 체성분 목표가 있으면 그 방향으로, 주 0.5kg 넘게 빼지 않게. 골격근량 유지가 전제.
            - 케이던스 목표는 지금 분포에서 한 블록에 5~8rpm 이상 올리지 않는다.
            - 라이더가 말한 요청(대회·일정·제약)이 있으면 최우선으로 반영한다.
            - focus 는 FTP | ENDURANCE | CLIMB | VO2 중 하나. weeks 는 4~24, weeklyHours 는 2~20.
            - 의학적 처방이 아니라 참고 의견이다.

            출력: 아래 JSON 하나만. 코드 블록·설명 문장 없이.
            {
              "focus": "FTP",
              "weeks": 12,
              "weeklyHours": 6,
              "targetFtp": 225,
              "targetWeight": 80.0,
              "targetCadence": 70,
              "summary": "한두 문장 요약 (한국어)",
              "reasons": ["숫자를 이렇게 잡은 근거, 데이터 인용 (3~5개)"],
              "cautions": ["주의할 점 (0~3개)"],
              "keySessions": [{"title": "핵심 훈련 이름", "detail": "파워·케이던스·시간 포함 구체적 처방"}]
            }
            """;

    /** API 키가 없거나 호출·파싱이 실패하면 null. */
    public Recommendation recommend(long userId, Request req) {
        LocalDate today = LocalDate.now(KST);
        RideGoalService.Current c = goalService.current(userId);
        String focus = req.focus() != null && FOCUS.contains(req.focus()) ? req.focus() : RideGoalService.suggestFocus(c.riderType());
        int weeks = req.weeks() == null ? 12 : req.weeks();
        double hours = req.weeklyHours() == null ? 6 : req.weeklyHours();
        RideGoalService.Suggestion rule = RideGoalService.suggest(c, focus, weeks, hours);

        String facts = contextService.build(userId, today) + "\n" + goalFacts(c, rule, req);
        String text = claudeClient.complete(SYSTEM_PROMPT, facts, 2500);
        if (text == null) return null;
        try {
            return parse(text, c);
        } catch (Exception e) {
            log.warn("라이딩 목표 AI 응답 파싱 실패: {} / {}", e.getMessage(), text.length() > 300 ? text.substring(0, 300) : text);
            return null;
        }
    }

    static String goalFacts(RideGoalService.Current c, RideGoalService.Suggestion rule, Request req) {
        StringBuilder sb = new StringBuilder("## 라이딩 목표 계산용 현재 값\n");
        sb.append("- 기준 FTP ").append(c.ftp()).append("W (").append(c.ftpSource()).append("), 전체 추정 ")
                .append(c.estimatedFtp()).append("W, 최근 90일 추정 ").append(c.recentEstimatedFtp()).append("W\n");
        sb.append("- 체중 ").append(c.weightKg()).append("kg, W/kg ").append(c.wkg());
        if (c.heightCm() != null) sb.append(", 키 ").append(c.heightCm()).append("cm, BMI ").append(c.bmi());
        sb.append("\n- 최대 심박 ").append(c.maxHr()).append(c.maxHrEstimated() ? " (추정값)" : "").append("\n");
        if (c.bodyGoalWeight() != null) {
            sb.append("- 체성분 목표 체중 ").append(c.bodyGoalWeight()).append("kg (").append(c.bodyGoalDate()).append("까지)\n");
        }
        sb.append("- 최근 90일 케이던스(코스팅 제외, 파워미터 라이딩 ").append(c.cadenceRides()).append("회): 평균 ")
                .append(c.avgCadence() == null ? "기록 없음" : c.avgCadence() + "rpm")
                .append(", FTP 88% 이상일 때 ").append(c.hardCadence() == null ? "-" : c.hardCadence() + "rpm").append("\n  분포: ");
        List<String> bands = new ArrayList<>();
        for (RideGoalService.CadenceBand b : c.cadenceBands()) {
            bands.add(b.label() + "rpm " + b.pct() + "%" + (b.avgPower() == null ? "" : "(평균 " + b.avgPower() + "W)"));
        }
        sb.append(String.join(", ", bands)).append("\n");
        sb.append("- 규칙 기반 제안(참고용): 초점 ").append(rule.focus()).append(", ").append(rule.weeks()).append("주, 주 ")
                .append(rule.weeklyHours()).append("시간 → FTP ").append(rule.targetFtp()).append("W, 체중 ")
                .append(rule.targetWeight()).append("kg, 케이던스 ").append(rule.targetCadence()).append("rpm\n");
        sb.append("\n## 라이더가 정한 조건\n");
        sb.append("- 초점: ").append(req.focus() == null ? "AI 가 골라 달라" : req.focus()).append("\n");
        sb.append("- 기간: ").append(req.weeks() == null ? "AI 가 골라 달라" : req.weeks() + "주").append("\n");
        sb.append("- 주당 시간: ").append(req.weeklyHours() == null ? "AI 가 골라 달라" : req.weeklyHours() + "시간").append("\n");
        if (req.request() != null && !req.request().isBlank()) sb.append("- 요청: ").append(req.request().trim()).append("\n");
        return sb.toString();
    }

    Recommendation parse(String text, RideGoalService.Current c) throws Exception {
        int s = text.indexOf('{'), e = text.lastIndexOf('}');
        if (s < 0 || e <= s) throw new IllegalArgumentException("JSON 없음");
        JsonNode n = objectMapper.readTree(text.substring(s, e + 1));

        String focus = n.path("focus").asText("FTP").toUpperCase();
        if (!FOCUS.contains(focus)) focus = "FTP";
        int weeks = clamp(n.path("weeks").asInt(12), 4, 24);
        double hours = Math.max(2, Math.min(20, n.path("weeklyHours").asDouble(6)));
        // FTP 는 지금의 90%~125%, 5W 단위
        int ftp = n.path("targetFtp").asInt(c.ftp());
        ftp = clamp((int) (Math.round(ftp / 5.0) * 5), (int) Math.round(c.ftp() * 0.9), (int) Math.round(c.ftp() * 1.25));
        // 체중은 주 1kg 이상 변하지 않게
        double weight = n.path("targetWeight").asDouble(c.weightKg());
        weight = RideGoalService.round1(Math.max(c.weightKg() - weeks, Math.min(c.weightKg() + weeks * 0.5, weight)));
        int cad = clamp(n.path("targetCadence").asInt(RideGoalService.targetCadence(c.avgCadence())), 55, 110);

        List<KeySession> sessions = new ArrayList<>();
        for (JsonNode k : n.path("keySessions")) sessions.add(new KeySession(k.path("title").asText(""), k.path("detail").asText("")));
        return new Recommendation(focus, weeks, hours, ftp, weight, RideGoalService.round2(ftp / weight), cad,
                n.path("summary").asText(""), strings(n.path("reasons")), strings(n.path("cautions")), sessions);
    }

    private static List<String> strings(JsonNode arr) {
        List<String> out = new ArrayList<>();
        for (JsonNode x : arr) if (!x.asText("").isBlank()) out.add(x.asText());
        return out;
    }

    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }
}
