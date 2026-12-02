import { useEffect, useMemo, useState } from "react";
import { Link } from "react-router-dom";
import { fetchPastRides, fetchRideReview, type PastRide, type RideReview } from "@/api/rideGoal";
import GlossaryText from "@/components/glossary/GlossaryText";

// 라이딩 목표 화면 오른쪽: 과거 라이딩을 하나씩 넘겨 보며 목표치와 얼마나 차이 나는지 보여준다.
// 목표치는 진행 중 목표(또는 지금 입력 중인 값)를 화면에서 받아 비교한다.

export interface CompareTargets {
    label: string;
    ftp: number | null;
    weight: number | null;
    cadence: number | null;
    /** 진행 중 목표면 기간·시작값이 있어 "그날 계획상 FTP" 를 계산한다 */
    plan?: { startDate: string; targetDate: string; startFtp: number | null; targetFtp: number } | null;
}

type Better = "higher" | "lower" | "closer";

interface Row {
    label: string;
    value: string;
    target: string;
    diff: string | null;
    tone: "good" | "near" | "bad" | "none";
    pct?: number | null;
    hint?: string;
}

const fmtSigned = (v: number, digits = 0) => `${v > 0 ? "+" : v < 0 ? "−" : "±"}${Math.abs(v).toFixed(digits)}`;

/** 목표와의 차이 → 좋음/근접/부족 */
function tone(value: number, target: number, better: Better, nearPct: number): Row["tone"] {
    const gapPct = (value - target) / target * 100;
    if (better === "closer") return Math.abs(gapPct) <= nearPct ? "good" : Math.abs(gapPct) <= nearPct * 2 ? "near" : "bad";
    const ok = better === "higher" ? gapPct >= 0 : gapPct <= 0;
    if (ok) return "good";
    return Math.abs(gapPct) <= nearPct ? "near" : "bad";
}

function compareRow(label: string, value: number | null, target: number | null, unit: string, better: Better,
                    nearPct: number, digits = 0, hint?: string): Row {
    const fmt = (v: number) => `${v.toFixed(digits)}${unit}`;
    if (value == null || target == null || !target) {
        return { label, value: value == null ? "-" : fmt(value), target: target == null ? "-" : fmt(target), diff: null, tone: "none", hint };
    }
    const d = value - target;
    return {
        label, value: fmt(value), target: fmt(target),
        diff: `${fmtSigned(d, digits)}${unit} (${fmtSigned(d / target * 100, 1)}%)`,
        tone: tone(value, target, better, nearPct),
        pct: value / target * 100,
        hint,
    };
}

/** 진행 중 목표 기간 안의 날짜면 선형 계획상 FTP */
function plannedFtp(plan: CompareTargets["plan"], date: string): number | null {
    if (!plan || plan.startFtp == null) return null;
    const s = Date.parse(plan.startDate), e = Date.parse(plan.targetDate), d = Date.parse(date);
    if (!(d >= s && d <= e) || e <= s) return null;
    return Math.round(plan.startFtp + (plan.targetFtp - plan.startFtp) * (d - s) / (e - s));
}

