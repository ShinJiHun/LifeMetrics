package com.lifemetrics.backend.ddareungi;

import com.fasterxml.jackson.databind.JsonNode;
import com.lifemetrics.backend.entity.UserBodyRecord;
import com.lifemetrics.backend.repository.UserBodyRecordRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Strava 에서 "따릉이" 장비(Gear)로 기록된 활동만 골라 activity_core (ride_type = DDAREUNGI) 로 가져온다.
 *
 * 캡처 업로드와 달리 실제 GPS 경로(polyline)·심박이 있다. activity_point 는 캡처 업로드와 똑같이 만들지 않는다.
 * 중복: 같은 Strava id 가 이미 있거나, 시작 시각 ±10분 안에 다른 기록(캡처로 올린 따릉이 포함)이 있으면 건너뛴다.
 */
@Slf4j
@Service
public class DdareungiStravaService {

    private static final DateTimeFormatter ID_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final int OVERLAP_MIN = 10;
    private static final double STATION_MAX_M = 150;
    private static final int PER_PAGE = 100;
    private static final int MAX_PAGES = 5;
    private static final double DEFAULT_WEIGHT_KG = 70.0;

    private final StravaClient strava;
    private final DdareungiStationService stationService;
    private final UserBodyRecordRepository bodyRecordRepository;
    private final NamedParameterJdbcTemplate jdbc;
    /** gear id → 이름 (프로세스 동안 캐시) */
    private final Map<String, String> gearNames = new java.util.concurrent.ConcurrentHashMap<>();

    public DdareungiStravaService(StravaClient strava, DdareungiStationService stationService,
                                  UserBodyRecordRepository bodyRecordRepository,
                                  @Qualifier("ridingDataSource") DataSource dataSource) {
        this.strava = strava;
        this.stationService = stationService;
        this.bodyRecordRepository = bodyRecordRepository;
        this.jdbc = new NamedParameterJdbcTemplate(dataSource);
    }

    public record Ride(
            String status,          // saved / replaced / duplicate / preview / replace / fail
            Long activityId,
            long stravaId,
            String name,
            String rentStation,
            String returnStation,
            String startTime,
            String endTime,
            Double distanceKm,
            Integer durationMin,
            Integer calories,
            String caloriesSource,  // strava / met (미리보기에선 null)
            Integer avgHeartRate,
            boolean hasRoute,
            String message) {}

    public record Result(List<String> gears, int scanned, List<Ride> rides, String message) {}

    /** 장비 이름이 따릉이인지 (Strava 에 "따릉이" 로 등록. 영문 이름도 허용) */
    static boolean isDdareungiGear(String name) {
        if (name == null) return false;
        String n = name.toLowerCase(Locale.ROOT).replace(" ", "");
        return n.contains("따릉이") || n.contains("ddareungi") || n.contains("seoulbike");
    }

    /** Strava start_date_local("2026-11-30T08:12:03Z", Z 가 붙어 있지만 현지 시각) → LocalDateTime */
    static LocalDateTime localTime(String s) {
        if (s == null || s.isBlank()) return null;
        String t = s.endsWith("Z") ? s.substring(0, s.length() - 1) : s;
        return LocalDateTime.parse(t.length() > 19 ? t.substring(0, 19) : t);
    }

