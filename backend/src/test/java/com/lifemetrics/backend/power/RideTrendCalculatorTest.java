package com.lifemetrics.backend.power;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RideTrendCalculatorTest {

    private static final LocalDateTime T0 = LocalDateTime.of(2026, 12, 1, 7, 0);

    /** 1초 간격으로 {초, 파워, 심박, 케이던스} 블록을 이어 붙임 */
    private static List<RideTrendCalculator.Point> ride(int[]... blocks) {
        List<RideTrendCalculator.Point> out = new ArrayList<>();
        int t = 0;
        for (int[] b : blocks) {
            for (int i = 0; i < b[0]; i++) {
                out.add(new RideTrendCalculator.Point(T0.plusSeconds(t++), (double) b[1],
                        b[2] > 0 ? (double) b[2] : null, b[3] >= 0 ? (double) b[3] : null, 8.0));
            }
        }
        return out;
    }

    @Test
    void 일정한_파워_심박이면_EF_는_파워_나누기_심박이고_드리프트는_0() {
        var m = RideTrendCalculator.compute(ride(new int[]{7200, 150, 125, 90}), 200);
        assertThat(m.movingSec()).isEqualTo(7200);
        assertThat(m.np()).isEqualTo(150);
        assertThat(m.avgHr()).isEqualTo(125);
        assertThat(m.ef()).isEqualTo(1.2);
        assertThat(m.driftPct()).isEqualTo(0.0);
        assertThat(m.avgCadence()).isEqualTo(90);
        assertThat(m.lowCadencePct()).isEqualTo(0.0);
        assertThat(m.grindPct()).isEqualTo(0.0);
    }

    @Test
    void 후반에_같은_파워인데_심박이_오르면_드리프트() {
        // 앞 1시간 150W@120, 뒤 1시간 150W@132 → (1.25 - 1.136) / 1.25 = 9.1%
        var m = RideTrendCalculator.compute(ride(new int[]{3600, 150, 120, 90}, new int[]{3600, 150, 132, 90}), 200);
        assertThat(m.driftPct()).isEqualTo(9.1);
        assertThat(m.ef()).isEqualTo(1.19); // 150 / 126
    }

    @Test
    void 저케이던스와_누르기_비율() {
        // FTP 200 → 누르기 150W 이상. 60rpm·160W 30분(누르기), 60rpm·120W 30분(저케만), 90rpm 60분
        var m = RideTrendCalculator.compute(ride(
                new int[]{1800, 160, 130, 60}, new int[]{1800, 120, 120, 60}, new int[]{3600, 140, 125, 90}), 200);
        assertThat(m.lowCadencePct()).isEqualTo(50.0);
        assertThat(m.grindPct()).isEqualTo(25.0);
        assertThat(m.avgCadence()).isEqualTo(75);
    }

    @Test
    void 심박이_부족하거나_짧으면_EF_드리프트는_null() {
        var noHr = RideTrendCalculator.compute(ride(new int[]{7200, 150, 0, 90}), 200);
        assertThat(noHr.ef()).isNull();
        assertThat(noHr.driftPct()).isNull();
        assertThat(noHr.np()).isEqualTo(150);

        var shortRide = RideTrendCalculator.compute(ride(new int[]{1800, 150, 125, 90}), 200);
        assertThat(shortRide.ef()).isEqualTo(1.2);
        assertThat(shortRide.driftPct()).isNull(); // 1시간 미만
    }

    @Test
    void 정지와_긴_틈은_이동_시간에서_뺀다() {
        List<RideTrendCalculator.Point> pts = new ArrayList<>(ride(new int[]{600, 150, 125, 90}));
        // 정지 10분 (속도 0, 파워 0)
        for (int i = 0; i < 600; i++) {
            pts.add(new RideTrendCalculator.Point(T0.plusSeconds(600 + i), 0.0, 100.0, 0.0, 0.0));
        }
        var m = RideTrendCalculator.compute(pts, 200);
        assertThat(m.movingSec()).isEqualTo(600);
    }
}