export default function RideComparePanel({ targets }: { targets: CompareTargets }) {
    const [rides, setRides] = useState<PastRide[] | null>(null);
    const [error, setError] = useState<string | null>(null);
    const [onlyFtp, setOnlyFtp] = useState(true);
    const [idx, setIdx] = useState(0);

    useEffect(() => {
        fetchPastRides().then(setRides).catch((e: Error) => setError(e.message));
    }, []);

    const list = useMemo(() => (rides ?? []).filter((r) => !onlyFtp || r.estFtp != null), [rides, onlyFtp]);
    useEffect(() => { setIdx(0); }, [onlyFtp]);

    const ride = list[Math.min(idx, list.length - 1)];
    const targetWkg = targets.ftp && targets.weight ? targets.ftp / targets.weight : null;

    const rows: Row[] = useMemo(() => {
        if (!ride) return [];
        const out: Row[] = [
            compareRow("FTP (추정)", ride.estFtp, targets.ftp, "W", "higher", 5, 0, "그 라이딩 20분 최고 × 0.95"),
            compareRow("W/kg", ride.wkg, targetWkg == null ? null : Math.round(targetWkg * 100) / 100, "", "higher", 5, 2,
                "추정 FTP ÷ 그날 체중"),
            compareRow("체중 (그날)", ride.weightKg, targets.weight, "kg", "lower", 2, 1),
            compareRow("평균 케이던스", ride.avgCadence, targets.cadence, "rpm", "closer", 3),
        ];
        const planned = plannedFtp(targets.plan, ride.date);
        if (planned != null) {
            out.splice(1, 0, compareRow("그날 계획 FTP", ride.estFtp, planned, "W", "higher", 3, 0,
                "목표 기간 중 이날까지 올라 있어야 할 FTP (선형)"));
        }
        return out;
    }, [ride, targets, targetWkg]);

    const intensity = ride && targets.ftp ? Math.round(ride.np / targets.ftp * 100) : null;

    return (
        <section className="rg-cmp">
            <div className="rg-cmp-title">과거 기록 vs 목표</div>
            <div className="pp-muted rg-cmp-sub">
                {targets.label} · FTP {targets.ftp ?? "-"}W
                {targets.weight != null && ` · ${targets.weight}kg`}
                {targetWkg != null && ` · ${targetWkg.toFixed(2)}W/kg`}
                {targets.cadence != null && ` · ${targets.cadence}rpm`}
            </div>

            {error && <div className="rg-warn">{error}</div>}
            {!rides && !error && <div className="pp-muted">라이딩 불러오는 중…</div>}
            {rides && list.length === 0 && <div className="pp-muted">비교할 파워미터 라이딩이 없습니다.</div>}

            {ride && (
                <>
                    <div className="rg-cmp-nav">
                        <button className="rg-btn rg-btn-ghost" disabled={idx >= list.length - 1}
                                onClick={() => setIdx((i) => Math.min(list.length - 1, i + 1))} title="이전 라이딩">◀</button>
                        <select value={idx} onChange={(e) => setIdx(Number(e.target.value))}>
                            {list.map((r, i) => (
                                <option key={r.activityId} value={i}>
                                    {r.date.slice(2)} · {r.name ?? "라이딩"}{r.estFtp != null ? ` · ${r.estFtp}W` : ""}
                                </option>
                            ))}
                        </select>
                        <button className="rg-btn rg-btn-ghost" disabled={idx <= 0}
                                onClick={() => setIdx((i) => Math.max(0, i - 1))} title="다음(최근) 라이딩">▶</button>
                    </div>
                    <label className="rg-ai-check" style={{ marginTop: 6 }}>
                        <input type="checkbox" checked={onlyFtp} onChange={(e) => setOnlyFtp(e.target.checked)} />
                        20분 이상 파워 기록이 있는 라이딩만 ({idx + 1}/{list.length})
                    </label>

                    <div className="rg-cmp-ride">
                        <Link to={`/records/riding/${ride.activityId}`}><b>{ride.name ?? "라이딩"}</b></Link>
                        <div className="pp-muted">
                            {ride.date} · {ride.km}km · {ride.hours}시간 · NP {ride.np}W
                            {ride.avgHr != null && ` · ♥${ride.avgHr}`}
                        </div>
                        {intensity != null && (
                            <div className="pp-muted">목표 FTP 대비 강도(NP) <b>{intensity}%</b>
                                {ride.best5m != null && ` · 5분 최고 ${ride.best5m}W`}</div>
                        )}
                    </div>

                    <div className="rg-cmp-rows">
                        {rows.map((r) => (
                            <div key={r.label} className={`rg-cmp-row ${r.tone}`} title={r.hint}>
                                <div className="rg-cmp-label"><GlossaryText>{r.label}</GlossaryText></div>
                                <div className="rg-cmp-vals">
                                    <b>{r.value}</b> <span className="pp-muted">/ 목표 {r.target}</span>
                                </div>
                                {r.diff && <div className="rg-cmp-diff">{r.diff}</div>}
                                {r.pct != null && (
                                    <div className="rg-cmp-bar">
                                        <div style={{ width: `${Math.max(0, Math.min(100, r.pct / 1.2))}%` }} />
                                        <i style={{ left: `${100 / 1.2}%` }} />
                                    </div>
                                )}
                            </div>
                        ))}
                    </div>
                    <div className="pp-muted rg-cmp-foot">막대의 세로선이 목표(100%)예요. 초록 = 목표 달성, 노랑 = 근접, 빨강 = 부족.</div>

                    <ReviewBox ride={ride} targets={targets} />
                </>
            )}
        </section>
    );
}

