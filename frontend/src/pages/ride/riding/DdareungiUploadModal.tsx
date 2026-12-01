import {useCallback, useState} from "react";
import {useDropzone} from "react-dropzone";
import {shrinkImage} from "@/lib/shrinkImage";

// 따릉이 이용내역 캡처 → 활동 추가.
// 1) 미리보기(dryRun)로 인식 결과를 보여주고 2) "저장"을 누르면 같은 이미지로 다시 저장 요청한다.
// 인식이 수십 초 걸려 한 요청으로 기다리면 모바일 회선에서 끊기므로("Failed to fetch"),
// 서버에 작업으로 등록하고 결과를 폴링한다. 업로드 전에 이미지를 줄여 전송 시간도 줄인다.
interface RideResult {
    status: "saved" | "duplicate" | "preview" | "fail";
    activityId?: number;
    rentStation?: string;
    returnStation?: string;
    rentTime?: string;
    returnTime?: string;
    distanceKm?: number;
    durationMin?: number;
    calories?: number;
    caloriesSource?: "screen" | "met";
    routeSource?: "route" | "straight" | "none";
    message?: string;
}

interface FileResult {
    filename: string;
    status: string;
    message?: string;
    rides: RideResult[];
}

const STATUS_LABEL: Record<string, string> = {
    preview: "🔎 미리보기",
    saved: "✅ 저장됨",
    duplicate: "⏭️ 이미 있음",
    fail: "❌ 실패",
    replace: "🔁 캡처 기록 교체",
    replaced: "✅ 교체됨",
};

interface Job {
    id: string;
    status: "running" | "done" | "error";
    total: number;
    done: number;
    results: FileResult[];
    message?: string;
}

const POLL_MS = 2000;
const POLL_LIMIT_MS = 5 * 60 * 1000;
const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms));

async function runJob(targets: File[], dryRun: boolean, onProgress: (j: Job) => void): Promise<FileResult[]> {
    const formData = new FormData();
    for (const f of await Promise.all(targets.map(shrinkImage))) formData.append("files", f);

    const res = await fetch(`/api/ddareungi/upload/jobs?dryRun=${dryRun}`, {method: "POST", body: formData});
    if (res.status === 403) throw new Error("관리자 로그인이 필요합니다");
    if (!res.ok) throw new Error(`업로드 실패 (HTTP ${res.status})`);
    let job: Job = await res.json();
    onProgress(job);

    const startedAt = Date.now();
    let netErrors = 0;
    while (job.status === "running") {
        if (Date.now() - startedAt > POLL_LIMIT_MS) throw new Error("처리가 너무 오래 걸립니다. 잠시 후 다시 시도해 주세요");
        await sleep(POLL_MS);
        try {
            const r = await fetch(`/api/ddareungi/upload/jobs/${job.id}`);
            if (r.status === 404) throw new Error("작업을 찾을 수 없습니다 (서버 재시작?) — 다시 올려 주세요");
            if (!r.ok) throw new Error(`상태 확인 실패 (HTTP ${r.status})`);
            job = await r.json();
            netErrors = 0;
            onProgress(job);
        } catch (e) {
            // 폴링 한두 번의 네트워크 끊김은 다음 폴링에서 회복
            if (e instanceof TypeError && ++netErrors < 5) continue;
            throw e;
        }
    }
    if (job.status === "error") throw new Error(job.message || "처리 중 오류");
    return job.results;
}

const ROUTE_LABEL: Record<string, string> = {
    route: "추정 경로",
    straight: "직선 표시",
    none: "경로 없음",
};

const fmtTime = (s?: string) => (s ? s.replace("T", " ").slice(5, 16) : "-");

// Strava 에서 "따릉이" 장비로 기록된 활동 가져오기
interface StravaRide {
    // replace = 캡처로 올린 같은 시간대 기록을 Strava 데이터로 교체할 예정, replaced = 교체함
    status: "saved" | "replaced" | "duplicate" | "preview" | "replace" | "fail";
    activityId?: number;
    stravaId: number;
    name?: string;
    rentStation?: string;
    returnStation?: string;
    startTime?: string;
    endTime?: string;
    distanceKm?: number;
    durationMin?: number;
    calories?: number;
    caloriesSource?: "strava" | "met";
    avgHeartRate?: number;
    hasRoute: boolean;
    message?: string;
}

