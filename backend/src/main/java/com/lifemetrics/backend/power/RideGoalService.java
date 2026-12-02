package com.lifemetrics.backend.power;

import com.lifemetrics.backend.dto.RiderZoneSettingDto;
import com.lifemetrics.backend.entity.BodyGoal;
import com.lifemetrics.backend.entity.RideTrainingGoal;
import com.lifemetrics.backend.entity.RiderMeasurement;
import com.lifemetrics.backend.repository.BodyGoalRepository;
import com.lifemetrics.backend.repository.RideTrainingGoalRepository;
import com.lifemetrics.backend.repository.RiderMeasurementRepository;
import com.lifemetrics.backend.service.RiderZoneSettingService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 라이딩 목표: 지금 파워·케이던스·신체 정보로 훈련 목표치를 제안하고, 정한 목표를 저장한다.
 *
 * <ul>
 *   <li>현재 FTP: 직접 설정한 값 → 없으면 최근 90일 추정(20분×0.95) → 없으면 전체 추정.</li>
 *   <li>케이던스: 최근 90일 파워미터 라이딩의 기록 포인트(케이던스 0 = 코스팅 제외) 분포.</li>
 *   <li>목표 FTP 상승폭: 기간·주당 시간에 따라 (12주·주 6시간 ≈ +6%), 2~12% 범위로 제한.</li>
 *   <li>훈련 강도표는 <b>지금 FTP</b> 기준(목표 FTP 로 훈련하지 않는다).</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RideGoalService {

    static final int RECENT_DAYS = 90;
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private final PowerProfileService powerService;
    private final RiderZoneSettingService zoneService;
    private final RiderMeasurementRepository measurementRepo;
    private final BodyGoalRepository bodyGoalRepo;
    private final RideTrainingGoalRepository goalRepo;
    private final NamedParameterJdbcTemplate jdbc;

    // ── 응답 ───────────────────────────────────────

    public record CadenceBand(String label, int from, Integer to, double pct, Integer avgPower) {}

    public record Current(int ftp, String ftpSource, int ftpSetting, boolean ftpSettingEstimated,
                          int estimatedFtp, int recentEstimatedFtp,
                          double weightKg, double wkg, Double heightCm, Double bmi,
                          int maxHr, boolean maxHrEstimated,
                          Integer avgCadence, Integer hardCadence, int cadenceRides, List<CadenceBand> cadenceBands,
                          String riderType, String riderTypeLabel,
                          Double bodyGoalWeight, LocalDate bodyGoalDate) {}

    public record Suggestion(String focus, int weeks, double weeklyHours, int targetFtp, double targetWeight,
                             double targetWkg, int targetCadence, List<String> reasons) {}

    public record Workout(String key, String name, String zone, int fromW, int toW,
                          int cadenceFrom, int cadenceTo, Integer hrFrom, Integer hrTo,
                          String example, String purpose) {}

    public record Session(String day, String workoutKey, String title, int minutes) {}

    public record Milestone(LocalDate date, int week, int ftp, Double weight, Double wkg) {}

    public record Progress(int weeksTotal, int weeksElapsed, int daysLeft, double timePct,
                           Integer ftpStart, int ftpNow, int ftpTarget, Double ftpPct,
                           Double weightStart, double weightNow, Double weightTarget,
                           Integer cadenceStart, Integer cadenceNow, Integer cadenceTarget,
                           List<Milestone> milestones) {}

    public record View(Current current, Suggestion suggestion, RideTrainingGoal goal,
                       List<Workout> workouts, List<Session> week, Progress progress) {}

    public record SaveRequest(String focus, LocalDate targetDate, Double weeklyHours,
                              Integer targetFtp, Double targetWeight, Integer targetCadence, String notes) {}

    // ── 조회 ───────────────────────────────────────

    public View view(long userId) {
        Current cur = current(userId);
        RideTrainingGoal goal = goalRepo.findTopByUserIdAndStatusOrderByIdDesc(userId, RideTrainingGoal.ACTIVE).orElse(null);
        String focus = goal != null ? goal.getFocus() : suggestFocus(cur.riderType());
        double hours = goal != null && goal.getWeeklyHours() != null ? goal.getWeeklyHours() : 6;
        Suggestion sug = suggest(cur, focus, 12, hours);
        Progress progress = goal == null ? null : progress(goal, cur, LocalDate.now(KST));
        return new View(cur, sug, goal, workouts(cur.ftp(), cur.maxHr(), cur.maxHrEstimated()),
                week(focus, hours), progress);
    }

    /** 화면에서 기간·주당 시간·초점을 바꿀 때 제안만 다시 계산. */
    public Suggestion suggestion(long userId, String focus, int weeks, double weeklyHours) {
        return suggest(current(userId), focus, weeks, weeklyHours);
    }

    Current current(long userId) {
        PowerProfileService.Profile p = powerService.profile(userId);
        RiderZoneSettingDto zone = zoneService.getEffective(userId);
        double weight = p.weightKg();

        int ftp;
        String src;
        if (!p.ftpSettingEstimated()) {
            ftp = p.ftpSetting();
            src = "설정값";
        } else if (p.recentEstimatedFtp() > 0) {
            ftp = p.recentEstimatedFtp();
            src = "최근 90일 20분 최고 × 0.95";
        } else if (p.estimatedFtp() > 0) {
            ftp = p.estimatedFtp();
            src = "전체 20분 최고 × 0.95";
        } else {
            ftp = p.ftpSetting();
            src = "체중 × 3.0 (기록 없음)";
        }

        Double height = measurementRepo.findByUserIdOrderByMeasureDateDescIdDesc(userId).stream()
                .map(RiderMeasurement::getHeightCm).filter(h -> h != null && h > 0).findFirst().orElse(null);
        Double bmi = height == null ? null : round1(weight / Math.pow(height / 100, 2));

        LocalDate from = LocalDate.now(KST).minusDays(RECENT_DAYS);
        List<CadenceBand> bands = cadenceBands(userId, from);
        Integer avgCad = avgCadence(userId, from, 0);
        Integer hardCad = avgCadence(userId, from, (int) Math.round(ftp * 0.88));
        Integer rideCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM activity_core WHERE user_id = :u AND start_time >= :f AND avg_power > 0 AND avg_cadence > 0",
                Map.of("u", userId, "f", from.atStartOfDay()), Integer.class);

        BodyGoal bg = bodyGoalRepo.findTopByUserIdAndStatusOrderByIdDesc(userId, BodyGoal.ACTIVE).orElse(null);

        return new Current(ftp, src, p.ftpSetting(), p.ftpSettingEstimated(), p.estimatedFtp(), p.recentEstimatedFtp(),
                round1(weight), round2(ftp / weight), height, bmi,
                zone.getMaxHr(), zone.isMaxHrEstimated(),
                avgCad, hardCad, rideCount == null ? 0 : rideCount, bands,
                p.riderType().type(), p.riderType().label(),
                bg == null ? null : bg.getTargetWeight(), bg == null ? null : bg.getTargetDate());
    }

    private static final int[][] CAD_BANDS = {{1, 70}, {70, 80}, {80, 90}, {90, 100}, {100, 300}};

    private List<CadenceBand> cadenceBands(long userId, LocalDate from) {
        List<long[]> rows = jdbc.query("""
                SELECT CASE WHEN p.cadence < 70 THEN 0 WHEN p.cadence < 80 THEN 1 WHEN p.cadence < 90 THEN 2
                            WHEN p.cadence < 100 THEN 3 ELSE 4 END AS b,
                       COUNT(*) AS n, ROUND(AVG(p.power)) AS w
                FROM activity_point p JOIN activity_core a ON a.id = p.activity_core_id
                WHERE a.user_id = :u AND a.start_time >= :f AND a.avg_power > 0 AND p.cadence > 0
                GROUP BY b""",
                Map.of("u", userId, "f", from.atStartOfDay()),
                (rs, i) -> new long[]{rs.getLong(1), rs.getLong(2), rs.getObject(3) == null ? -1 : rs.getLong(3)});
        long total = rows.stream().mapToLong(r -> r[1]).sum();
        List<CadenceBand> out = new ArrayList<>();
        for (int b = 0; b < CAD_BANDS.length; b++) {
            long n = 0;
            Integer w = null;
            for (long[] r : rows) if (r[0] == b) { n = r[1]; w = r[2] < 0 ? null : (int) r[2]; }
            int lo = CAD_BANDS[b][0], hi = CAD_BANDS[b][1];
            String label = b == 0 ? "70 미만" : b == CAD_BANDS.length - 1 ? "100 이상" : lo + "~" + (hi - 1);
            out.add(new CadenceBand(label, b == 0 ? 0 : lo, b == CAD_BANDS.length - 1 ? null : hi - 1,
                    total == 0 ? 0 : round1(n * 100.0 / total), w));
        }
        return out;
    }

    /** 케이던스 0(코스팅) 제외 평균. minPower 이상 구간만 볼 때 쓴다(0 이면 전체). */
    private Integer avgCadence(long userId, LocalDate from, int minPower) {
        Double v = jdbc.queryForObject("""
                SELECT AVG(p.cadence) FROM activity_point p JOIN activity_core a ON a.id = p.activity_core_id
                WHERE a.user_id = :u AND a.start_time >= :f AND a.avg_power > 0 AND p.cadence > 0
                  AND (:mp = 0 OR p.power >= :mp)""",
                Map.of("u", userId, "f", from.atStartOfDay(), "mp", minPower), Double.class);
        return v == null ? null : (int) Math.round(v);
    }

    // ── 제안 (순수 계산) ─────────────────────────────

    static String suggestFocus(String riderType) {
        if (riderType == null) return "FTP";
        return switch (riderType) {
            case "sprinter", "puncheur" -> "FTP";       // 짧은 힘은 있으니 역치를 끌어올린다
            case "tt", "pursuiter" -> "VO2";            // 지속력은 좋으니 천장을 높인다
            default -> "FTP";
        };
    }

    /** 기간·주당 시간에 따른 FTP 상승률. 12주·주 6시간 ≈ 6%, 2~12% 사이. */
    static double ftpGainRate(int weeks, double weeklyHours) {
        double perWeek = weeklyHours < 4 ? 0.0035 : weeklyHours < 7 ? 0.005 : weeklyHours < 10 ? 0.0065 : 0.0075;
        double rate = perWeek * Math.min(weeks, 24);
        return Math.max(0.02, Math.min(0.12, rate));
    }

    static int targetCadence(Integer avgCadence) {
        if (avgCadence == null) return 90;
        if (avgCadence < 80) return Math.min(avgCadence + 5, 85);   // 한 번에 5rpm 씩
        if (avgCadence <= 92) return Math.max(avgCadence, 88);
        return 92;
    }

    static Suggestion suggest(Current c, String focus, int weeks, double weeklyHours) {
        weeks = Math.max(4, Math.min(weeks, 24));
        double rate = ftpGainRate(weeks, weeklyHours);
        if ("ENDURANCE".equals(focus)) rate *= 0.6;   // 지구력 중심이면 FTP 상승은 덜 잡는다
        int targetFtp = (int) (Math.round(c.ftp() * (1 + rate) / 5.0) * 5);

        double targetWeight = c.weightKg();
        List<String> reasons = new ArrayList<>();
        reasons.add("지금 FTP %dW(%s) 기준 %d주·주 %.0f시간이면 +%.0f%% 정도가 현실적인 범위입니다."
                .formatted(c.ftp(), c.ftpSource(), weeks, weeklyHours, rate * 100));
        if (c.bodyGoalWeight() != null && c.bodyGoalWeight() < c.weightKg()) {
            // 체성분 목표가 있으면 같은 기간 감량분만(주 0.5kg 상한) 반영
            double maxLoss = weeks * 0.5;
            targetWeight = round1(Math.max(c.bodyGoalWeight(), c.weightKg() - maxLoss));
            reasons.add("체성분 목표 %.1fkg 가 있어 이 기간 체중 목표는 %.1fkg (주 0.5kg 이내 감량).".formatted(
                    c.bodyGoalWeight(), targetWeight));
        } else {
            reasons.add("체성분 목표가 없어 체중은 지금(%.1fkg)을 유지하는 것으로 잡았습니다.".formatted(c.weightKg()));
        }
        int cad = targetCadence(c.avgCadence());
        if (c.avgCadence() == null) {
            reasons.add("케이던스 기록이 없어 평지 목표를 90rpm 으로 잡았습니다.");
        } else if (c.avgCadence() < 80) {
            reasons.add("최근 평균 케이던스 %drpm 은 낮은 편이라 %drpm 으로 조금씩 올리는 걸 권합니다(무릎 부담↓, 근피로↓)."
                    .formatted(c.avgCadence(), cad));
        } else {
            reasons.add("최근 평균 케이던스 %drpm — 평지·지구력 주행은 %drpm 근처를 유지하세요.".formatted(c.avgCadence(), cad));
        }
        if (c.hardCadence() != null && c.avgCadence() != null && c.hardCadence() < c.avgCadence() - 8) {
            reasons.add("강하게 밟을 때(FTP 88%% 이상) 케이던스가 %drpm 으로 떨어집니다 — 오르막에서 기어를 한 단 가볍게.".formatted(c.hardCadence()));
        }
        reasons.add(switch (focus) {
            case "ENDURANCE" -> "지구력 초점: Z2 장거리 비중을 늘리고 강도 훈련은 주 1회.";
            case "CLIMB" -> "업힐 초점: 스윗스팟·저케이던스 근지구력과 W/kg(체중) 을 함께 봅니다.";
            case "VO2" -> "VO2max 초점: 3~5분 고강도 인터벌로 천장을 높이고, 역치는 유지합니다.";
            default -> "FTP 초점: 스윗스팟·역치 인터벌을 주 2회, 나머지는 Z2.";
        });
        return new Suggestion(focus, weeks, weeklyHours, targetFtp, targetWeight,
                round2(targetFtp / targetWeight), cad, reasons);
    }

    // ── 훈련 강도표 (지금 FTP 기준) ─────────────────

    static List<Workout> workouts(int ftp, int maxHr, boolean maxHrEstimated) {
        record Def(String key, String name, String zone, double lo, double hi, int cLo, int cHi,
                   double hLo, double hHi, String example, String purpose) {}
        List<Def> defs = List.of(
                new Def("recovery", "회복", "Z1", 0.40, 0.55, 85, 95, 0.50, 0.60, "30~60분 가볍게", "피로 회복, 다리 풀기"),
                new Def("endurance", "지구력", "Z2", 0.56, 0.75, 85, 95, 0.60, 0.70, "2~4시간 꾸준히", "유산소 기반, 지방 대사, 장거리"),
                new Def("tempo", "템포", "Z3", 0.76, 0.87, 85, 92, 0.70, 0.80, "20분 × 2~3", "장거리 순항 속도"),
                new Def("sweetspot", "스윗스팟", "Z3~4", 0.88, 0.94, 85, 95, 0.80, 0.88, "15~20분 × 2~3 (휴식 5분)", "FTP 올리기 — 효율 최고"),
                new Def("threshold", "역치", "Z4", 0.95, 1.05, 90, 100, 0.88, 0.93, "8~12분 × 3~4 (휴식 4분)", "FTP 자체를 밀어 올림"),
                new Def("vo2", "VO2max", "Z5", 1.06, 1.20, 95, 105, 0.93, 1.00, "3~5분 × 4~6 (휴식 같은 시간)", "최대 산소 섭취량, 천장 높이기"),
                new Def("force", "근지구력 (저케이던스)", "Z3", 0.80, 0.90, 55, 65, 0.70, 0.82, "8~10분 × 3, 오르막 앉아서", "업힐 토크, 페달 힘"),
                new Def("spinup", "고회전 스핀업", "Z1~2", 0.50, 0.65, 110, 125, 0.55, 0.68, "1분 × 6 (사이 2분 편하게)", "페달링 효율, 케이던스 범위 넓히기"));
        List<Workout> out = new ArrayList<>();
        for (Def d : defs) {
            out.add(new Workout(d.key(), d.name(), d.zone(),
                    (int) Math.round(ftp * d.lo()), (int) Math.round(ftp * d.hi()), d.cLo(), d.cHi(),
                    (int) Math.round(maxHr * d.hLo()), (int) Math.round(maxHr * d.hHi()),
                    d.example(), d.purpose()));
        }
        return out;
    }

    /** 주간 구성 예시. 주당 시간에 맞춰 분 단위로 나눈다. */
    static List<Session> week(String focus, double weeklyHours) {
        int total = (int) Math.round(weeklyHours * 60);
        // [요일, 운동 키, 이름, 비중]
        Object[][] plan = switch (focus) {
            case "ENDURANCE" -> new Object[][]{
                    {"화", "endurance", "Z2 + 스핀업", 0.15}, {"목", "tempo", "템포 20분 × 2", 0.15},
                    {"토", "endurance", "Z2 장거리", 0.45}, {"일", "recovery", "회복 또는 Z2", 0.25}};
            case "CLIMB" -> new Object[][]{
                    {"화", "sweetspot", "스윗스팟 20분 × 2", 0.18}, {"목", "force", "저케이던스 업힐 10분 × 3", 0.17},
                    {"토", "endurance", "Z2 장거리(업힐 포함)", 0.45}, {"일", "recovery", "회복", 0.20}};
            case "VO2" -> new Object[][]{
                    {"화", "vo2", "VO2max 4분 × 5", 0.17}, {"목", "threshold", "역치 10분 × 3", 0.18},
                    {"토", "endurance", "Z2 장거리", 0.45}, {"일", "spinup", "회복 + 스핀업", 0.20}};
            default -> new Object[][]{
                    {"화", "sweetspot", "스윗스팟 20분 × 2", 0.18}, {"목", "threshold", "역치 10분 × 3", 0.18},
                    {"토", "endurance", "Z2 장거리", 0.44}, {"일", "spinup", "회복 + 스핀업", 0.20}};
        };
        List<Session> out = new ArrayList<>();
        for (Object[] p : plan) {
            int min = (int) (Math.round(total * (double) p[3] / 15.0) * 15);
            out.add(new Session((String) p[0], (String) p[1], (String) p[2], Math.max(30, min)));
        }
        return out;
    }

    static Progress progress(RideTrainingGoal g, Current c, LocalDate today) {
        long totalDays = Math.max(1, ChronoUnit.DAYS.between(g.getStartDate(), g.getTargetDate()));
        long elapsed = Math.max(0, Math.min(totalDays, ChronoUnit.DAYS.between(g.getStartDate(), today)));
        Double ftpPct = null;
        if (g.getStartFtp() != null && !g.getTargetFtp().equals(g.getStartFtp())) {
            ftpPct = round1((c.ftp() - g.getStartFtp()) * 100.0 / (g.getTargetFtp() - g.getStartFtp()));
        }
        // 4주마다 중간 목표 (선형)
        List<Milestone> ms = new ArrayList<>();
        int weeks = (int) Math.ceil(totalDays / 7.0);
        int startFtp = g.getStartFtp() == null ? c.ftp() : g.getStartFtp();
        Double sw = g.getStartWeight(), tw = g.getTargetWeight();
        for (int w = 4; w < weeks + 4; w += 4) {
            int wk = Math.min(w, weeks);
            double f = Math.min(1.0, wk * 7.0 / totalDays);
            int ftp = (int) Math.round(startFtp + (g.getTargetFtp() - startFtp) * f);
            Double weight = sw == null || tw == null ? tw : round1(sw + (tw - sw) * f);
            ms.add(new Milestone(g.getStartDate().plusWeeks(wk), wk, ftp, weight,
                    weight == null ? null : round2(ftp / weight)));
            if (wk == weeks) break;
        }
        return new Progress(weeks, (int) (elapsed / 7), (int) Math.max(0, ChronoUnit.DAYS.between(today, g.getTargetDate())),
                round1(elapsed * 100.0 / totalDays),
                g.getStartFtp(), c.ftp(), g.getTargetFtp(), ftpPct,
                g.getStartWeight(), c.weightKg(), g.getTargetWeight(),
                g.getStartCadence(), c.avgCadence(), g.getTargetCadence(), ms);
    }

    // ── 과거 라이딩 vs 목표 ─────────────────────────

    static final int PAST_RIDE_LIMIT = 300;

    /**
     * 목표 화면 오른쪽 "과거 기록과 비교" 용 라이딩 목록 (파워미터 기록, 최신순).
     * 목표치와의 차이는 화면에서 계산한다(저장 전 입력값과도 비교할 수 있게).
     *
     * @param estFtp 그 라이딩 20분 최고 × 0.95 (20분 이상 탄 경우만, 아니면 null)
     * @param weightKg 그날 체중, wkg = estFtp / 그날 체중
     */
    public record PastRide(long activityId, LocalDate date, String name, double km, double hours, int np,
                           Integer best5m, Integer best20m, Integer estFtp, double weightKg, Double wkg,
                           Integer avgCadence, Integer avgHr) {}

    public List<PastRide> pastRides(long userId) {
        List<PowerProfileService.RideStats> rides = new ArrayList<>(powerService.rides(userId, LocalDate.now(KST)));
        rides.sort((a, b) -> b.date().compareTo(a.date()) != 0 ? b.date().compareTo(a.date())
                : Long.compare(b.activityId(), a.activityId()));
        if (rides.size() > PAST_RIDE_LIMIT) rides = rides.subList(0, PAST_RIDE_LIMIT);
        if (rides.isEmpty()) return List.of();

        var weights = zoneService.weightHistory(userId);
        double fallbackWeight = zoneService.getLatestWeight(userId);
        Map<Long, Integer[]> cadHr = new java.util.HashMap<>();
        jdbc.query("SELECT id, avg_cadence, avg_heart_rate FROM activity_core WHERE id IN (:ids)",
                Map.of("ids", rides.stream().map(PowerProfileService.RideStats::activityId).toList()),
                rs -> {
                    Double cad = (Double) rs.getObject(2, Double.class);
                    Double hr = (Double) rs.getObject(3, Double.class);
                    cadHr.put(rs.getLong(1), new Integer[]{
                            cad == null || cad <= 0 ? null : (int) Math.round(cad),
                            hr == null || hr <= 0 ? null : (int) Math.round(hr)});
                });

        int i5 = PowerProfileService.indexOf(300), i20 = PowerProfileService.indexOf(1200);
        List<PastRide> out = new ArrayList<>();
        for (PowerProfileService.RideStats r : rides) {
            double w = RiderZoneSettingService.weightAt(weights, r.date(), fallbackWeight);
            Integer b5 = r.best()[i5] > 0 ? r.best()[i5] : null;
            Integer b20 = r.best()[i20] > 0 ? r.best()[i20] : null;
            Integer est = b20 == null ? null : (int) Math.round(b20 * 0.95);
            Integer[] ch = cadHr.getOrDefault(r.activityId(), new Integer[]{null, null});
            out.add(new PastRide(r.activityId(), r.date(), r.name(), round1(r.km()), round1(r.seconds() / 3600.0),
                    r.np(), b5, b20, est, round1(w), est == null ? null : round2(est / w), ch[0], ch[1]));
        }
        return out;
    }

    // ── 저장 ───────────────────────────────────────

    @Transactional
    public RideTrainingGoal save(long userId, SaveRequest req) {
        if (req.targetFtp() == null || req.targetFtp() <= 0) throw new IllegalArgumentException("목표 FTP 를 입력하세요.");
        LocalDate today = LocalDate.now(KST);
        if (req.targetDate() == null || !req.targetDate().isAfter(today)) throw new IllegalArgumentException("목표일은 오늘 이후여야 합니다.");

        Current c = current(userId);
        for (RideTrainingGoal old : goalRepo.findByUserIdAndStatus(userId, RideTrainingGoal.ACTIVE)) {
            old.setStatus(RideTrainingGoal.ARCHIVED);
        }
        RideTrainingGoal g = new RideTrainingGoal();
        g.setUserId(userId);
        g.setStatus(RideTrainingGoal.ACTIVE);
        g.setFocus(req.focus() == null ? "FTP" : req.focus());
        g.setStartDate(today);
        g.setTargetDate(req.targetDate());
        g.setWeeklyHours(req.weeklyHours());
        g.setStartFtp(c.ftp());
        g.setTargetFtp(req.targetFtp());
        g.setStartWeight(c.weightKg());
        g.setTargetWeight(req.targetWeight());
        g.setStartCadence(c.avgCadence());
        g.setTargetCadence(req.targetCadence());
        g.setNotes(req.notes());
        return goalRepo.save(g);
    }

    @Transactional
    public void archive(long userId) {
        for (RideTrainingGoal g : goalRepo.findByUserIdAndStatus(userId, RideTrainingGoal.ACTIVE)) {
            g.setStatus(RideTrainingGoal.ARCHIVED);
        }
    }

    static double round1(double v) { return Math.round(v * 10) / 10.0; }
    static double round2(double v) { return Math.round(v * 100) / 100.0; }
}
