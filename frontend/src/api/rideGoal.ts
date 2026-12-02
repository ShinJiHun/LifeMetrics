// src/api/rideGoal.ts
//
// 라이딩 목표: 지금 파워·케이던스·신체 정보로 훈련 목표치를 제안하고 저장한다.

export type Focus = "FTP" | "ENDURANCE" | "CLIMB" | "VO2";

export interface CadenceBand {
    label: string;
    from: number;
    to: number | null;
    pct: number;
    avgPower: number | null;
}

export interface RideCurrent {
    ftp: number;
    ftpSource: string;
    ftpSetting: number;
    ftpSettingEstimated: boolean;
    estimatedFtp: number;
    recentEstimatedFtp: number;
    weightKg: number;
    wkg: number;
    heightCm: number | null;
    bmi: number | null;
    maxHr: number;
    maxHrEstimated: boolean;
    avgCadence: number | null;
    hardCadence: number | null;
    cadenceRides: number;
    cadenceBands: CadenceBand[];
    riderType: string;
    riderTypeLabel: string;
    bodyGoalWeight: number | null;
    bodyGoalDate: string | null;
}

export interface RideSuggestion {
    focus: Focus;
    weeks: number;
    weeklyHours: number;
    targetFtp: number;
    targetWeight: number;
    targetWkg: number;
    targetCadence: number;
    reasons: string[];
}

export interface RideGoal {
    id: number;
    status: string;
    focus: Focus;
    startDate: string;
    targetDate: string;
    weeklyHours: number | null;
    startFtp: number | null;
    targetFtp: number;
    startWeight: number | null;
    targetWeight: number | null;
    startCadence: number | null;
    targetCadence: number | null;
    notes: string | null;
}

export interface Workout {
    key: string;
    name: string;
    zone: string;
    fromW: number;
    toW: number;
    cadenceFrom: number;
    cadenceTo: number;
    hrFrom: number | null;
    hrTo: number | null;
    example: string;
    purpose: string;
}

export interface Session {
    day: string;
    workoutKey: string;
    title: string;
    minutes: number;
}

export interface Milestone {
    date: string;
    week: number;
    ftp: number;
    weight: number | null;
    wkg: number | null;
}

export interface RideProgress {
    weeksTotal: number;
    weeksElapsed: number;
    daysLeft: number;
    timePct: number;
    ftpStart: number | null;
    ftpNow: number;
    ftpTarget: number;
    ftpPct: number | null;
    weightStart: number | null;
    weightNow: number;
    weightTarget: number | null;
    cadenceStart: number | null;
    cadenceNow: number | null;
    cadenceTarget: number | null;
    milestones: Milestone[];
}

export interface RideGoalView {
    current: RideCurrent;
    suggestion: RideSuggestion;
    goal: RideGoal | null;
    workouts: Workout[];
    week: Session[];
    progress: RideProgress | null;
}

export interface SaveRideGoal {
    focus: Focus;
    targetDate: string;
    weeklyHours: number;
    targetFtp: number;
    targetWeight: number | null;
    targetCadence: number | null;
    notes: string | null;
}

async function errorMessage(res: Response, fallback: string): Promise<string> {
    try {
        const body = await res.json();
        return body.message || fallback;
    } catch {
        return fallback;
    }
}

export async function fetchRideGoal(userId = 1): Promise<RideGoalView> {
    const res = await fetch(`/api/ride/goal?userId=${userId}`);
    if (!res.ok) throw new Error("라이딩 목표를 불러오지 못했습니다.");
    return res.json();
}

export async function fetchRideSuggestion(focus: Focus, weeks: number, weeklyHours: number, userId = 1): Promise<RideSuggestion> {
    const q = new URLSearchParams({ userId: String(userId), focus, weeks: String(weeks), weeklyHours: String(weeklyHours) });
    const res = await fetch(`/api/ride/goal/suggestion?${q}`);
    if (!res.ok) throw new Error("제안을 계산하지 못했습니다.");
    return res.json();
}

export async function saveRideGoal(goal: SaveRideGoal, userId = 1): Promise<RideGoal> {
    const res = await fetch(`/api/ride/goal?userId=${userId}`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(goal),
    });
    if (!res.ok) throw new Error(await errorMessage(res, "목표를 저장하지 못했습니다."));
    return res.json();
}

export async function archiveRideGoal(userId = 1): Promise<void> {
    const res = await fetch(`/api/ride/goal?userId=${userId}`, { method: "DELETE" });
    if (!res.ok) throw new Error("목표를 내리지 못했습니다.");
}

/** 과거 파워미터 라이딩 (목표 화면 오른쪽 비교 패널) */
export interface PastRide {
    activityId: number;
    date: string;
    name: string | null;
    km: number;
    hours: number;
    np: number;
    best5m: number | null;
    best20m: number | null;
    /** 20분 최고 × 0.95 (20분 이상 탄 경우만) */
    estFtp: number | null;
    /** 그날 체중 */
    weightKg: number;
    /** estFtp / 그날 체중 */
    wkg: number | null;
    avgCadence: number | null;
    avgHr: number | null;
}

export async function fetchPastRides(userId = 1): Promise<PastRide[]> {
    const res = await fetch(`/api/ride/goal/rides?userId=${userId}`);
    if (!res.ok) throw new Error("과거 라이딩을 불러오지 못했습니다.");
    return res.json();
}

/** 과거 라이딩 1회 vs 목표 AI 분석 */
export interface RideReviewTargets {
    label: string;
    ftp: number | null;
    weight: number | null;
    cadence: number | null;
    startDate?: string | null;
    targetDate?: string | null;
    startFtp?: number | null;
}

export interface RideReviewMetric {
    metric: string;
    verdict: "good" | "near" | "short" | "na";
    gap: string;
    /** 지표의 뜻 (공부용) */
    meaning: string;
    /** 이 라이딩에서 그 값이 나온 이유 */
    reason: string;
    /** 목표에 가까워지려면 */
    tip: string;
}

export interface RideReview {
    rideType: string;
    summary: string;
    metrics: RideReviewMetric[];
    takeaways: string[];
    studyTerms: string[];
}

/** fresh = 서버에 저장된 이전 분석을 쓰지 않고 다시 부른다 */
export async function fetchRideReview(activityId: number, targets: RideReviewTargets, fresh = false, userId = 1): Promise<RideReview> {
    const res = await fetch(`/api/ride/goal/rides/${activityId}/ai?userId=${userId}&fresh=${fresh}`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(targets),
    });
    if (res.status === 403) throw new Error("관리자 로그인이 필요합니다.");
    if (!res.ok) throw new Error(await errorMessage(res, "AI 분석을 받지 못했습니다."));
    return res.json();
}

export interface AiRecommendation {
    focus: Focus;
    weeks: number;
    weeklyHours: number;
    targetFtp: number;
    targetWeight: number;
    targetWkg: number;
    targetCadence: number;
    summary: string;
    reasons: string[];
    cautions: string[];
    keySessions: { title: string; detail: string }[];
}

/** AI 추천 목표치. 호출 비용이 있어 버튼으로만 부른다. null 인 조건은 AI 가 정한다. */
export async function fetchAiRecommendation(
    req: { focus: Focus | null; weeks: number | null; weeklyHours: number | null; request: string | null },
    userId = 1,
): Promise<AiRecommendation> {
    const res = await fetch(`/api/ride/goal/ai?userId=${userId}`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(req),
    });
    if (!res.ok) throw new Error(await errorMessage(res, "AI 추천을 받지 못했습니다."));
    return res.json();
}