interface StravaResult {
    gears: string[];
    scanned: number;
    rides: StravaRide[];
    message?: string;
}

const STRAVA_DAYS = [7, 30, 90];

async function stravaImport(days: number, dryRun: boolean): Promise<StravaResult> {
    const res = await fetch(`/api/ddareungi/strava/import?days=${days}&dryRun=${dryRun}`, {method: "POST"});
    if (res.status === 403) throw new Error("관리자 로그인이 필요합니다");
    const body = await res.json().catch(() => null);
    if (!res.ok) throw new Error(body?.message ?? `HTTP ${res.status}`);
    return body as StravaResult;
}

function StravaSection({onSuccess}: {onSuccess: () => void}) {
    const [days, setDays] = useState(30);
    const [busy, setBusy] = useState<"" | "preview" | "save">("");
    const [result, setResult] = useState<StravaResult | null>(null);
    const [error, setError] = useState<string | null>(null);

    const run = async (dryRun: boolean) => {
        setBusy(dryRun ? "preview" : "save");
        setError(null);
        try {
            const r = await stravaImport(days, dryRun);
            setResult(r);
            if (!dryRun && r.rides.some(x => x.status === "saved" || x.status === "replaced")) onSuccess();
        } catch (e) {
            setError(`Strava 가져오기 실패: ${(e as Error).message}`);
        } finally {
            setBusy("");
        }
    };

    const newCount = result?.rides.filter(r => r.status === "preview").length ?? 0;
    const replaceCount = result?.rides.filter(r => r.status === "replace").length ?? 0;
    const savable = newCount + replaceCount > 0;

    return (
        <div style={{background: "#0f172a", borderRadius: 8, padding: 12, marginBottom: 14}}>
            <div style={{display: "flex", alignItems: "center", gap: 8, flexWrap: "wrap"}}>
                <span style={{color: "#fc4c02", fontWeight: 600, fontSize: 14}}>Strava에서 가져오기</span>
                <select value={days} onChange={e => { setDays(Number(e.target.value)); setResult(null); }}
                        disabled={!!busy}
                        style={{background: "#1e293b", color: "#e2e8f0", border: "1px solid #334155", borderRadius: 6, padding: "4px 6px", fontSize: 12}}>
                    {STRAVA_DAYS.map(d => <option key={d} value={d}>최근 {d}일</option>)}
                </select>
                <button disabled={!!busy} onClick={() => run(true)} style={{
                    marginLeft: "auto", padding: "6px 12px", borderRadius: 6, border: "none",
                    background: "#fc4c02", color: "#fff", fontSize: 13, cursor: "pointer"
                }}>
                    {busy === "preview" ? "찾는 중…" : "찾기"}
                </button>
            </div>
            <p style={{color: "#64748b", fontSize: 11, margin: "6px 0 0"}}>
                Strava 장비(Gear) 이름이 "따릉이"인 활동만 가져와요. 실제 GPS 경로·심박이 같이 들어오고,
                같은 시간대에 캡처로 올린 따릉이 기록이 있으면 그 기록을 Strava 데이터로 교체해요.
            </p>
            {error && <p style={{color: "#f87171", fontSize: 12, margin: "8px 0 0"}}>{error}</p>}
            {result && (
                <div style={{marginTop: 8}}>
                    <div style={{color: "#64748b", fontSize: 11, marginBottom: 4}}>
                        Strava 활동 {result.scanned}건 확인
                        {result.gears.length > 0 && ` · 장비: ${result.gears.join(", ")}`}
                    </div>
                    {result.message && <div style={{color: "#fbbf24", fontSize: 12}}>{result.message}</div>}
                    <div style={{maxHeight: 220, overflowY: "auto", display: "flex", flexDirection: "column", gap: 4}}>
                        {result.rides.map(r => (
                            <div key={r.stravaId} style={{background: "#1e293b", borderRadius: 6, padding: "6px 10px"}}>
                                <div style={{display: "flex", justifyContent: "space-between", color: "#e2e8f0", fontSize: 13, gap: 8}}>
                                    <span>{r.rentStation && r.returnStation ? `${r.rentStation} → ${r.returnStation}` : (r.name ?? "따릉이")}</span>
                                    <span style={{whiteSpace: "nowrap"}}>{STATUS_LABEL[r.status] ?? r.status}</span>
                                </div>
                                <div style={{color: "#94a3b8", fontSize: 12, marginTop: 2}}>
                                    {fmtTime(r.startTime)} ~ {fmtTime(r.endTime)}
                                    {r.distanceKm != null && ` · ${r.distanceKm}km`}
                                    {r.durationMin != null && ` · ${r.durationMin}분`}
                                    {r.avgHeartRate != null && ` · ♥${r.avgHeartRate}`}
                                    {r.calories != null && ` · ${r.calories}kcal${r.caloriesSource === "met" ? "(추정)" : ""}`}
                                    {r.hasRoute ? " · GPS 경로" : " · 경로 없음"}
                                </div>
                                {r.message && <div style={{color: "#fbbf24", fontSize: 11, marginTop: 2}}>{r.message}</div>}
                            </div>
                        ))}
                    </div>
                    {savable && (
                        <button disabled={!!busy} onClick={() => run(false)} style={{
                            marginTop: 8, width: "100%", padding: "8px 0", borderRadius: 8,
                            background: "#15803d", border: "none", color: "#f0fdf4", fontSize: 14, cursor: "pointer"
                        }}>
                            {busy === "save" ? "저장 중…"
                                : [newCount > 0 && `${newCount}건 추가`, replaceCount > 0 && `${replaceCount}건 교체`]
                                    .filter(Boolean).join(" · ")}
                        </button>
                    )}
                </div>
            )}
        </div>
    );
}

