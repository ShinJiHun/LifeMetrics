import { useMemo, useState, type KeyboardEvent } from 'react';

export interface GearMapUsage {
    frontGear: number;
    rearGear: number;
    terrain: 'UPHILL' | 'FLAT' | 'DOWNHILL';
    durationSec: number;
    distance: number;
}

interface Props {
    chainringOuter?: number;
    chainringInner?: number;
    cassetteLabel?: string;
    speeds?: number;
    usage: GearMapUsage[];
}

interface Gear { front: number; rear: number }

const WHEEL_M = 2.136; // 바퀴 한 바퀴 거리(m)
const BAND_RPM = 85;   // 상황 띠 기준 케이던스
const BEST_RPM = 88;   // 자동 선택 목표 케이던스
const SLOW_RPM = 75;
const CASSETTE_12_11_34 = [11, 12, 13, 14, 15, 17, 19, 21, 24, 27, 30, 34];

const BANDS = [
    { max: 13, name: '급경사', lines: ['급경사'], color: '#fecaca' },
    { max: 19, name: '오르막', lines: ['오르막'], color: '#fed7aa' },
    { max: 24, name: '순항', lines: ['순항'], color: '#bbf7d0' },
    { max: 30, name: '빠른 평지', lines: ['빠른', '평지'], color: '#bae6fd' },
    { max: 34, name: '뒷바람', lines: ['뒷바람'], color: '#ddd6fe' },
    { max: Infinity, name: '내리막', lines: ['내리막'], color: '#e2e8f0' },
];
const AVOID = { name: '피하기', lines: ['피하기'], color: '#cbd5e1' };

const PRESETS = [
    { name: '급경사', kmh: 10 },
    { name: '오르막', kmh: 16 },
    { name: '순항', kmh: 22 },
    { name: '빠른 평지', kmh: 26 },
    { name: '뒷바람', kmh: 33 },
    { name: '내리막', kmh: 36 },
];

const rpmAt = (mps: number, g: Gear) => (mps / ((g.front / g.rear) * WHEEL_M)) * 60;
const kmhAt = (rpm: number, g: Gear) => (rpm / 60) * (g.front / g.rear) * WHEEL_M * 3.6;
const bandOf = (g: Gear) => {
    const v = kmhAt(BAND_RPM, g);
    return BANDS.find((b) => v < b.max) ?? BANDS[BANDS.length - 1];
};

const uniqueSorted = (nums: number[]) => Array.from(new Set(nums)).sort((a, b) => a - b);
// FIT 의 255(알 수 없음) 같은 값을 걸러낸다
const validCog = (t: number) => t >= 9 && t <= 60;

function buildRings({ chainringOuter, chainringInner, usage }: Props): number[] {
    const listed = [chainringInner, chainringOuter].filter((t): t is number => !!t && t > 0);
    if (listed.length > 0) return uniqueSorted(listed);
    // 제원이 없으면 가장 오래 쓴 체인링 2장
    const sec = new Map<number, number>();
    for (const u of usage) {
        if (u.frontGear >= 20 && u.frontGear <= 65) sec.set(u.frontGear, (sec.get(u.frontGear) ?? 0) + u.durationSec);
    }
    return uniqueSorted(Array.from(sec).sort((a, b) => b[1] - a[1]).slice(0, 2).map(([t]) => t));
}

/** 작은 톱니부터 */
function buildCogs({ cassetteLabel, speeds, usage }: Props): number[] {
    const m = cassetteLabel?.match(/(\d+)\s*[-~]\s*(\d+)/);
    const lo = m ? Number(m[1]) : null;
    const hi = m ? Number(m[2]) : null;
    // 구성을 정확히 아는 카세트는 그대로 쓴다 (기록에 섞인 다른 카세트·오류 톱니 제외)
    if (speeds === 12 && lo === 11 && hi === 34) return CASSETTE_12_11_34;
    const used = usage.map((u) => u.rearGear)
        .filter((t) => validCog(t) && (lo == null || t >= lo) && (hi == null || t <= hi));
    return uniqueSorted([...used, ...(lo != null && hi != null ? [lo, hi] : [])]);
}

