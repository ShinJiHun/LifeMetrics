package com.lifemetrics.backend.glossary;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class GlossaryQuizServiceTest {

    private final GlossaryQuizService service = new GlossaryQuizService(null, new ObjectMapper(), null);

    @Test
    void parsesGrade() throws Exception {
        GlossaryQuizService.Grade g = service.parse("""
                {"verdict": "Partial", "score": 65, "feedback": "방향은 맞아요.", "missing": "1시간 기준이 빠졌어요."}""");
        assertThat(g.verdict()).isEqualTo("partial");
        assertThat(g.score()).isEqualTo(65);
        assertThat(g.missing()).isEqualTo("1시간 기준이 빠졌어요.");
    }

    @Test
    void fallsBackToScoreWhenVerdictUnknownAndClampsScore() throws Exception {
        assertThat(service.parse("{\"verdict\": \"?\", \"score\": 150}").verdict()).isEqualTo("correct");
        assertThat(service.parse("{\"verdict\": \"?\", \"score\": 150}").score()).isEqualTo(100);
        assertThat(service.parse("{\"score\": 20}").verdict()).isEqualTo("wrong");
    }
}
