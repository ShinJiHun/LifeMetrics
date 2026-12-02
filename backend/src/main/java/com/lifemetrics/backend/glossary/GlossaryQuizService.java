package com.lifemetrics.backend.glossary;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lifemetrics.backend.service.ClaudeClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 용어 퀴즈: 하루 한 용어의 뜻을 내 말로 적으면 Claude 가 용어 사전 풀이와 비교해 채점한다.
 * 용어 사전 데이터는 프론트(cyclingGlossary.ts)에 있어 화면이 정답 풀이를 함께 보낸다(관리자 전용 POST).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class GlossaryQuizService {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    static final Set<String> VERDICTS = Set.of("correct", "partial", "wrong");
    static final int MAX_ANSWER = 1000;

    private final ClaudeClient claudeClient;
    private final ObjectMapper objectMapper;
    private final NamedParameterJdbcTemplate jdbc;

    public record GradeRequest(String term, String full, String definition, String detail, String answer) {}

    public record Grade(String verdict, int score, String feedback, String missing) {}

    public record Attempt(long id, LocalDate quizDate, String term, String answer, String verdict, int score,
                          String feedback, String missing) {}

    static final String SYSTEM_PROMPT = """
            당신은 자전거 훈련 용어를 가르치는 친절한 코치다. 학습자가 용어의 뜻을 자기 말로 적었다.
            주어진 "사전 풀이"를 정답 기준으로 삼아 채점한다.

            채점 기준:
            - 표현이 달라도 핵심 의미가 맞으면 맞다. 맞춤법·말투·길이는 보지 않는다.
            - correct: 핵심을 정확히 짚음 (80~100점)
            - partial: 방향은 맞지만 핵심 한두 가지가 빠졌거나 조금 부정확 (40~79점)
            - wrong: 다른 개념과 헷갈렸거나 핵심이 틀림, 또는 "모르겠다" (0~39점)
            - feedback: 잘한 점을 먼저 한 문장, 그다음 보완할 점. 2~3문장, 한국어, 격려하는 말투.
            - missing: 빠졌거나 틀린 핵심을 한 문장으로. 없으면 빈 문자열.
            - 사전 풀이에 없는 내용을 정답 조건으로 요구하지 않는다.

            출력: 아래 JSON 하나만. 코드 블록·설명 문장 없이.
            {"verdict": "partial", "score": 60, "feedback": "...", "missing": "..."}
            """;

    /** AI 호출·파싱이 실패하면 null (저장하지 않는다) */
    public Attempt grade(long userId, GradeRequest req) {
        if (req.term() == null || req.term().isBlank()) throw new IllegalArgumentException("용어가 없습니다.");
        if (req.definition() == null || req.definition().isBlank()) throw new IllegalArgumentException("사전 풀이가 없습니다.");
        String answer = req.answer() == null ? "" : req.answer().trim();
        if (answer.isEmpty()) throw new IllegalArgumentException("뜻을 적어 주세요.");
        if (answer.length() > MAX_ANSWER) answer = answer.substring(0, MAX_ANSWER);

        String facts = "## 용어\n" + req.term() + (req.full() == null || req.full().isBlank() ? "" : " (" + req.full() + ")")
                + "\n\n## 사전 풀이 (정답 기준)\n" + req.definition()
                + (req.detail() == null || req.detail().isBlank() ? "" : "\n" + req.detail())
                + "\n\n## 학습자 답\n" + answer;
        String text = claudeClient.complete(SYSTEM_PROMPT, facts, 800);
        if (text == null) return null;
        Grade g;
        try {
            g = parse(text);
        } catch (Exception e) {
            log.warn("용어 퀴즈 채점 파싱 실패: {} / {}", e.getMessage(), text.length() > 300 ? text.substring(0, 300) : text);
            return null;
        }

        LocalDate today = LocalDate.now(KST);
        MapSqlParameterSource p = new MapSqlParameterSource()
                .addValue("u", userId).addValue("d", today).addValue("t", req.term().trim())
                .addValue("a", answer).addValue("v", g.verdict()).addValue("s", g.score())
                .addValue("f", g.feedback()).addValue("m", g.missing());
        var kh = new org.springframework.jdbc.support.GeneratedKeyHolder();
        jdbc.update("""
                INSERT INTO glossary_quiz_attempt (user_id, quiz_date, term, answer, verdict, score, feedback, missing)
                VALUES (:u, :d, :t, :a, :v, :s, :f, :m)""", p, kh, new String[]{"id"});
        long id = kh.getKey() == null ? 0 : kh.getKey().longValue();
        return new Attempt(id, today, req.term().trim(), answer, g.verdict(), g.score(), g.feedback(), g.missing());
    }

    /** 최근 풀이 (최신순) */
    public List<Attempt> history(long userId, int limit) {
        return jdbc.query("""
                SELECT id, quiz_date, term, answer, verdict, score, feedback, missing
                FROM glossary_quiz_attempt WHERE user_id = :u ORDER BY quiz_date DESC, id DESC LIMIT :n""",
                Map.of("u", userId, "n", Math.max(1, Math.min(limit, 500))),
                (rs, i) -> new Attempt(rs.getLong(1), rs.getDate(2).toLocalDate(), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getInt(6), rs.getString(7), rs.getString(8)));
    }

    Grade parse(String text) throws Exception {
        int s = text.indexOf('{'), e = text.lastIndexOf('}');
        if (s < 0 || e <= s) throw new IllegalArgumentException("JSON 없음");
        JsonNode n = objectMapper.readTree(text.substring(s, e + 1));
        int score = Math.max(0, Math.min(100, n.path("score").asInt(0)));
        String v = n.path("verdict").asText("").toLowerCase();
        if (!VERDICTS.contains(v)) v = score >= 80 ? "correct" : score >= 40 ? "partial" : "wrong";
        return new Grade(v, score, n.path("feedback").asText(""), n.path("missing").asText(""));
    }
}