function isCross(g: Gear, rings: number[], cogs: number[], speeds: number): boolean {
    // 체인링이 1장이거나 톱니 구성을 거의 모르면 판단하지 않는다
    if (rings.length < 2 || cogs.length < 6) return false;
    if (g.front === rings[0]) return cogs.slice(0, 2).includes(g.rear);
    if (g.front === rings[rings.length - 1]) return cogs.slice(speeds >= 11 ? -3 : -2).includes(g.rear);
    return false;
}

const pressable = (label: string, onPress: () => void) => ({
    role: 'button',
    tabIndex: 0,
    'aria-label': label,
    style: { cursor: 'pointer' },
    onClick: onPress,
    onKeyDown: (e: KeyboardEvent) => {
        if (e.key === 'Enter' || e.key === ' ') {
            e.preventDefault();
            onPress();
        }
    },
});

const COLOR = { selected: '#f97316', good: '#22c55e', low: '#ef4444', other: '#94a3b8', ring: '#64748b' };

/** 기어 지도: 속도별로 어떤 앞·뒤 기어가 알맞은지 뒤에서 본 구동계 그림으로 보여준다. */
export default function GearMap(props: Props) {
    const { chainringOuter, chainringInner, cassetteLabel, speeds, usage } = props;
    const [kmh, setKmh] = useState(22);
    const [manual, setManual] = useState<Gear | null>(null); // 직접 고른 기어. 속도를 바꾸면 자동으로 돌아간다

    const { rings, cogs } = useMemo(() => {
        const p = { chainringOuter, chainringInner, cassetteLabel, speeds, usage };
        return { rings: buildRings(p), cogs: buildCogs(p) };
    }, [chainringOuter, chainringInner, cassetteLabel, speeds, usage]);
    const speedCount = speeds ?? cogs.length;

    const auto = useMemo(() => {
        let best: Gear | null = null;
        let bestGap = Infinity;
        for (const front of rings) {
            for (const rear of cogs) {
                const g = { front, rear };
                const gap = Math.abs(rpmAt(kmh / 3.6, g) - BEST_RPM);
                if (!isCross(g, rings, cogs, speedCount) && gap < bestGap) {
                    best = g;
                    bestGap = gap;
                }
            }
        }
        return best;
    }, [rings, cogs, speedCount, kmh]);

    const flat = useMemo(() => {
        const rows = usage
            .filter((u) => u.terrain === 'FLAT' && u.durationSec > 0 && rings.includes(u.frontGear) && validCog(u.rearGear))
            .map((u) => {
                const gear = { front: u.frontGear, rear: u.rearGear };
                const mps = u.distance / u.durationSec;
                return { gear, sec: u.durationSec, kmh: mps * 3.6, rpm: rpmAt(mps, gear), band: bandOf(gear).name };
            })
            .sort((a, b) => b.sec - a.sec);
        const counted = rows.filter((r) => r.band !== '내리막');
        const total = counted.reduce((s, r) => s + r.sec, 0);
        const slow = counted.filter((r) => r.rpm < SLOW_RPM).reduce((s, r) => s + r.sec, 0);
        return { rows, slowPct: total > 0 ? Math.round((slow / total) * 100) : null };
    }, [usage, rings]);

    const sel = manual ?? auto;
    if (!sel) return null;

    const changeSpeed = (v: number) => {
        setKmh(v);
        setManual(null);
    };

    const selRpm = Math.round(rpmAt(kmh / 3.6, sel));
    const selCross = isCross(sel, rings, cogs, speedCount);
    const selBand = selCross ? AVOID : bandOf(sel);

    // ── 그림 배치 (뒤에서 본 모습: 왼쪽이 프레임·바퀴 쪽) ──
    const BASE = 190, PX = 3, RING_W = 54, CELL = 44, LEFT = 16, GAP = 56;
    const cassetteX = LEFT + rings.length * RING_W + GAP;
    const width = cassetteX + cogs.length * CELL + 16;
    const cogsDesc = [...cogs].reverse();
    const ringX = (t: number) => LEFT + rings.indexOf(t) * RING_W + RING_W / 2;
    const cogX = (t: number) => cassetteX + cogsDesc.indexOf(t) * CELL + CELL / 2;
    const top = (t: number) => BASE - t * PX;

    const cells = cogsDesc.map((rear) => {
        const g = { front: sel.front, rear };
        return isCross(g, rings, cogs, speedCount) ? AVOID : bandOf(g);
    });
    // 같은 상황이 이어지는 칸을 한 띠로 묶는다
    const runs: { band: (typeof cells)[number]; start: number; count: number }[] = [];
    cells.forEach((band, i) => {
        const last = runs[runs.length - 1];
        if (last && last.band === band) last.count++;
        else runs.push({ band, start: i, count: 1 });
    });

    return (
        <section style={{ marginTop: 32 }}>
            <h3 style={{ margin: '0 0 4px' }}>기어 지도</h3>
            <p style={{ margin: '0 0 12px', color: '#94a3b8', fontSize: 13 }}>
                속도를 고르면 {BEST_RPM}rpm에 가장 가까운 기어를 골라 줍니다. 그림의 체인링·톱니를 눌러 직접 고를 수도 있습니다.
            </p>

            <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap', marginBottom: 10 }}>
                {PRESETS.map((p) => (
                    <button
                        key={p.name}
                        type="button"
                        onClick={() => changeSpeed(p.kmh)}
                        style={{
                            padding: '6px 10px', borderRadius: 16, fontSize: 13, cursor: 'pointer',
                            border: `1px solid ${kmh === p.kmh ? COLOR.selected : '#cbd5e1'}`,
                            background: kmh === p.kmh ? '#fff7ed' : '#fff',
                            color: '#334155',
                        }}
                    >
                        {p.name} {p.kmh}
                    </button>
                ))}
            </div>
            <label style={{ display: 'flex', gap: 12, alignItems: 'center', marginBottom: 10, fontSize: 14 }}>
                <span style={{ width: 72 }}>{kmh} km/h</span>
                <input
                    type="range" min={8} max={40} step={1} value={kmh} aria-label="속도 (km/h)"
                    onChange={(e) => changeSpeed(Number(e.target.value))}
                    style={{ flex: 1, accentColor: COLOR.selected }}
                />
            </label>

            <div style={{ fontSize: 18, fontWeight: 600, marginBottom: 8 }}>
                {sel.front}×{sel.rear} · {selRpm}rpm · {selBand.name}
            </div>

            <div style={{ border: '1px solid #e5e7eb', borderRadius: 8, overflowX: 'auto', background: '#fff' }}>
                <svg width={width} height={270} viewBox={`0 0 ${width} 270`} style={{ display: 'block', margin: '0 auto' }}>
                    <text x={LEFT} y={16} fontSize={11} fill="#64748b">← 프레임 쪽 · 체인링</text>
                    <text x={width - 16} y={16} fontSize={11} fill="#64748b" textAnchor="end">카세트 · 왼쪽이 바퀴 쪽</text>

                    {rings.map((t) => {
                        const on = t === sel.front;
                        return (
                            <g key={t} {...pressable(`앞 ${t}T 선택`, () => setManual({ front: t, rear: sel.rear }))}>
                                <rect x={ringX(t) - RING_W / 2} y={24} width={RING_W} height={BASE + 4} fill="transparent" />
                                <rect x={ringX(t) - 9} y={top(t)} width={18} height={t * PX} rx={4} fill={on ? COLOR.selected : COLOR.ring} />
                                <text x={ringX(t)} y={BASE + 16} fontSize={12} fontWeight={on ? 700 : 400} fill="#334155" textAnchor="middle">{t}T</text>
                            </g>
                        );
                    })}

                    {cogsDesc.map((t) => {
                        const on = t === sel.rear;
                        const rpm = Math.round(rpmAt(kmh / 3.6, { front: sel.front, rear: t }));
                        const fill = on ? COLOR.selected
                            : rpm < 70 ? COLOR.low
                                : rpm >= 80 && rpm <= 95 ? COLOR.good : COLOR.other;
                        return (
                            <g key={t} {...pressable(`뒤 ${t}T 선택, ${rpm}rpm`, () => setManual({ front: sel.front, rear: t }))}>
                                <rect x={cogX(t) - CELL / 2} y={24} width={CELL} height={BASE + 18} fill="transparent" />
                                <rect x={cogX(t) - 9} y={top(t)} width={18} height={t * PX} rx={4} fill={fill} />
                                <text x={cogX(t)} y={BASE + 16} fontSize={12} fontWeight={on ? 700 : 400} fill="#334155" textAnchor="middle">{t}T</text>
                                <text x={cogX(t)} y={BASE + 31} fontSize={11} fill="#64748b" textAnchor="middle">{rpm}</text>
                            </g>
                        );
                    })}
                    <text x={cassetteX - 6} y={BASE + 31} fontSize={11} fill="#64748b" textAnchor="end">rpm</text>

                    {/* 체인 */}
                    <line
                        x1={ringX(sel.front)} y1={top(sel.front)} x2={cogX(sel.rear)} y2={top(sel.rear)}
                        stroke={selCross ? COLOR.low : COLOR.selected} strokeWidth={3}
                        strokeDasharray={selCross ? '6 4' : undefined} pointerEvents="none"
                    />

                    {runs.map((r) => {
                        const x = cassetteX + r.start * CELL;
                        const lines = r.count > 1 ? [r.band.name] : r.band.lines;
                        return (
                            <g key={r.start}>
                                <rect x={x + 1} y={BASE + 40} width={r.count * CELL - 2} height={32} rx={4} fill={r.band.color} />
                                {lines.map((line, i) => (
                                    <text
                                        key={line} x={x + (r.count * CELL) / 2}
                                        y={BASE + 60 + (i - (lines.length - 1) / 2) * 13}
                                        fontSize={11} fill="#1e293b" textAnchor="middle"
                                    >
                                        {line}
                                    </text>
                                ))}
                            </g>
                        );
                    })}
                </svg>
            </div>

            <p style={{ margin: '8px 0 0', color: '#64748b', fontSize: 12 }}>
                막대 색: 주황 = 선택 · 초록 = 80~95rpm · 빨강 = 70rpm 미만 · 회색 = 그 밖.
                아래 띠는 앞 {sel.front}T를 {BAND_RPM}rpm으로 돌릴 때 어울리는 상황이고, '피하기'는 체인이 많이 비틀어지는 기어입니다.
            </p>
            {speeds != null && cogs.length !== speeds && (
                <p style={{ margin: '4px 0 0', color: '#b45309', fontSize: 12 }}>
                    카세트는 {speeds}단인데 톱니 {cogs.length}종류로 그렸습니다. 등록된 범위와 주행 기록으로 추정해서 실제와 다를 수 있습니다.
                </p>
            )}

            {flat.rows.length > 0 && (
                <div style={{ marginTop: 20 }}>
                    <h4 style={{ margin: '0 0 4px' }}>평지에서 내가 쓴 기어</h4>
                    {flat.slowPct != null && (
                        <p style={{ margin: '0 0 8px', fontSize: 14 }}>
                            평균 {SLOW_RPM}rpm 미만인 기어를 쓴 시간이 <b>{flat.slowPct}%</b>입니다(내리막용 기어 제외).
                        </p>
                    )}
                    <div style={{ maxHeight: 320, overflow: 'auto', border: '1px solid #e5e7eb', borderRadius: 8 }}>
                        <table style={{ width: '100%', borderCollapse: 'collapse', fontSize: 13, textAlign: 'right' }}>
                            <thead>
                                <tr style={{ color: '#64748b' }}>
                                    {['기어', '시간(분)', '평균 속도(km/h)', 'rpm', '상황'].map((h) => (
                                        <th key={h} style={{ padding: '6px 12px', fontWeight: 500 }}>{h}</th>
                                    ))}
                                </tr>
                            </thead>
                            <tbody>
                                {flat.rows.map((r) => (
                                    <tr key={`${r.gear.front}-${r.gear.rear}`} style={{ borderTop: '1px solid #f1f5f9' }}>
                                        <td style={{ padding: '6px 12px' }}>{r.gear.front}×{r.gear.rear}</td>
                                        <td style={{ padding: '6px 12px' }}>{Math.round(r.sec / 60).toLocaleString()}</td>
                                        <td style={{ padding: '6px 12px' }}>{r.kmh.toFixed(1)}</td>
                                        <td style={{ padding: '6px 12px', color: r.rpm < 70 ? '#dc2626' : undefined }}>{Math.round(r.rpm)}</td>
                                        <td style={{ padding: '6px 12px' }}>{r.band}</td>
                                    </tr>
                                ))}
                            </tbody>
                        </table>
                    </div>
                </div>
            )}
        </section>
    );
}
