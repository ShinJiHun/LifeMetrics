package com.lifemetrics.backend.power;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 동계 훈련 추이용 라이딩 1회 지표 (1초 이동 시계열).
 * <ul>
 *   <li>EF(효율 지수) = NP ÷ 평균 심박. 같은 심박에 파워가 오르면 유산소 체력이 좋아진 것</li>
 *   <li>심박 드리프트(Pa:Hr) = 앞 절반 (NP/심박) 대비 뒤 절반이 떨어진 비율(%). 5% 미만이면 지구력이 버틴 것</li>
 *   <li>케이던스: 페달링(파워 > 0, 20~150rpm) 평균, 70rpm 미만 비율, 누르기(70 미만 + FTP 75% 이상) 비율</li>
 * </ul>
 */
public final class RideTrendCalculator {

    /** 이보다 긴 포인트 간격은 일시정지로 보고 1초만 센다 (ActivityAnalyticsService 와 같음) */
    static final int MAX_FILL_GAP_SEC = 5;
    static final int ROLLING_SEC = 30;
    static final int MIN_DRIFT_SEC = 3600;
    /** 심박이 이동 시간의 80% 이상 있어야 EF · 드리프트를 냄 */
    static final double MIN_HR_COVERAGE = 0.8;
    static final int LOW_CADENCE = 70;
    static final double GRIND_FTP_RATIO = 0.75;

    private RideTrendCalculator() {
    }

    public record Point(LocalDateTime time, Double power, Double heartRate, Double cadence, Double speed) {}

    public record Metrics(long movingSec, Integer np, Integer avgHr, Double ef, Double driftPct,
                          Integer avgCadence, Double lowCadencePct, Double grindPct) {}

    public static Metrics compute(List<Point> points, int ftp) {
        List<int[]> rows = new ArrayList<>(); // {power, hr(0=없음), cadence(-1=없음)}
        for (int i = 0; i < points.size(); i++) {
            Point p = points.get(i);
            if (p.time() == null) continue;
            double power = p.power() != null ? p.power() : 0;
            double speed = p.speed() != null ? p.speed() : 0;
            if (speed < 1 && power <= 0) continue; // 정지
            long gap = 1;
            if (i + 1 < points.size() && points.get(i + 1).time() != null) {
                gap = Duration.between(p.time(), points.get(i + 1).time()).getSeconds();
            }
            if (gap <= 0) continue;
            int fill = gap <= MAX_FILL_GAP_SEC ? (int) gap : 1;
            int[] row = {
                    (int) Math.round(power),
                    p.heartRate() != null && p.heartRate() > 0 ? (int) Math.round(p.heartRate()) : 0,
                    p.cadence() != null ? (int) Math.round(p.cadence()) : -1
            };
            for (int f = 0; f < fill; f++) rows.add(row);
        }
        int n = rows.size();
        int[] power = new int[n], hr = new int[n], cad = new int[n];
        int hrCount = 0;
        long hrSum = 0;
        for (int i = 0; i < n; i++) {
            power[i] = rows.get(i)[0];
            hr[i] = rows.get(i)[1];
            cad[i] = rows.get(i)[2];
            if (hr[i] > 0) {
                hrCount++;
                hrSum += hr[i];
            }
        }

        Integer np = normalizedPower(power, 0, n);
        Integer avgHr = hrCount > 0 ? (int) Math.round((double) hrSum / hrCount) : null;
        boolean hrOk = n > 0 && hrCount >= n * MIN_HR_COVERAGE;
        Double ef = hrOk && np != null && avgHr != null && avgHr > 0 ? round2((double) np / avgHr) : null;

        Double drift = null;
        if (hrOk && n >= MIN_DRIFT_SEC) {
            int half = n / 2;
            Double r1 = ratio(power, hr, 0, half);
            Double r2 = ratio(power, hr, half, n);
            if (r1 != null && r2 != null && r1 > 0) drift = round1((r1 - r2) / r1 * 100);
        }

        int pedal = 0, low = 0, grind = 0;
        long cadSum = 0;
        double grindWatts = ftp * GRIND_FTP_RATIO;
        for (int i = 0; i < n; i++) {
            if (cad[i] < 20 || cad[i] > 150 || power[i] <= 0) continue;
            pedal++;
            cadSum += cad[i];
            if (cad[i] < LOW_CADENCE) {
                low++;
                if (ftp > 0 && power[i] >= grindWatts) grind++;
            }
        }
        return new Metrics(n, np, avgHr, ef, drift,
                pedal > 0 ? (int) Math.round((double) cadSum / pedal) : null,
                pedal > 0 ? pct(low, pedal) : null,
                pedal > 0 && ftp > 0 ? pct(grind, pedal) : null);
    }

    /** 구간의 NP ÷ 평균 심박 */
    private static Double ratio(int[] power, int[] hr, int from, int to) {
        Integer np = normalizedPower(power, from, to);
        long sum = 0;
        int count = 0;
        for (int i = from; i < to; i++) {
            if (hr[i] > 0) {
                sum += hr[i];
                count++;
            }
        }
        if (np == null || count == 0) return null;
        return np / ((double) sum / count);
    }

    /** 30초 이동 평균의 4제곱 평균의 네제곱근 */
    static Integer normalizedPower(int[] power, int from, int to) {
        if (to - from < ROLLING_SEC) return null;
        long window = 0;
        double sum4 = 0;
        int count = 0;
        for (int i = from; i < to; i++) {
            window += power[i];
            if (i - from >= ROLLING_SEC) window -= power[i - ROLLING_SEC];
            if (i - from >= ROLLING_SEC - 1) {
                sum4 += Math.pow((double) window / ROLLING_SEC, 4);
                count++;
            }
        }
        return (int) Math.round(Math.pow(sum4 / count, 0.25));
    }

    private static double pct(int part, int total) {
        return Math.round(part * 1000.0 / total) / 10.0;
    }

    private static double round1(double v) {
        return Math.round(v * 10) / 10.0;
    }

    private static double round2(double v) {
        return Math.round(v * 100) / 100.0;
    }
}
