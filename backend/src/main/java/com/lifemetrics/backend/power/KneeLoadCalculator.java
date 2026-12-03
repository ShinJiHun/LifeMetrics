package com.lifemetrics.backend.power;

import com.lifemetrics.backend.dto.ActivityAnalyticsDto.KneeLoad;
import com.lifemetrics.backend.dto.ActivityAnalyticsDto.Quadrant;
import com.lifemetrics.backend.dto.ActivityAnalyticsDto.ZoneCadence;

import java.util.ArrayList;
import java.util.List;

/**
 * 무릎 부하 분석: 파워존별 케이던스와 사분면(페달 힘 × 페달 속도) 분석.
 * <p>
 * 이동 중인 1초 시계열을 받는다. 페달링(파워 > 0, 케이던스 20~150rpm)인 초만 센다.
 * <ul>
 *   <li>페달 속도 CPV = 케이던스 × 2π × 크랭크 / 60 (m/s)</li>
 *   <li>평균 유효 페달 힘 AEPF = 파워 / CPV (N)</li>
 *   <li>기준선: FTP 를 기준 케이던스(85rpm)로 낼 때의 힘·속도. 라이딩마다 같은 기준이라 서로 비교할 수 있다.</li>
 * </ul>
 * Q1 힘↑속도↑(스프린트), Q2 힘↑속도↓(낮은 케이던스로 밟기 — 무릎 부담), Q3 힘↓속도↓, Q4 힘↓속도↑(가볍게 돌리기).
 */
public final class KneeLoadCalculator {

    public static final int REF_CADENCE = 85;
    public static final int LOW_CADENCE = 70;
    /** 이 이상 파워를 낮은 케이던스로 밟으면 "무거운 기어로 누르기"로 센다 */
    public static final double GRIND_FTP_RATIO = 0.75;
    public static final double DEFAULT_CRANK_MM = 172.5;
    private static final int MIN_CAD = 20;
    private static final int MAX_CAD = 150;

    private KneeLoadCalculator() {
    }

    /**
     * @param power      1초 파워 (W)
     * @param cadence    1초 케이던스 (rpm, null=없음)
     * @param ftp        FTP (W)
     * @param zoneBounds 존 하한 (W) — Z1 부터
     * @param zoneNames  존 이름
     * @return 페달링 케이던스가 없거나 FTP 가 없으면 null
     */
    public static KneeLoad compute(int[] power, Integer[] cadence, int ftp, int[] zoneBounds, String[] zoneNames,
                                   double crankMm, boolean crankFromFit) {
        int n = Math.min(power.length, cadence.length);
        if (ftp <= 0 || n == 0) return null;
        double crankM = crankMm / 1000.0;
        double vRef = cpv(REF_CADENCE, crankM);
        double fRef = ftp / vRef;
        double grindWatts = ftp * GRIND_FTP_RATIO;

        int zones = zoneBounds.length;
        int[] zSec = new int[zones], zLow = new int[zones];
        long[] zCad = new long[zones];
        int[] q = new int[4];
        int pedaling = 0, coasting = 0, grind = 0, low = 0;
        long cadSum = 0;
        double torqueSum = 0;

        for (int i = 0; i < n; i++) {
            Integer c = cadence[i];
            int p = power[i];
            if (c == null || c < MIN_CAD || c > MAX_CAD || p <= 0) {
                coasting++;
                continue;
            }
            pedaling++;
            cadSum += c;
            double v = cpv(c, crankM);
            double f = p / v;
            torqueSum += f * crankM;
            if (c < LOW_CADENCE) {
                low++;
                if (p >= grindWatts) grind++;
            }
            boolean hiF = f >= fRef, hiV = c >= REF_CADENCE;
            q[hiF ? (hiV ? 0 : 1) : (hiV ? 3 : 2)]++;

            int z = zones - 1;
            while (z > 0 && p < zoneBounds[z]) z--;
            zSec[z]++;
            zCad[z] += c;
            if (c < LOW_CADENCE) zLow[z]++;
        }
        if (pedaling == 0) return null;

        List<ZoneCadence> byZone = new ArrayList<>();
        for (int z = 0; z < zones; z++) {
            byZone.add(ZoneCadence.builder()
                    .zone("Z" + (z + 1))
                    .name(zoneNames[z])
                    .seconds(zSec[z])
                    .avgCadence(zSec[z] > 0 ? (int) Math.round((double) zCad[z] / zSec[z]) : null)
                    .lowCadencePct(zSec[z] > 0 ? pct(zLow[z], zSec[z]) : null)
                    .build());
        }
        String[] qNames = {"Q1 강하게 빠르게", "Q2 강하게 느리게", "Q3 가볍게 느리게", "Q4 가볍게 빠르게"};
        List<Quadrant> quadrants = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            quadrants.add(Quadrant.builder().quadrant("Q" + (i + 1)).name(qNames[i])
                    .seconds(q[i]).percent(pct(q[i], pedaling)).build());
        }

        return KneeLoad.builder()
                .crankMm(crankMm)
                .crankFromFit(crankFromFit)
                .refCadence(REF_CADENCE)
                .lowCadence(LOW_CADENCE)
                .refForceN((int) Math.round(fRef))
                .refVelocity(Math.round(vRef * 100) / 100.0)
                .pedalingSec(pedaling)
                .coastingSec(coasting)
                .avgCadence((int) Math.round((double) cadSum / pedaling))
                .avgTorqueNm(Math.round(torqueSum / pedaling * 10) / 10.0)
                .lowCadencePct(pct(low, pedaling))
                .grindWatts((int) Math.round(grindWatts))
                .grindSec(grind)
                .grindPct(pct(grind, pedaling))
                .byZone(byZone)
                .quadrants(quadrants)
                .build();
    }

    static double cpv(double rpm, double crankM) {
        return rpm * 2 * Math.PI * crankM / 60.0;
    }

    private static double pct(int part, int total) {
        return Math.round(part * 1000.0 / total) / 10.0;
    }
}
