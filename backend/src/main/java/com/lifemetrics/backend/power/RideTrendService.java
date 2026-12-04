package com.lifemetrics.backend.power;

import com.lifemetrics.backend.entity.ActivityCore;
import com.lifemetrics.backend.repository.ActivityCoreRepository;
import com.lifemetrics.backend.service.RiderZoneSettingService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 동계 훈련 추이: 파워가 있는 라이딩마다 EF · 심박 드리프트 · 케이던스 지표.
 * 라이딩 기록은 바뀌지 않으니 계산 결과를 메모리에 둔다 (키에 FTP 포함 — 누르기 기준이 FTP 라서).
 */
@Service
@RequiredArgsConstructor
public class RideTrendService {

    static final int MIN_MOVING_SEC = 20 * 60;
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private final ActivityCoreRepository activityRepo;
    private final RiderZoneSettingService zoneService;
    private final NamedParameterJdbcTemplate jdbc;
    private final Map<String, RideTrendCalculator.Metrics> cache = new ConcurrentHashMap<>();

    public record RideTrend(long activityId, LocalDate date, String name, double km, Long bikeId,
                            long movingSec, Integer np, Integer avgHr, Double ef, Double driftPct,
                            Integer avgCadence, Double lowCadencePct, Double grindPct) {}

    public record Trend(int ftp, List<RideTrend> rides) {}

    public Trend trend(long userId, int days) {
        Integer f = zoneService.getEffective(userId).getFtp();
        int ftp = f == null ? 0 : f;
        LocalDate today = LocalDate.now(KST);
        List<RideTrend> rides = activityRepo
                .findByUserIdAndDateRange(userId, today.minusDays(days).atStartOfDay(), today.plusDays(1).atStartOfDay())
                .stream()
                .filter(a -> Boolean.TRUE.equals(a.getHasPower()))
                .filter(a -> !"DDAREUNGI".equals(a.getRideType()))
                .filter(a -> a.getMovingTime() != null && a.getMovingTime() >= MIN_MOVING_SEC)
                .sorted(Comparator.comparing(ActivityCore::getStartTime))
                .map(a -> toTrend(a, metrics(a, ftp)))
                .filter(r -> r.np() != null)
                .toList();
        return new Trend(ftp, rides);
    }

    private RideTrendCalculator.Metrics metrics(ActivityCore a, int ftp) {
        String key = a.getId() + ":" + a.getMovingTime() + ":" + a.getTotalDistance() + ":" + ftp;
        return cache.computeIfAbsent(key, k -> RideTrendCalculator.compute(points(a.getId()), ftp));
    }

    private List<RideTrendCalculator.Point> points(long activityId) {
        return jdbc.query(
                "SELECT point_time, power, heart_rate, cadence, speed FROM activity_point "
                        + "WHERE activity_core_id = :id ORDER BY seq",
                Map.of("id", activityId),
                (rs, i) -> {
                    Timestamp t = rs.getTimestamp(1);
                    return new RideTrendCalculator.Point(t == null ? null : t.toLocalDateTime(),
                            rs.getObject(2, Double.class), rs.getObject(3, Double.class),
                            rs.getObject(4, Double.class), rs.getObject(5, Double.class));
                });
    }

    private static RideTrend toTrend(ActivityCore a, RideTrendCalculator.Metrics m) {
        return new RideTrend(a.getId(), a.getStartTime().toLocalDate(), a.getName(),
                a.getTotalDistance() == null ? 0 : Math.round(a.getTotalDistance() / 100.0) / 10.0,
                a.getBikeId(), m.movingSec(), m.np(), m.avgHr(), m.ef(), m.driftPct(),
                m.avgCadence(), m.lowCadencePct(), m.grindPct());
    }
}
