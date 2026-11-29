package com.lifemetrics.backend.power;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RideGoalAiServiceTest {

    private final RideGoalAiService ai = new RideGoalAiService(null, null, null, new ObjectMapper());

    private static RideGoalService.Current cur() {
        return new RideGoalService.Current(210, "설정값", 210, false, 200, 195, 84.5, 2.49, 167.0, 30.3, 190, true,
                62, 68, 4, List.of(new RideGoalService.CadenceBand("70 미만", 0, 69, 56.0, 120)),
                "allrounder", "올라운더", 70.4, null);
    }

    @Test
    void 코드블록_감싼_JSON도_읽고_범위를_자른다() throws Exception {
        String text = """
                ```json
                {"focus":"climb","weeks":30,"weeklyHours":40,"targetFtp":400,"targetWeight":60,
                 "targetCadence":68,"summary":"요약","reasons":["a",""],"cautions":[],
                 "keySessions":[{"title":"스윗스팟","detail":"185~197W 20분×2"}]}
                ```""";
        RideGoalAiService.Recommendation r = ai.parse(text, cur());
        assertThat(r.focus()).isEqualTo("CLIMB");
        assertThat(r.weeks()).isEqualTo(24);
        assertThat(r.weeklyHours()).isEqualTo(20.0);
        assertThat(r.targetFtp()).isEqualTo(263);          // 210 × 1.25 상한 (5W 반올림 뒤 clamp)
        assertThat(r.targetWeight()).isEqualTo(60.5);      // 84.5 − 24주
        assertThat(r.targetCadence()).isEqualTo(68);
        assertThat(r.reasons()).containsExactly("a");
        assertThat(r.keySessions()).hasSize(1);
    }

    @Test
    void 모르는_focus는_FTP() throws Exception {
        RideGoalAiService.Recommendation r = ai.parse("{\"focus\":\"SPRINT\",\"targetFtp\":222}", cur());
        assertThat(r.focus()).isEqualTo("FTP");
        assertThat(r.targetFtp()).isEqualTo(220);
        assertThat(r.weeks()).isEqualTo(12);
    }

    @Test
    void 사실_블록에_요청과_케이던스_분포가_들어간다() {
        RideGoalService.Current c = cur();
        String f = RideGoalAiService.goalFacts(c, RideGoalService.suggest(c, "FTP", 12, 6),
                new RideGoalAiService.Request(null, 16, null, "3월 300km 브레베"));
        assertThat(f).contains("3월 300km 브레베").contains("70 미만rpm 56.0%").contains("16주").contains("AI 가 골라 달라");
    }
}