    public Result importRecent(Long userId, int days, boolean dryRun) {
        if (!strava.configured()) {
            return new Result(List.of(), 0, List.of(), "Strava 키가 서버에 설정되지 않았습니다");
        }
        // 1) 내 자전거 목록에서 따릉이 장비 찾기 (profile:read_all 이 없으면 bikes 가 비어 있다 → 활동마다 /gear 로 확인)
        JsonNode athlete = strava.get("/athlete", Map.of());
        for (JsonNode b : athlete.path("bikes")) {
            gearNames.put(b.path("id").asText(), b.path("name").asText(""));
        }

        // 2) 최근 활동 목록
        long after = LocalDateTime.now().minusDays(days).atZone(ZoneId.of("Asia/Seoul")).toEpochSecond();
        List<JsonNode> acts = new ArrayList<>();
        for (int page = 1; page <= MAX_PAGES; page++) {
            JsonNode arr = strava.get("/athlete/activities", Map.of("after", after, "per_page", PER_PAGE, "page", page));
            arr.forEach(acts::add);
            if (arr.size() < PER_PAGE) break;
        }

        // 3) 따릉이 장비로 기록된 것만
        Set<String> matchedGears = new LinkedHashSet<>();
        List<Ride> rides = new ArrayList<>();
        for (JsonNode a : acts) {
            String gearId = a.path("gear_id").asText("");
            if (gearId.isBlank()) continue;
            String gearName = gearNames.computeIfAbsent(gearId,
                    id -> strava.get("/gear/" + id, Map.of()).path("name").asText(""));
            if (!isDdareungiGear(gearName)) continue;
            matchedGears.add(gearName);
            try {
                rides.add(importOne(a, userId, dryRun));
            } catch (StravaClient.StravaException e) {
                throw e;
            } catch (Exception e) {
                log.error("Strava 따릉이 가져오기 실패 {}", a.path("id").asLong(), e);
                rides.add(new Ride("fail", null, a.path("id").asLong(), a.path("name").asText(null),
                        null, null, a.path("start_date_local").asText(null), null, null, null, null, null,
                        null, false, e.getMessage()));
            }
        }
        rides.sort(Comparator.comparing(Ride::startTime, Comparator.nullsLast(Comparator.reverseOrder())));

        String message = null;
        if (rides.isEmpty()) {
            message = "최근 " + days + "일 Strava 활동 " + acts.size() + "건 중 '따릉이' 장비로 기록된 활동이 없습니다";
        }
        return new Result(new ArrayList<>(matchedGears), acts.size(), rides, message);
    }

