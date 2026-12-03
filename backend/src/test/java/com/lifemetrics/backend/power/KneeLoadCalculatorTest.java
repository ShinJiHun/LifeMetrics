package com.lifemetrics.backend.power;

import com.lifemetrics.backend.dto.ActivityAnalyticsDto.KneeLoad;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class KneeLoadCalculatorTest {

    private static final int FTP = 200;
    private static final int[] PCT = {0, 55, 75, 90, 105, 120, 150};
    private static final String[] NAMES = {"회복", "지구력", "템포", "역치", "VO2max", "무산소", "신경근"};

    private static int[] bounds() {
        int[] b = new int[PCT.length];
        for (int i = 0; i < b.length; i++) b[i] = (int) Math.round(FTP * PCT[i] / 100.0);
        return b;
    }

    /** {watts, rpm(null=없음), 초} 묶음을 1초 시계열로 펼친다 */
    private static KneeLoad run(Object[]... blocks) {
        List<Integer> p = new ArrayList<>();
        List<Integer> c = new ArrayList<>();
        for (Object[] b : blocks) {
            for (int i = 0; i < (int) b[2]; i++) {
                p.add((Integer) b[0]);
                c.add((Integer) b[1]);
            }
        }
        int[] power = p.stream().mapToInt(Integer::intValue).toArray();
        return KneeLoadCalculator.compute(power, c.toArray(new Integer[0]), FTP, bounds(), NAMES, 172.5, false);
    }

    @Test
    void 저케이던스로_세게_밟은_시간은_누르기와_Q2_로_센다() {
        KneeLoad k = run(
                new Object[]{170, 60, 600},  // Z3 템포를 60rpm 으로 10분 — 누르기
                new Object[]{120, 90, 1800}, // Z2 를 90rpm 으로 30분
                new Object[]{0, 0, 300});    // 내리막 타력 5분
        assertThat(k.getPedalingSec()).isEqualTo(2400);
        assertThat(k.getCoastingSec()).isEqualTo(300);
        assertThat(k.getGrindWatts()).isEqualTo(150);
        assertThat(k.getGrindSec()).isEqualTo(600);
        assertThat(k.getGrindPct()).isEqualTo(25.0);
        assertThat(k.getLowCadencePct()).isEqualTo(25.0);
        assertThat(k.getAvgCadence()).isEqualTo(83); // (60×600 + 90×1800) / 2400 = 82.5

        // FTP 200W 를 85rpm · 172.5mm 로 낼 때 페달 속도 1.535m/s, 힘 130N
        assertThat(k.getRefVelocity()).isEqualTo(1.54);
        assertThat(k.getRefForceN()).isEqualTo(130);
        // 170W@60rpm: 속도 1.084m/s, 힘 157N → Q2. 120W@90rpm: 1.626m/s, 74N → Q4
        assertThat(k.getQuadrants()).extracting("seconds").containsExactly(0, 600, 0, 1800);
        assertThat(k.getQuadrants().get(1).getPercent()).isEqualTo(25.0);

        assertThat(k.getByZone().get(1).getSeconds()).isEqualTo(1800);
        assertThat(k.getByZone().get(1).getAvgCadence()).isEqualTo(90);
        assertThat(k.getByZone().get(2).getAvgCadence()).isEqualTo(60);
        assertThat(k.getByZone().get(2).getLowCadencePct()).isEqualTo(100.0);
        assertThat(k.getByZone().get(4).getAvgCadence()).isNull();
        // 토크 = 파워 / 각속도: 170/(2π) = 27.1, 120/(3π) = 12.7 → 시간 가중 평균 16.3
        assertThat(k.getAvgTorqueNm()).isCloseTo(16.3, within(0.05));
    }

    @Test
    void 낮은_파워는_케이던스가_낮아도_누르기가_아니다() {
        KneeLoad k = run(new Object[]{100, 65, 600});
        assertThat(k.getLowCadencePct()).isEqualTo(100.0);
        assertThat(k.getGrindSec()).isZero();
        assertThat(k.getQuadrants()).extracting("seconds").containsExactly(0, 0, 600, 0);
    }

    @Test
    void 케이던스_센서가_없거나_FTP_가_없으면_null() {
        assertThat(run(new Object[]{150, null, 600})).isNull();
        assertThat(KneeLoadCalculator.compute(new int[]{150}, new Integer[]{90}, 0, bounds(), NAMES, 172.5, false)).isNull();
    }

    @Test
    void 튀는_케이던스는_페달링에서_뺀다() {
        KneeLoad k = run(new Object[]{150, 90, 100}, new Object[]{150, 220, 10}, new Object[]{150, 10, 10});
        assertThat(k.getPedalingSec()).isEqualTo(100);
        assertThat(k.getCoastingSec()).isEqualTo(20);
    }
}
