package com.lifemetrics.backend.power;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RideReviewAiServiceTest {

    private final RideReviewAiService ai = new RideReviewAiService(null, null, null, new ObjectMapper());

    @Test
    void parsesReviewAndNormalizesVerdict() throws Exception {
        String text = """
                분석입니다
                {"rideType": "Z2 지구력", "summary": "전력으로 밟은 날이 아닙니다.",
                 "metrics": [
                   {"metric": "FTP (추정)", "verdict": "SHORT", "gap": "-18W (-7%)", "meaning": "1시간 버틸 수 있는 파워", "reason": "20분 최고 210W", "tip": "20분 테스트"},
                   {"metric": "케이던스", "verdict": "weird", "gap": "", "meaning": "", "reason": "", "tip": ""}
                 ],
                 "takeaways": ["다음엔 스윗스팟", ""],
                 "studyTerms": ["NP", "IF"]}
                """;
        RideReviewAiService.Review r = ai.parse(text);
        assertThat(r.rideType()).isEqualTo("Z2 지구력");
        assertThat(r.metrics()).hasSize(2);
        assertThat(r.metrics().get(0).verdict()).isEqualTo("short");
        assertThat(r.metrics().get(1).verdict()).isEqualTo("na");
        assertThat(r.takeaways()).containsExactly("다음엔 스윗스팟");
        assertThat(r.studyTerms()).containsExactly("NP", "IF");
    }
}