    private Ride importOne(JsonNode a, Long userId, boolean dryRun) {
        long stravaId = a.path("id").asLong();
        String name = a.path("name").asText(null);
        LocalDateTime start = localTime(a.path("start_date_local").asText(null));
        int elapsed = a.path("elapsed_time").asInt(0);
        int moving = a.path("moving_time").asInt(elapsed);
        LocalDateTime end = start != null ? start.plusSeconds(elapsed) : null;
        double distanceM = a.path("distance").asDouble(0);
        Double distanceKm = Math.round(distanceM / 10) / 100.0;
        Integer avgHr = a.hasNonNull("average_heartrate") ? (int) Math.round(a.path("average_heartrate").asDouble()) : null;
        if (start == null || elapsed <= 0) {
            return new Ride("fail", null, stravaId, name, null, null, null, null, distanceKm, null, null, null,
                    avgHr, false, "시작 시각·시간이 없는 활동");
        }

        // 대여·반납소: GPS 시작·끝점에서 가장 가까운 대여소
        double[] s = latlng(a.path("start_latlng"));
        double[] e = latlng(a.path("end_latlng"));
        var from = s == null ? Optional.<DdareungiStationService.StationPoint>empty() : stationService.nearest(s[0], s[1], STATION_MAX_M);
        var to = e == null ? Optional.<DdareungiStationService.StationPoint>empty() : stationService.nearest(e[0], e[1], STATION_MAX_M);
        String rent = from.map(DdareungiStationService.StationPoint::name).orElse(null);
        String ret = to.map(DdareungiStationService.StationPoint::name).orElse(null);
        boolean hasRoute = !a.path("map").path("summary_polyline").asText("").isBlank();

        // 중복 확인
        Long existing = queryId("SELECT id FROM activity_core WHERE strava_activity_id = :sid LIMIT 1", Map.of("sid", stravaId));
        if (existing != null) {
            return new Ride("duplicate", existing, stravaId, name, rent, ret, start.toString(), end.toString(),
                    distanceKm, elapsed / 60, null, null, avgHr, hasRoute, "이미 가져온 활동");
        }
        // 캡처로 올린 따릉이 기록(Strava 아님)과 시간이 겹치면 → 그 기록을 Strava 데이터로 교체
        Long captureId = queryId("""
                SELECT id FROM activity_core
                WHERE user_id = :uid AND ride_type = :rideType AND strava_activity_id IS NULL
                  AND start_time <= :endPlus AND COALESCE(end_time, start_time) >= :startMinus
                ORDER BY ABS(TIMESTAMPDIFF(SECOND, start_time, :start)) LIMIT 1
                """, Map.of("uid", userId, "rideType", DdareungiImportService.RIDE_TYPE,
                "startMinus", start.minusMinutes(OVERLAP_MIN), "endPlus", end.plusMinutes(OVERLAP_MIN), "start", start));
        if (captureId == null) {
            Long overlap = queryId("""
                    SELECT id FROM activity_core
                    WHERE user_id = :uid AND start_time BETWEEN :from AND :to
                    ORDER BY ABS(TIMESTAMPDIFF(SECOND, start_time, :start)) LIMIT 1
                    """, Map.of("uid", userId, "from", start.minusMinutes(OVERLAP_MIN), "to", start.plusMinutes(OVERLAP_MIN),
                    "start", start));
            if (overlap != null) {
                return new Ride("duplicate", overlap, stravaId, name, rent, ret, start.toString(), end.toString(),
                        distanceKm, elapsed / 60, null, null, avgHr, hasRoute,
                        "같은 시간대 기록이 이미 있음 (id " + overlap + ")");
            }
        }

        if (dryRun) {
            return new Ride(captureId != null ? "replace" : "preview", captureId, stravaId, name, rent, ret,
                    start.toString(), end.toString(), distanceKm, elapsed / 60, null, null, avgHr, hasRoute,
                    joinNotes(captureId != null ? "캡처로 올린 기록(id " + captureId + ")을 Strava 데이터로 교체" : null,
                            stationNote(s, e, from, to)));
        }

        // 저장: 상세(칼로리·전체 polyline) 조회
        JsonNode d = strava.get("/activities/" + stravaId, Map.of());
        String polyline = d.path("map").path("polyline").asText("");
        if (polyline.isBlank()) polyline = d.path("map").path("summary_polyline").asText("");
        double avgSpeedKmh = moving > 0 ? distanceM / moving * 3.6 : 0;

        int calories;
        String caloriesSource;
        double stravaKcal = d.path("calories").asDouble(0);
        if (stravaKcal > 0) {
            calories = (int) Math.round(stravaKcal);
            caloriesSource = "strava";
        } else {
            calories = (int) Math.round(DdareungiImportService.met(avgSpeedKmh) * weightKg(userId) * moving / 3600.0);
            caloriesSource = "met";
        }

        String title = rent != null && ret != null ? "따릉이 " + rent + " → " + ret
                : name != null ? name : "따릉이";
        // 교체면 캡처 기록의 id 를 그대로 쓴다(날씨 등 id 로 붙은 데이터 유지)
        long id = captureId != null ? captureId : Long.parseLong("9" + start.format(ID_FMT));

        MapSqlParameterSource p = new MapSqlParameterSource()
                .addValue("id", id)
                .addValue("userId", userId)
                .addValue("filename", "ddareungi_strava_" + stravaId)
                .addValue("name", truncate(title, 250))
                .addValue("start", start)
                .addValue("end", end)
                .addValue("dist", distanceM)
                .addValue("moving", moving)
                .addValue("elapsed", elapsed)
                .addValue("ascent", d.hasNonNull("total_elevation_gain") ? d.path("total_elevation_gain").asDouble() : null)
                .addValue("avg", moving > 0 ? avgSpeedKmh : null)
                .addValue("max", d.hasNonNull("max_speed") ? d.path("max_speed").asDouble() * 3.6 : null)
                .addValue("cad", d.hasNonNull("average_cadence") ? d.path("average_cadence").asDouble() : null)
                .addValue("avgHr", d.hasNonNull("average_heartrate") ? d.path("average_heartrate").asDouble() : null)
                .addValue("maxHr", d.hasNonNull("max_heartrate") ? d.path("max_heartrate").asDouble() : null)
                .addValue("cal", calories)
                .addValue("sLat", s != null ? s[0] : null)
                .addValue("sLon", s != null ? s[1] : null)
                .addValue("eLat", e != null ? e[0] : null)
                .addValue("eLon", e != null ? e[1] : null)
                .addValue("poly", polyline.isBlank() ? null : polyline)
                .addValue("loc", truncate(rent, 100))
                .addValue("rideType", DdareungiImportService.RIDE_TYPE)
                .addValue("sid", stravaId);
        if (captureId != null) {
            // 캡처로 올린 따릉이 기록만 덮어쓴다 (조건을 다시 걸어 다른 기록은 건드리지 않게)
            int n = jdbc.update("""
                    UPDATE activity_core SET
                      filename = :filename, name = :name, start_time = :start, end_time = :end,
                      total_distance = :dist, moving_time = :moving, elapsed_time = :elapsed,
                      total_ascent = :ascent, avg_speed = :avg, max_speed = :max, avg_cadence = :cad,
                      avg_heart_rate = :avgHr, max_heart_rate = :maxHr, calories = :cal,
                      start_lat = :sLat, start_lon = :sLon, end_lat = :eLat, end_lon = :eLon,
                      polyline = :poly, location_name = :loc,
                      strava_activity_id = :sid, strava_synced_at = NOW(), strava_match_status = 'MATCHED'
                    WHERE id = :id AND user_id = :userId AND ride_type = :rideType AND strava_activity_id IS NULL
                    """, p);
            if (n == 0) {
                return new Ride("fail", captureId, stravaId, name, rent, ret, start.toString(), end.toString(),
                        distanceKm, elapsed / 60, null, null, avgHr, hasRoute, "교체할 캡처 기록이 바뀌었습니다. 다시 찾아 주세요");
            }
            log.info("Strava 따릉이 교체 id={} strava={} {} {}m {}kcal", id, stravaId, title, distanceM, calories);
        } else {
            jdbc.update("""
                    INSERT INTO activity_core
                      (id, user_id, filename, name, start_time, end_time, total_distance, moving_time, elapsed_time,
                       total_ascent, avg_speed, max_speed, avg_cadence, avg_heart_rate, max_heart_rate, calories,
                       start_lat, start_lon, end_lat, end_lon, polyline, location_name, ride_type,
                       strava_activity_id, strava_synced_at, strava_match_status)
                    VALUES
                      (:id, :userId, :filename, :name, :start, :end, :dist, :moving, :elapsed,
                       :ascent, :avg, :max, :cad, :avgHr, :maxHr, :cal,
                       :sLat, :sLon, :eLat, :eLon, :poly, :loc, :rideType,
                       :sid, NOW(), 'MATCHED')
                    """, p);
            log.info("Strava 따릉이 저장 id={} strava={} {} {}m {}kcal", id, stravaId, title, distanceM, calories);
        }

        return new Ride(captureId != null ? "replaced" : "saved", id, stravaId, name, rent, ret, start.toString(), end.toString(),
                distanceKm, elapsed / 60, calories, caloriesSource, avgHr, !polyline.isBlank(),
                joinNotes(captureId != null ? "캡처 기록을 Strava 데이터로 교체함" : null, stationNote(s, e, from, to)));
    }

