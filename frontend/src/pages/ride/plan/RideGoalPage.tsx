import { useEffect, useMemo, useRef, useState } from "react";
import { Link } from "react-router-dom";
import {
    archiveRideGoal, fetchAiRecommendation, fetchRideGoal, fetchRideSuggestion, saveRideGoal,
    type AiRecommendation, type Focus, type RideGoalView, type RideSuggestion,
} from "@/api/rideGoal";
import RideComparePanel, { type CompareTargets } from "./RideComparePanel";

import "@/styles/global.css";
import "@/styles/power-profile.css";
import "@/styles/ride-goal.css";

const FOCUS: { key: Focus; label: string; desc: string }[] = [
    { key: "FTP", label: "FTP 올리기", desc: "스윗스팟·역치" },
    { key: "ENDURANCE", label: "장거리 지구력", desc: "Z2 중심" },
    { key: "CLIMB", label: "업힐", desc: "W/kg·근지구력" },
    { key: "VO2", label: "VO2max", desc: "고강도 인터벌" },
];

const CAD_COLOR = ["#f87171", "#fb923c", "#34d399", "#60a5fa", "#a855f7"];
const WORKOUT_COLOR: Record<string, string> = {
    recovery: "#cbd5e1", endurance: "#60a5fa", tempo: "#34d399", sweetspot: "#facc15",
    threshold: "#fb923c", vo2: "#f87171", force: "#a16207", spinup: "#a855f7",
};

function addWeeks(weeks: number): string {
    const d = new Date();
    d.setDate(d.getDate() + weeks * 7);
    return d.toISOString().slice(0, 10);
}