const VERDICT_LABEL: Record<string, string> = { good: "충분", near: "근접", short: "부족", na: "판단 불가" };
const VERDICT_TONE: Record<string, Row["tone"]> = { good: "good", near: "near", short: "bad", na: "none" };

/** 이 라이딩 AI 분석 — 라이딩·목표별로 결과를 기억해 두고 넘겨 볼 때 다시 부르지 않는다 */
function ReviewBox({ ride, targets }: { ride: PastRide; targets: CompareTargets }) {
    const [reviews, setReviews] = useState<Record<string, RideReview>>({});
    const [loading, setLoading] = useState<string | null>(null);
    const [error, setError] = useState<string | null>(null);

    const key = `${ride.activityId}|${targets.ftp}|${targets.weight}|${targets.cadence}`;
    const review = reviews[key];
    useEffect(() => { setError(null); }, [key]);

    const run = async (fresh: boolean) => {
        setLoading(key);
        setError(null);
        try {
            const r = await fetchRideReview(ride.activityId, {
                label: targets.label, ftp: targets.ftp, weight: targets.weight, cadence: targets.cadence,
                startDate: targets.plan?.startDate, targetDate: targets.plan?.targetDate, startFtp: targets.plan?.startFtp,
            }, fresh);
            setReviews((m) => ({ ...m, [key]: r }));
        } catch (e) {
            setError((e as Error).message);
        } finally {
            setLoading(null);
        }
    };

    return (
        <div className="rg-review">
            {!review && (
                <button className="rg-btn" style={{ width: "100%" }} disabled={!!loading || !targets.ftp} onClick={() => run(false)}>
                    {loading === key ? "AI 가 분석 중… (20~40초)" : "🤖 이 라이딩 AI 분석 — 목표 대비 뭐가 부족했나"}
                </button>
            )}
            {!targets.ftp && <div className="pp-muted" style={{ fontSize: 12 }}>목표 FTP 가 있어야 분석할 수 있어요.</div>}
            {error && <div className="rg-warn" style={{ fontSize: 12, marginTop: 6 }}>{error}</div>}

            {review && (
                <div className="rg-review-body">
                    <div className="rg-review-type">🤖 {review.rideType}</div>
                    <div className="rg-review-summary"><GlossaryText>{review.summary}</GlossaryText></div>

                    {review.metrics.map((m) => (
                        <details key={m.metric} className={`rg-review-metric ${VERDICT_TONE[m.verdict] ?? "none"}`} open={m.verdict === "short"}>
                            <summary>
                                <span className="rg-review-name">{m.metric}</span>
                                <span className="rg-review-verdict">{VERDICT_LABEL[m.verdict] ?? m.verdict}</span>
                                {m.gap && <span className="rg-review-gap">{m.gap}</span>}
                            </summary>
                            {m.meaning && <p><b>뜻</b> <GlossaryText>{m.meaning}</GlossaryText></p>}
                            {m.reason && <p><b>이번 라이딩</b> <GlossaryText>{m.reason}</GlossaryText></p>}
                            {m.tip && <p><b>다음엔</b> <GlossaryText>{m.tip}</GlossaryText></p>}
                        </details>
                    ))}

                    {review.takeaways.length > 0 && (
                        <ul className="rg-reasons">
                            {review.takeaways.map((t) => <li key={t}><GlossaryText>{t}</GlossaryText></li>)}
                        </ul>
                    )}
                    {review.studyTerms.length > 0 && (
                        <div className="rg-review-study">
                            📚 공부할 용어:{" "}
                            {review.studyTerms.map((t, i) => (
                                <span key={t}>{i > 0 && " · "}<GlossaryText>{t}</GlossaryText></span>
                            ))}
                            {" "}— <Link to="/guide/glossary">용어 사전</Link>
                        </div>
                    )}
                    <button className="rg-btn rg-btn-ghost" style={{ marginTop: 8 }} disabled={!!loading} onClick={() => run(true)}>
                        {loading === key ? "다시 분석 중…" : "다시 분석"}
                    </button>
                </div>
            )}
        </div>
    );
}