    private static String stationNote(double[] s, double[] e,
                                      Optional<DdareungiStationService.StationPoint> from,
                                      Optional<DdareungiStationService.StationPoint> to) {
        if (s == null || e == null) return "GPS 위치가 없는 활동 (지도 표시 안 됨)";
        if (from.isEmpty() || to.isEmpty()) return "시작/끝 근처(" + (int) STATION_MAX_M + "m)에서 대여소를 못 찾음 → Strava 활동 이름 사용";
        return null;
    }

    private static String joinNotes(String a, String b) {
        if (a == null) return b;
        return b == null ? a : a + " / " + b;
    }

    private Long queryId(String sql, Map<String, ?> params) {
        List<Long> r = jdbc.queryForList(sql, params, Long.class);
        return r.isEmpty() ? null : r.get(0);
    }

    private static double[] latlng(JsonNode n) {
        if (n == null || !n.isArray() || n.size() < 2) return null;
        return new double[]{n.get(0).asDouble(), n.get(1).asDouble()};
    }

    private double weightKg(Long userId) {
        return bodyRecordRepository.findTopByUserIdOrderByRecordDateDesc(userId)
                .map(UserBodyRecord::getWeight)
                .filter(w -> w != null && w > 0)
                .orElse(DEFAULT_WEIGHT_KG);
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