export default function DdareungiUploadModal({onClose, onSuccess}: {
    onClose: () => void;
    onSuccess: () => void;
}) {
    const [files, setFiles] = useState<File[]>([]);
    const [results, setResults] = useState<FileResult[]>([]);
    const [busy, setBusy] = useState<"" | "preview" | "save">("");
    const [error, setError] = useState<string | null>(null);
    const [saved, setSaved] = useState(false);
    const [progress, setProgress] = useState<{done: number; total: number} | null>(null);

    const send = useCallback(async (targets: File[], dryRun: boolean) => {
        setBusy(dryRun ? "preview" : "save");
        setError(null);
        setProgress(null);
        try {
            const data = await runJob(targets, dryRun, (j) => {
                setProgress({done: j.done, total: j.total});
                if (j.results.length) setResults(j.results);
            });
            setResults(data);
            if (!dryRun) {
                setSaved(true);
                if (data.some(f => f.rides.some(r => r.status === "saved"))) onSuccess();
            }
        } catch (e) {
            setError(`요청 실패: ${(e as Error).message}`);
        } finally {
            setBusy("");
        }
    }, [onSuccess]);

    const onDrop = useCallback((accepted: File[]) => {
        if (!accepted.length) return;
        setFiles(accepted);
        setSaved(false);
        send(accepted, true);
    }, [send]);

    const {getRootProps, getInputProps, isDragActive} = useDropzone({
        onDrop,
        accept: {"image/png": [".png"], "image/jpeg": [".jpg", ".jpeg"], "image/webp": [".webp"]},
        multiple: true,
    });

    const savable = !saved && results.some(f => f.rides.some(r => r.status === "preview"));

    return (
        <div style={{
            position: "fixed", inset: 0, background: "rgba(0,0,0,0.6)",
            display: "flex", alignItems: "center", justifyContent: "center", zIndex: 1000
        }}>
            <div style={{background: "#1e293b", borderRadius: 12, padding: 24, width: 520, maxWidth: "92vw"}}>
                <div style={{display: "flex", justifyContent: "space-between", alignItems: "center", marginBottom: 12}}>
                    <h3 style={{color: "#e2e8f0", margin: 0}}>🚲 따릉이 기록 추가</h3>
                    <button onClick={onClose} style={{
                        background: "none", border: "none", color: "#94a3b8", fontSize: 20, cursor: "pointer"
                    }}>✕
                    </button>
                </div>
                <StravaSection onSuccess={onSuccess}/>

                <p style={{color: "#64748b", fontSize: 12, margin: "0 0 12px"}}>
                    또는 따릉이 앱 이용내역 화면 캡처를 올리면 대여·반납 정보와 칼로리를 읽고,
                    대여소 사이 자전거 길찾기로 경로를 추정해 활동으로 추가합니다.
                </p>

                <div {...getRootProps()} style={{
                    border: `2px dashed ${isDragActive ? "#22c55e" : "#334155"}`,
                    borderRadius: 8, padding: 28, textAlign: "center", cursor: "pointer",
                    background: isDragActive ? "rgba(34,197,94,0.1)" : "transparent"
                }}>
                    <input {...getInputProps()} />
                    <div style={{fontSize: 32, marginBottom: 6}}>🖼️</div>
                    <p style={{color: "#94a3b8", margin: 0}}>
                        {isDragActive ? "이미지를 놓으세요" : "캡처 이미지를 드래그하거나 클릭해서 선택 (png/jpg)"}
                    </p>
                </div>

                {busy && (
                    <p style={{color: "#94a3b8", textAlign: "center", marginTop: 14}}>
                        ⏳ {busy === "preview" ? "이미지 인식 중" : "저장 중"}
                        {progress && progress.total > 1 ? ` (${progress.done}/${progress.total})` : ""}… 보통 20~60초 걸려요
                    </p>
                )}
                {error && <p style={{color: "#f87171", fontSize: 13, marginTop: 12}}>{error}</p>}

                {results.length > 0 && (
                    <div style={{marginTop: 14, maxHeight: 300, overflowY: "auto", display: "flex", flexDirection: "column", gap: 8}}>
                        {results.map((f, i) => (
                            <div key={i}>
                                <div style={{color: "#64748b", fontSize: 12, marginBottom: 4}}>
                                    {f.filename} {f.message && <span style={{color: "#f87171"}}>— {f.message}</span>}
                                </div>
                                {f.rides.map((r, j) => (
                                    <div key={j} style={{background: "#0f172a", borderRadius: 6, padding: "8px 12px", marginBottom: 4}}>
                                        <div style={{display: "flex", justifyContent: "space-between", color: "#e2e8f0", fontSize: 13}}>
                                            <span>{r.rentStation ?? "?"} → {r.returnStation ?? "?"}</span>
                                            <span>{STATUS_LABEL[r.status] ?? r.status}</span>
                                        </div>
                                        <div style={{color: "#94a3b8", fontSize: 12, marginTop: 2}}>
                                            {fmtTime(r.rentTime)} ~ {fmtTime(r.returnTime)}
                                            {r.distanceKm != null && ` · ${r.distanceKm}km`}
                                            {r.durationMin != null && ` · ${r.durationMin}분`}
                                            {r.calories != null && ` · ${r.calories}kcal${r.caloriesSource === "met" ? "(추정)" : ""}`}
                                            {r.routeSource && ` · ${ROUTE_LABEL[r.routeSource]}`}
                                        </div>
                                        {r.message && <div style={{color: "#fbbf24", fontSize: 11, marginTop: 2}}>{r.message}</div>}
                                    </div>
                                ))}
                            </div>
                        ))}
                    </div>
                )}

                {savable && (
                    <button
                        disabled={!!busy}
                        onClick={() => send(files, false)}
                        style={{
                            marginTop: 14, width: "100%", padding: "10px 0", borderRadius: 8,
                            background: "#15803d", border: "none", color: "#f0fdf4", fontSize: 14, cursor: "pointer"
                        }}
                    >
                        저장
                    </button>
                )}
            </div>
        </div>
    );
}
