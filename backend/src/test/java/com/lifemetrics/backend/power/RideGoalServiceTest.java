package com.lifemetrics.backend.power;

import com.lifemetrics.backend.entity.RideTrainingGoal;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RideGoalServiceTest {

    private static RideGoalService.Current cur(int ftp, double weight, Integer cad, Integer hardCad, Double goalWeight) {
        return new RideGoalService.Current(ftp, "설정값", ftp, false, ftp, ftp, weight,
                Math.round(ftp / weight * 100) / 100.0, 175.0, 24.0, 185, false,
                cad, hardCad, 10, List.of(), "allrounder", "올라운더", goalWeight, null);
    }

    @Test
    void ftpGainRate_12주_주6시간이면_6퍼센트_범위는_2에서_12() {
        assertThat(RideGoalService.ftpGainRate(12, 6)).isCloseTo(0.06, org.assertj.core.data.Offset.offset(1e-9));
        assertThat(RideGoalService.ftpGainRate(4, 2)).isEqualTo(0.02);
        assertThat(RideGoalService.ftpGainRate(24, 12)).isEqualTo(0.12);
    }

    @Test
    void 목표FTP는_5W_단위() {
        RideGoalService.Suggestion s = RideGoalService.suggest(cur(233, 75, 88, 85, null), "FTP", 12, 6);
        assertThat(s.targetFtp() % 5).isZero();
        assertThat(s.targetFtp()).isEqualTo(245); // 233 × 1.06 = 246.98 → 245
        assertThat(s.targetWeight()).isEqualTo(75.0);
    }

    @Test
    void 체성분목표가_있으면_주0_5kg_이내로_체중목표() {
        RideGoalService.Suggestion s = RideGoalService.suggest(cur(230, 80, 88, 85, 70.0), "FTP", 8, 6);
        assertThat(s.targetWeight()).isEqualTo(76.0); // 8주 × 0.5 = 4kg
        RideGoalService.Suggestion near = RideGoalService.suggest(cur(230, 72, 88, 85, 70.0), "FTP", 12, 6);
        assertThat(near.targetWeight()).isEqualTo(70.0);
    }

    @Test
    void 케이던스목표() {
        assertThat(RideGoalService.targetCadence(null)).isEqualTo(90);
        assertThat(RideGoalService.targetCadence(72)).isEqualTo(77);
        assertThat(RideGoalService.targetCadence(84)).isEqualTo(88);
        assertThat(RideGoalService.targetCadence(90)).isEqualTo(90);
        assertThat(RideGoalService.targetCadence(98)).isEqualTo(92);
    }

    @Test
    void 강도표는_지금FTP_기준() {
        List<RideGoalService.Workout> w = RideGoalService.workouts(200, 190, false);
        RideGoalService.Workout sst = w.stream().filter(x -> x.key().equals("sweetspot")).findFirst().orElseThrow();
        assertThat(sst.fromW()).isEqualTo(176);
        assertThat(sst.toW()).isEqualTo(188);
    }

    @Test
    void 주간구성_합이_대략_주당시간() {
        int sum = RideGoalService.week("FTP", 6).stream().mapToInt(RideGoalService.Session::minutes).sum();
        assertThat(sum).isBetween(330, 390);
    }

    @Test
    void 진행상황_중간목표는_4주마다_마지막은_목표값() {
        RideTrainingGoal g = new RideTrainingGoal();
        g.setStartDate(LocalDate.of(2026, 11, 1));
        g.setTargetDate(LocalDate.of(2027, 1, 24)); // 12주
        g.setStartFtp(230);
        g.setTargetFtp(245);
        g.setStartWeight(76.0);
        g.setTargetWeight(73.0);
        RideGoalService.Progress p = RideGoalService.progress(g, cur(236, 75, 88, 85, null), LocalDate.of(2026, 11, 29));
        assertThat(p.weeksTotal()).isEqualTo(12);
        assertThat(p.weeksElapsed()).isEqualTo(4);
        assertThat(p.ftpPct()).isEqualTo(40.0);
        assertThat(p.milestones()).extracting(RideGoalService.Milestone::week).containsExactly(4, 8, 12);
        assertThat(p.milestones().get(2).ftp()).isEqualTo(245);
        assertThat(p.milestones().get(2).weight()).isEqualTo(73.0);
    }
}