export default function RideGoalPage() {
    const [data, setData] = useState<RideGoalView | null>(null);
    const [error, setError] = useState<string | null>(null);

    // 설정 폼
    const [focus, setFocus] = useState<Focus>("FTP");
    const [weeks, setWeeks] = useState(12);
    const [hours, setHours] = useState(6);
    const [sug, setSug] = useState<RideSuggestion | null>(null);
    const [targetFtp, setTargetFtp] = useState("");
    const [targetWeight, setTargetWeight] = useState("");
    const [targetCadence, setTargetCadence] = useState("");
    const [notes, setNotes] = useState("");
    const [saving, setSaving] = useState(false);
    const [msg, setMsg] = useState<string | null>(null);
    const [editing, setEditing] = useState(false);

    // AI 추천
    const [aiRequest, setAiRequest] = useState("");
    const [aiLetChoose, setAiLetChoose] = useState(true);
    const [aiLoading, setAiLoading] = useState(false);
    const [aiError, setAiError] = useState<string | null>(null);
    const [ai, setAi] = useState<AiRecommendation | null>(null);
    /** AI 값을 채운 조건(초점|기간|시간). 이 조건 그대로면 규칙 제안이 입력값을 덮어쓰지 않는다. */
    const aiParams = useRef<string | null>(null);

    const load = () => fetchRideGoal().then((v) => {
        setData(v);
        setFocus(v.suggestion.focus);
        setHours(v.suggestion.weeklyHours);
        setEditing(!v.goal);
    }).catch((e: Error) => setError(e.message));

    useEffect(() => { load(); }, []);

    // 초점·기간·주당 시간이 바뀌면 제안 다시 계산 → 입력값 채우기
    useEffect(() => {
        if (!data) return;
        const t = setTimeout(() => {
            fetchRideSuggestion(focus, weeks, hours).then((s) => {
                setSug(s);
                if (aiParams.current === `${focus}|${weeks}|${hours}`) return;
                aiParams.current = null;
                setTargetFtp(String(s.targetFtp));
                setTargetWeight(String(s.targetWeight));
                setTargetCadence(String(s.targetCadence));
            }).catch((e: Error) => setMsg(e.message));
        }, 250);
        return () => clearTimeout(t);
    }, [data, focus, weeks, hours]);

    const preview = useMemo(() => {
        if (!data) return null;
        const f = Number(targetFtp), w = Number(targetWeight);
        if (!f || !w) return null;
        const cur = data.current;
        return {
            wkg: (f / w).toFixed(2),
            ftpGain: Math.round((f / cur.ftp - 1) * 1000) / 10,
            perWeek: Math.round(((f - cur.ftp) / weeks) * 10) / 10,
        };
    }, [data, targetFtp, targetWeight, weeks]);

    if (error) return <div className="pp-page"><div className="pp-state">{error}</div></div>;
    if (!data) return <div className="pp-page"><div className="pp-state">파워·케이던스 기록 계산 중… (처음엔 몇 초 걸려요)</div></div>;

    const c = data.current;
    const g = data.goal;
    const p = data.progress;

    const onSave = async () => {
        setSaving(true);
        setMsg(null);
        try {
            await saveRideGoal({
                focus, targetDate: addWeeks(weeks), weeklyHours: hours,
                targetFtp: Number(targetFtp),
                targetWeight: targetWeight ? Number(targetWeight) : null,
                targetCadence: targetCadence ? Number(targetCadence) : null,
                notes: notes || null,
            });
            setMsg("목표를 저장했습니다.");
            await load();
        } catch (e) {
            setMsg((e as Error).message);
        } finally {
            setSaving(false);
        }
    };

    const onAi = async () => {
        setAiLoading(true);
        setAiError(null);
        try {
            const r = await fetchAiRecommendation({
                focus: aiLetChoose ? null : focus,
                weeks: aiLetChoose ? null : weeks,
                weeklyHours: aiLetChoose ? null : hours,
                request: aiRequest.trim() || null,
            });
            setAi(r);
            aiParams.current = `${r.focus}|${r.weeks}|${r.weeklyHours}`;
            setFocus(r.focus);
            setWeeks(r.weeks);
            setHours(r.weeklyHours);
            setTargetFtp(String(r.targetFtp));
            setTargetWeight(String(r.targetWeight));
            setTargetCadence(String(r.targetCadence));
            if (!notes && aiRequest.trim()) setNotes(aiRequest.trim());
        } catch (e) {
            setAiError((e as Error).message);
        } finally {
            setAiLoading(false);
        }
    };

    const weekOptions = Array.from(new Set([4, 6, 8, 10, 12, 16, 20, 24, weeks])).sort((a, b) => a - b);

    const onArchive = async () => {
        await archiveRideGoal();
        await load();
    };

    // 오른쪽 비교 패널의 기준: 목표를 정하는 중이면 입력값, 아니면 진행 중 목표
    const num = (s: string) => (s && Number(s) > 0 ? Number(s) : null);
    const compareTargets: CompareTargets = editing || !g
        ? { label: g ? "입력 중인 새 목표" : "입력 중인 목표", ftp: num(targetFtp), weight: num(targetWeight), cadence: num(targetCadence) }
        : {
            label: "진행 중 목표", ftp: g.targetFtp, weight: g.targetWeight, cadence: g.targetCadence,
            plan: { startDate: g.startDate, targetDate: g.targetDate, startFtp: g.startFtp, targetFtp: g.targetFtp },
        };

    return (
        <div className="pp-page rg-page">
          <div className="rg-layout">
          <div className="rg-main">
            <h1>라이딩 목표</h1>
            <div className="pp-subtitle">
                지금 파워·케이던스·신체 정보로 훈련 목표를 정합니다. 강도표는 <b>지금 FTP</b> 기준입니다.
                · <Link to="/records/power-profile">파워 프로필</Link>
                · <Link to="/plan/live">라이브 라이딩</Link>
            </div>

            {/* 지금 상태 */}
            <div className="pp-section-title">지금 상태</div>
            <div className="pp-grid">
                <Card title="FTP" value={`${c.ftp}`} unit="W" sub={c.ftpSource} />
                <Card title="W/kg" value={c.wkg.toFixed(2)} sub={c.riderTypeLabel ? `성향: ${c.riderTypeLabel}` : undefined} />
                <Card title="체중" value={`${c.weightKg}`} unit="kg"
                      sub={[c.heightCm && `키 ${c.heightCm}cm`, c.bmi && `BMI ${c.bmi}`].filter(Boolean).join(" · ") || undefined} />
                <Card title="평균 케이던스 (90일)" value={c.avgCadence == null ? "-" : `${c.avgCadence}`} unit="rpm"
                      sub={c.hardCadence == null ? `${c.cadenceRides}회 라이딩` : `강하게 밟을 때 ${c.hardCadence}rpm · ${c.cadenceRides}회`} />
                <Card title={c.maxHrEstimated ? "최대 심박 (추정)" : "최대 심박"} value={`${c.maxHr}`} unit="bpm" />
                <Card title="체성분 목표 체중" value={c.bodyGoalWeight == null ? "-" : `${c.bodyGoalWeight}`} unit="kg"
                      sub={c.bodyGoalDate ? `${c.bodyGoalDate}까지` : "체성분 목표에서 설정"} />
            </div>

            {c.cadenceBands.some((b) => b.pct > 0) && (
                <>
                    <div className="pp-section-title">케이던스 분포 (최근 90일, 코스팅 제외)</div>
                    <div className="pp-zonebar">
                        {c.cadenceBands.map((b, i) => b.pct > 0 && (
                            <div key={b.label} style={{ width: `${b.pct}%`, background: CAD_COLOR[i] }} title={`${b.label} rpm ${b.pct}%`} />
                        ))}
                    </div>
                    <div className="pp-zones">
                        {c.cadenceBands.map((b, i) => (
                            <div key={b.label} className="pp-zone">
                                <span className="pp-dot" style={{ background: CAD_COLOR[i] }} />
                                {b.label} rpm
                                <span className="pp-muted">{b.avgPower != null && `평균 ${b.avgPower}W`}</span>
                                <span className="pp-zone-pct">{b.pct}%</span>
                            </div>
                        ))}
                    </div>
                </>
            )}

            {/* 진행 중 목표 */}
            {g && p && (
                <section className="rg-panel">
                    <div className="rg-panel-head">
                        <div>
                            <div className="pp-section-title" style={{ margin: 0 }}>진행 중 목표 · {FOCUS.find((f) => f.key === g.focus)?.label ?? g.focus}</div>
                            <div className="pp-muted">{g.startDate} → {g.targetDate} · {p.weeksElapsed}/{p.weeksTotal}주 · {p.daysLeft}일 남음
                                {g.weeklyHours != null && ` · 주 ${g.weeklyHours}시간`}</div>
                        </div>
                        <div className="rg-actions">
                            {!editing && <button className="rg-btn" onClick={() => setEditing(true)}>새 목표로 바꾸기</button>}
                            <button className="rg-btn rg-btn-ghost" onClick={onArchive}>목표 내리기</button>
                        </div>
                    </div>

                    <ProgressRow label="기간" left="시작" right="목표일" pct={p.timePct} text={`${p.timePct}%`} />
                    <ProgressRow label="FTP" left={`${p.ftpStart ?? "-"}W`} right={`${p.ftpTarget}W`}
                                 pct={p.ftpPct ?? 0} text={`지금 ${p.ftpNow}W${p.ftpPct != null ? ` (${p.ftpPct}%)` : ""}`} />
                    {p.weightTarget != null && p.weightStart != null && (
                        <ProgressRow label="체중" left={`${p.weightStart}kg`} right={`${p.weightTarget}kg`}
                                     pct={p.weightStart === p.weightTarget ? 100 : (p.weightStart - p.weightNow) / (p.weightStart - p.weightTarget) * 100}
                                     text={`지금 ${p.weightNow}kg`} />
                    )}
                    {p.cadenceTarget != null && (
                        <div className="rg-line">케이던스: 시작 {p.cadenceStart ?? "-"} → 지금 {p.cadenceNow ?? "-"} → 목표 <b>{p.cadenceTarget}rpm</b></div>
                    )}

                    <div className="pp-table-wrap" style={{ marginTop: 12, marginBottom: 0 }}>
                        <table className="pp-table">
                            <thead><tr><th>중간 목표</th><th>날짜</th><th>FTP</th><th>체중</th><th>W/kg</th></tr></thead>
                            <tbody>
                            {p.milestones.map((m) => (
                                <tr key={m.week}>
                                    <td>{m.week}주차</td><td>{m.date}</td><td>{m.ftp}W</td>
                                    <td>{m.weight == null ? "-" : `${m.weight}kg`}</td><td>{m.wkg ?? "-"}</td>
                                </tr>
                            ))}
                            </tbody>
                        </table>
                    </div>
                    {g.notes && <div className="rg-line pp-muted">메모: {g.notes}</div>}
                </section>
            )}

            {/* 목표 정하기 */}
            {editing && (
                <section className="rg-panel">
                    <div className="pp-section-title" style={{ marginTop: 0 }}>{g ? "새 목표 정하기" : "목표 정하기"}</div>

                    <div className="rg-ai">
                        <div className="rg-ai-row">
                            <input type="text" value={aiRequest} disabled={aiLoading}
                                   placeholder="AI 에게 바라는 점 (선택) — 예: 3월 300km 브레베, 평일은 1시간만, 무릎 조심"
                                   onChange={(e) => setAiRequest(e.target.value)} />
                            <button className="rg-btn" disabled={aiLoading} onClick={onAi}>
                                {aiLoading ? "AI 가 분석 중… (20~40초)" : "🤖 AI 추천 받기"}
                            </button>
                        </div>
                        <label className="rg-ai-check">
                            <input type="checkbox" checked={aiLetChoose} onChange={(e) => setAiLetChoose(e.target.checked)} />
                            초점·기간·주당 시간도 AI 가 정하기 (끄면 아래에서 고른 값 기준)
                        </label>
                        {aiError && <div className="rg-warn">{aiError}</div>}
                        {ai && (
                            <div className="rg-ai-result">
                                <div className="rg-ai-summary">🤖 {ai.summary}</div>
                                <div className="pp-muted">
                                    {FOCUS.find((f) => f.key === ai.focus)?.label} · {ai.weeks}주 · 주 {ai.weeklyHours}시간 →
                                    FTP <b>{ai.targetFtp}W</b> · 체중 <b>{ai.targetWeight}kg</b> · <b>{ai.targetWkg}</b> W/kg · 케이던스 <b>{ai.targetCadence}rpm</b>
                                    (아래 칸에 채웠어요. 고쳐서 저장하세요)
                                </div>
                                {ai.reasons.length > 0 && (
                                    <ul className="rg-reasons">{ai.reasons.map((r) => <li key={r}>{r}</li>)}</ul>
                                )}
                                {ai.cautions.length > 0 && (
                                    <ul className="rg-reasons rg-cautions">{ai.cautions.map((r) => <li key={r}>⚠️ {r}</li>)}</ul>
                                )}
                                {ai.keySessions.length > 0 && (
                                    <div className="rg-ai-sessions">
                                        {ai.keySessions.map((k) => (
                                            <div key={k.title} className="rg-day"><div className="rg-day-title">{k.title}</div>
                                                <div className="pp-muted">{k.detail}</div></div>
                                        ))}
                                    </div>
                                )}
                            </div>
                        )}
                    </div>

                    <div className="rg-focus">
                        {FOCUS.map((f) => (
                            <button key={f.key} className={`rg-focus-btn${focus === f.key ? " on" : ""}`} onClick={() => setFocus(f.key)}>
                                <b>{f.label}</b><span>{f.desc}</span>
                            </button>
                        ))}
                    </div>

                    <div className="rg-form">
                        <label>기간
                            <select value={weeks} onChange={(e) => setWeeks(Number(e.target.value))}>
                                {weekOptions.map((w) => <option key={w} value={w}>{w}주 ({addWeeks(w)})</option>)}
                            </select>
                        </label>
                        <label>주당 훈련 시간
                            <input type="number" min={2} max={20} step={0.5} value={hours}
                                   onChange={(e) => setHours(Math.max(1, Number(e.target.value) || 1))} />
                        </label>
                        <label>목표 FTP (W)
                            <input type="number" value={targetFtp} onChange={(e) => setTargetFtp(e.target.value)} />
                        </label>
                        <label>목표 체중 (kg)
                            <input type="number" step={0.1} value={targetWeight} onChange={(e) => setTargetWeight(e.target.value)} />
                        </label>
                        <label>평지 목표 케이던스 (rpm)
                            <input type="number" value={targetCadence} onChange={(e) => setTargetCadence(e.target.value)} />
                        </label>
                        <label className="rg-wide">메모
                            <input type="text" value={notes} placeholder="예: 3월 브레베 300km 대비" onChange={(e) => setNotes(e.target.value)} />
                        </label>
                    </div>

                    {preview && (
                        <div className="rg-preview">
                            목표 W/kg <b>{preview.wkg}</b> (지금 {c.wkg.toFixed(2)})
                            · FTP {preview.ftpGain >= 0 ? "+" : ""}{preview.ftpGain}% · 주당 {preview.perWeek}W
                            {preview.ftpGain > 12 && <span className="rg-warn"> · 이 기간엔 꽤 공격적인 목표예요</span>}
                        </div>
                    )}
                    {sug && !ai && (
                        <ul className="rg-reasons">
                            {sug.reasons.map((r) => <li key={r}>{r}</li>)}
                        </ul>
                    )}

                    <div className="rg-actions">
                        <button className="rg-btn" disabled={saving || !targetFtp} onClick={onSave}>{saving ? "저장 중…" : "이 목표로 저장"}</button>
                        {g && <button className="rg-btn rg-btn-ghost" onClick={() => setEditing(false)}>취소</button>}
                        {msg && <span className="pp-muted">{msg}</span>}
                    </div>
                </section>
            )}

            {/* 훈련 강도표 */}
            <div className="pp-section-title">훈련 강도표 (FTP {c.ftp}W · 최대 심박 {c.maxHr} 기준)</div>
            <div className="pp-table-wrap">
                <table className="pp-table">
                    <thead><tr><th>훈련</th><th>파워</th><th>케이던스</th><th>심박</th><th>예시</th><th>목적</th></tr></thead>
                    <tbody>
                    {data.workouts.map((w) => (
                        <tr key={w.key}>
                            <td><span className="pp-dot" style={{ background: WORKOUT_COLOR[w.key] }} /> {w.name} <span className="pp-muted">{w.zone}</span></td>
                            <td><b>{w.fromW}~{w.toW}</b>W</td>
                            <td>{w.cadenceFrom}~{w.cadenceTo}</td>
                            <td>{w.hrFrom}~{w.hrTo}</td>
                            <td className="rg-left">{w.example}</td>
                            <td className="rg-left pp-muted">{w.purpose}</td>
                        </tr>
                    ))}
                    </tbody>
                </table>
            </div>

            {/* 주간 구성 */}
            <div className="pp-section-title">주간 구성 예시 (주 {g?.weeklyHours ?? hours}시간 · {FOCUS.find((f) => f.key === (g?.focus ?? focus))?.label})</div>
            <div className="rg-week">
                {data.week.map((s) => (
                    <div key={s.day} className="rg-day" style={{ borderTopColor: WORKOUT_COLOR[s.workoutKey] }}>
                        <div className="rg-day-name">{s.day}</div>
                        <div className="rg-day-title">{s.title}</div>
                        <div className="pp-muted">{Math.floor(s.minutes / 60)}시간 {s.minutes % 60 ? `${s.minutes % 60}분` : ""}</div>
                    </div>
                ))}
            </div>
            <div className="pp-notes">
                나머지 요일은 쉬거나 30~60분 회복 주행. 4주마다 한 주는 시간을 60% 로 줄여 회복하고, 회복 주 끝에 20분 테스트로 FTP 를 다시 잽니다.
            </div>
          </div>
          <aside className="rg-side">
            <RideComparePanel targets={compareTargets} />
          </aside>
          </div>
        </div>
    );
}

function Card({ title, value, unit, sub }: { title: string; value: string; unit?: string; sub?: string }) {
    return (
        <div className="pp-card">
            <div className="pp-card-title">{title}</div>
            <div className="pp-card-value">{value}{unit && <span className="pp-card-unit">{unit}</span>}</div>
            {sub && <div className="pp-card-sub">{sub}</div>}
        </div>
    );
}

function ProgressRow({ label, left, right, pct, text }: { label: string; left: string; right: string; pct: number; text: string }) {
    const w = Math.max(0, Math.min(100, pct));
    return (
        <div className="rg-prog">
            <div className="rg-prog-label">{label}</div>
            <div className="rg-prog-edge">{left}</div>
            <div className="rg-prog-bar"><div style={{ width: `${w}%` }} /><span>{text}</span></div>
            <div className="rg-prog-edge">{right}</div>
        </div>
    );
}
