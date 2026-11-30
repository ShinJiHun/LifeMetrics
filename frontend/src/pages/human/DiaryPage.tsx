// 휴먼 일기 (관리자 전용) — 하루 메모를 모으고, 밤 10시 배치가 만든 일기 초안을 확인·수정해 휴먼 블로그에 게시한다.
// 메모 출처: Claude 앱 대화 정리(파일·붙여넣기), Claude Code 대화 정리(서버는 NAS 폴더에 저장하면 자동으로 들어옴), 직접 입력.
// 문체 기준은 backend/src/main/resources/diary/style-guide.md 하나다.
import { useCallback, useEffect, useMemo, useState } from "react";
import type { ChangeEvent } from "react";
import { Link, useSearchParams } from "react-router-dom";
import ReactMarkdown from "react-markdown";
import remarkGfm from "remark-gfm";
import {
    addDiaryNote,
    deleteDiaryNote,
    discardDiaryEntry,
    errorMessage,
    syncPtSheet,
    fetchDiaryDay,
    fetchDiaryRecent,
    fetchDiarySubMenus,
    generateDiary,
    generateLectures,
    publishDiaryEntry,
    summarizeNoteAsLecture,
    updateDiaryEntry,
    type LectureScanResult,
    type DiaryDay,
    type DiaryEntry,
    type DiaryRecent,
    type DiarySubMenu,
    type NoteSource,
} from "@/api/diary";
import LectureCard from "./LectureCard";
import "@/styles/markdown.css";
import "@/styles/diary.css";

const SOURCE_LABEL: Record<NoteSource, string> = {
    app: "Claude 앱",
    cli: "Claude Code",
    gpt: "ChatGPT",
    gemini: "Gemini",
    ai: "기타 AI",
    manual: "직접",
};

const kstToday = () => new Date(Date.now() + 9 * 3600_000).toISOString().slice(0, 10);
const shiftDate = (d: string, days: number) => {
    const t = new Date(`${d}T00:00:00Z`);
    t.setUTCDate(t.getUTCDate() + days);
    return t.toISOString().slice(0, 10);
};
const weekday = (d: string) => "일월화수목금토"[new Date(`${d}T00:00:00Z`).getUTCDay()];

/** Claude 앱 '일기' 프로젝트 지침에 붙여 넣을 문장. 대화를 메모 파일로 정리하게 한다. */
const APP_PROJECT_GUIDE = `이 프로젝트는 하루 일기 메모를 모으는 곳이다.
내가 "메모 정리해줘"라고 하면 이 대화에서 오늘 있었던 일·생각·읽은 책 내용만 뽑아 마크다운으로 정리해 줘.
- 파일 이름: app-YYYY-MM-DD-주제.md (날짜는 오늘)
- 내용: 일어난 일을 시간 순으로 개조식. 내 말투와 느낌을 살리고, 대화에 없는 내용은 지어내지 않는다.
- 책 내용이 있으면 "## 책" 아래에 제목, 읽은 범위, 인상 깊은 문장, 내 생각을 따로 정리.
- 강연을 듣고 필기한 내용은 일기 메모와 섞지 말고 따로 파일을 만든다(app-YYYY-MM-DD-강연-주제.md): 강연마다 연사 이름을 앞에 두고 제목, 필기, 내 생각.
- 일기 문장으로 다듬지 않는다(일기는 사이트가 문체 가이드대로 쓴다).`;

export default function DiaryPage() {
    const [params, setParams] = useSearchParams();
    const date = params.get("date") ?? kstToday();
    const setDate = (d: string) => setParams(d === kstToday() ? {} : { date: d }, { replace: true });

    const [day, setDay] = useState<DiaryDay | null>(null);
    const [recent, setRecent] = useState<DiaryRecent[]>([]);
    const [subs, setSubs] = useState<DiarySubMenu[]>([]);
    const [diaryDefault, setDiaryDefault] = useState<number | undefined>(undefined);
    const [lectureDefault, setLectureDefault] = useState<number | null>(null);
    const [lectureMsg, setLectureMsg] = useState<string | null>(null);
    const [error, setError] = useState<string | null>(null);
    const [busy, setBusy] = useState<string | null>(null);
    const [showGuide, setShowGuide] = useState(false);

    const load = useCallback(async () => {
        setError(null);
        try {
            const [d, r] = await Promise.all([fetchDiaryDay(date), fetchDiaryRecent()]);
            setDay(d);
            setRecent(r);
        } catch (e) {
            setError(errorMessage(e));
        }
    }, [date]);

    useEffect(() => {
        setDay(null);
        setLectureMsg(null);
        load();
    }, [load]);

    const loadSubs = useCallback(() => {
        fetchDiarySubMenus()
            .then((r) => {
                setSubs(r.subs);
                setDiaryDefault(r.diaryDefault);
                setLectureDefault(r.lectureDefault);
            })
            .catch(() => setSubs([]));
    }, []);

    useEffect(loadSubs, [loadSubs]);

    const run = async (label: string, fn: () => Promise<unknown>) => {
        setBusy(label);
        setError(null);
        try {
            await fn();
            await load();
        } catch (e) {
            setError(errorMessage(e));
        } finally {
            setBusy(null);
        }
    };

    const onGenerate = () => {
        const edited = day?.diary?.edited || day?.book?.edited;
        if (edited && !window.confirm("직접 고친 초안이 있습니다. 다시 만들면 고친 내용이 사라집니다. 계속할까요?")) return;
        // 강연 요약을 먼저 만들어야 일기가 강연을 한두 줄로만 쓴다. 강연 쪽이 실패해도 일기는 만든다.
        run("generate", async () => {
            await scanLectures();
            await generateDiary(date);
        });
    };

    const scanLectures = async () => {
        let r: LectureScanResult;
        try {
            r = await generateLectures(date);
        } catch (e) {
            setLectureMsg(`강연 찾기 실패: ${errorMessage(e)}`);
            return;
        }
        const parts = [];
        if (r.scanned === 0) parts.push("새로 확인할 메모 없음");
        else parts.push(`메모 ${r.scanned}건 확인 · 강연 요약 ${r.created}건`);
        if (r.errors.length) parts.push(`실패: ${r.errors.join(" / ")}`);
        setLectureMsg(parts.join(" · "));
    };

    const lecturesPerNote = useMemo(() => {
        const m = new Map<number, number>();
        for (const l of day?.lectures ?? []) if (l.sourceNoteId != null) m.set(l.sourceNoteId, (m.get(l.sourceNoteId) ?? 0) + 1);
        return m;
    }, [day]);

    const recordSummary = useMemo(() => summarizeRecords(day?.records), [day]);

    return (
        <div className="diary-page">
            <header className="diary-head">
                <h1>📔 일기</h1>
                <div className="diary-datenav">
                    <button onClick={() => setDate(shiftDate(date, -1))} aria-label="전날">◀</button>
                    <input type="date" value={date} max={kstToday()} onChange={(e) => e.target.value && setDate(e.target.value)} />
                    <span className="diary-weekday">({weekday(date)})</span>
                    <button onClick={() => setDate(shiftDate(date, 1))} disabled={date >= kstToday()} aria-label="다음날">▶</button>
                    {date !== kstToday() && <button onClick={() => setDate(kstToday())}>오늘</button>}
                </div>
                <Link className="diary-link" to="/human/lectures">
                    🎤 강연 목록
                </Link>
                <button className="diary-link" onClick={() => setShowGuide((v) => !v)}>
                    {showGuide ? "사용법 닫기" : "사용법"}
                </button>
            </header>

            {showGuide && <Guide />}

            {recent.length > 0 && (
                <div className="diary-recent">
                    {recent.slice(0, 14).map((r) => (
                        <button key={r.date} className={`chip ${r.date === date ? "on" : ""}`} onClick={() => setDate(r.date)}>
                            {r.date.slice(5)}
                            <span className={`dot ${r.diary ?? "none"}`} title={r.diary === "published" ? "게시함" : r.diary === "draft" ? "초안" : "초안 없음"} />
                        </button>
                    ))}
                </div>
            )}

            {error && <div className="diary-error">{error}</div>}
            {!day && !error && <div className="diary-muted">불러오는 중…</div>}

            {day && (
                <div className="diary-grid">
                    <section className="diary-col">
                        <h2>
                            메모 <span className="diary-count">{day.notes.length}</span>
                        </h2>
                        {recordSummary && <div className="diary-records">오늘 기록: {recordSummary}</div>}
                        <UploadZone date={date} busy={busy === "note"} onAdd={(fn) => run("note", fn)} />
                        {day.notes.length === 0 && <p className="diary-muted">아직 메모가 없습니다. 위에 .md 파일을 올리거나 아래에 붙여넣으세요.</p>}
                        {day.notes.map((n) => (
                            <NoteCard
                                key={n.id}
                                note={n}
                                lectureCount={lecturesPerNote.get(n.id) ?? 0}
                                busy={!!busy}
                                onDelete={() => run("note", () => deleteDiaryNote(n.id))}
                                onLecture={() => run("lecture", () => summarizeNoteAsLecture(n.id))}
                            />
                        ))}
                        <NoteForm date={date} busy={busy === "note"} onAdd={(fn) => run("note", fn)} />
                    </section>

                    <section className="diary-col">
                        <div className="diary-entry-head">
                            <h2>초안</h2>
                            {day.diary?.status !== "published" && (
                                <button className="primary" onClick={onGenerate} disabled={!!busy}>
                                    {busy === "generate" ? "쓰는 중… (1분 정도)" : day.diary ? "다시 만들기" : "지금 만들기"}
                                </button>
                            )}
                        </div>
                        {!day.diary && (
                            <p className="diary-muted">
                                매일 새벽 1시에 운동 시트를 가져오고, 1시 10분에 전날 메모·운동·식단·업무 일지로 초안을 만듭니다(메모가 있는 날만). 바로 보려면 [기록 불러오기]로 메모를 쓰고 [지금 만들기].
                            </p>
                        )}
                        {day.diary && <EntryCard entry={day.diary} subs={subs} defaultSub={diaryDefault} busy={!!busy} run={run} />}
                        {day.book && <EntryCard entry={day.book} subs={subs} busy={!!busy} run={run} />}

                        <div className="diary-entry-head lecture-head">
                            <h2>
                                강연 요약 <span className="diary-count">{day.lectures.length}</span>
                            </h2>
                            <button onClick={() => run("lectures", scanLectures)} disabled={!!busy || day.notes.length === 0}>
                                {busy === "lectures" ? "찾는 중…" : "🎤 강연 찾기"}
                            </button>
                        </div>
                        {lectureMsg && <div className="diary-drop-result">{lectureMsg}</div>}
                        {busy === "lecture" && <div className="diary-muted">강연 요약 쓰는 중… (1분 정도)</div>}
                        {day.lectures.length === 0 && (
                            <p className="diary-muted">
                                메모에 강연 필기가 있으면 일기와 따로 강연 요약을 만듭니다(한 메모에 강연이 여럿이면 연사별로 나눔). [지금 만들기]·[강연 찾기]가 확인하고, 못 찾으면 메모의 [🎤 강연으로 요약]을 누르세요.
                            </p>
                        )}
                        {day.lectures.map((l) => (
                            <LectureCard
                                key={l.id}
                                lecture={l}
                                subs={subs}
                                defaultSub={lectureDefault}
                                busy={!!busy}
                                run={(label, fn) =>
                                    run(label, async () => {
                                        await fn();
                                        if (label === "publish") loadSubs();
                                    })
                                }
                            />
                        ))}
                    </section>
                </div>
            )}
        </div>
    );
}

function Guide() {
    const [copied, setCopied] = useState(false);
    return (
        <div className="diary-guide">
            <ol>
                <li>
                    <b>Claude 앱</b>: '일기' 프로젝트를 만들고 아래 지침을 넣어 두세요. 대화 끝에 "메모 정리해줘" → 받은 .md 파일을 [📎 .md 파일 올리기]로 올리거나(끌어다 놓아도 됨) 내용을 붙여넣습니다. 올린 파일 원본은 NAS 일기 폴더에도 보관됩니다.
                </li>
                <li>
                    <b>Claude Code (이 서버)</b>: "일기 메모 저장해줘" → <code>/mnt/200gb/NAS/persona/diary/inbox/날짜/</code>에 저장되고, 이 화면을 열면 자동으로 들어옵니다.
                </li>
                <li>
                    <b>Claude Code (맥)</b>: 맥 폴더에 저장된 .md 파일을 여기서 올리거나 scp로 위 폴더에 보냅니다.
                </li>
                <li>
                    <b>ChatGPT · Gemini · 기타 AI</b>: 아래 지침을 프로젝트(Gem·GPTs·사용자 지침)에 넣되 파일 이름 접두어만 <code>gpt-</code> / <code>gemini-</code> / <code>ai-</code>로 바꾸세요. 받은 .md 를 올리면 이름으로 출처가 잡히고, 붙여넣을 때는 아래 칸에서 출처를 고르면 됩니다.
                </li>
                <li>
                    <b>[기록 불러오기]</b>: 운동 시트(PT·유산소)를 바로 가져온 뒤 그날 운동·식단·걸음 수·업무 일지를 메모 칸에 틀로 채웁니다. 느낌을 덧붙여 [메모 추가] → [지금 만들기].
                </li>
                <li>
                    <b>강연</b>: 강연 필기 .md 를 올리세요. 한 파일에 여러 연사의 필기가 있어도(카톡 '나에게 보내기' 등) 연사별로 나눕니다. 초안을 만들 때 강연 필기를 찾아 일기와 따로 <b>강연 요약</b>(제목·연사·핵심 주장·구조·인상 깊은 문장·내 생각·태그)을 만들고, 일기에는 한두 줄만 씁니다. 게시하면 휴먼 '강연' 소메뉴로 갑니다. 모아 보기는 [🎤 강연 목록].
                </li>
                <li>
                    <b>새벽 1시</b>: 운동 시트 자동 동기화 → <b>1시 10분</b>: 전날 메모 + 운동·식단·걸음 수 기록 + 업무 일지(금일 실적·이슈)로 전날 일기 초안이 만들어집니다. 아침에 확인·수정하고 [게시]하세요. 게시 전에는 블로그에 나가지 않습니다.
                </li>
            </ol>
            <div className="diary-guide-box">
                <pre>{APP_PROJECT_GUIDE}</pre>
                <button
                    onClick={() =>
                        navigator.clipboard.writeText(APP_PROJECT_GUIDE).then(() => {
                            setCopied(true);
                            setTimeout(() => setCopied(false), 1500);
                        })
                    }
                >
                    {copied ? "복사함" : "앱 프로젝트 지침 복사"}
                </button>
            </div>
        </div>
    );
}

function NoteCard({
    note,
    lectureCount,
    busy,
    onDelete,
    onLecture,
}: {
    note: DiaryDay["notes"][number];
    lectureCount: number;
    busy: boolean;
    onDelete: () => void;
    onLecture: () => void;
}) {
    const [open, setOpen] = useState(note.content.length < 400);
    return (
        <div className="diary-note">
            <div className="diary-note-head">
                <span className={`src src-${note.source}`}>{SOURCE_LABEL[note.source]}</span>
                {lectureCount > 0 && <span className="src lecture-badge">🎤 강연 {lectureCount}</span>}
                {note.fileName && <span className="fname">{note.fileName}</span>}
                <span className="time">{note.createdAt.slice(11, 16)}</span>
                <button
                    className="diary-link"
                    disabled={busy}
                    title="이 메모를 강연 필기로 보고 연사별로 나눠 강연 요약을 만듭니다. 고쳤거나 게시한 요약은 그대로 둡니다."
                    onClick={() =>
                        window.confirm(
                            lectureCount > 0
                                ? "이 메모의 강연을 다시 나눠 요약할까요? (고친 요약·게시한 요약은 그대로, 나머지는 새로 씁니다)"
                                : "이 메모로 강연 요약을 만들까요? (강연이 여럿이면 연사별로 나눕니다)",
                        ) && onLecture()
                    }
                >
                    {lectureCount > 0 ? "🎤 강연 다시 찾기" : "🎤 강연으로 요약"}
                </button>
                <button className="diary-link" onClick={() => setOpen((v) => !v)}>
                    {open ? "접기" : "펼치기"}
                </button>
                <button className="diary-link danger" onClick={() => window.confirm("이 메모를 지울까요?") && onDelete()}>
                    삭제
                </button>
            </div>
            <div className={`diary-note-body ${open ? "" : "clamped"}`}>{note.content}</div>
        </div>
    );
}

function NoteForm({ date, busy, onAdd }: { date: string; busy: boolean; onAdd: (fn: () => Promise<unknown>) => void }) {
    const [text, setText] = useState("");
    const [source, setSource] = useState<NoteSource>("manual");
    const [loadMsg, setLoadMsg] = useState<string | null>(null);

    /** 운동 시트를 바로 동기화한 뒤 그날 기록으로 메모 틀을 만들어 입력칸에 채운다(시트 실패해도 DB 기록으로 계속). */
    const loadRecords = () => {
        setLoadMsg("운동 시트 가져오는 중…");
        onAdd(async () => {
            let syncNote: string;
            try {
                const r = await syncPtSheet();
                const added = r.sessionsImported + r.cardioNew + r.cardioUpdated;
                syncNote = added > 0 ? `시트에서 PT ${r.sessionsImported}회·유산소 ${r.cardioNew + r.cardioUpdated}건 반영` : "시트에 새 기록 없음";
                if (r.warnings.length) syncNote += ` (${r.warnings.join(" / ")})`;
            } catch (e) {
                syncNote = `시트 동기화 실패 — 이미 들어온 기록만 불러옴: ${errorMessage(e)}`;
            }
            const day = await fetchDiaryDay(date);
            const tpl = recordTemplate(day.records);
            if (tpl) {
                setText((prev) => (prev.trim() ? `${prev.trimEnd()}\n\n${tpl}` : tpl));
                setSource("manual");
            }
            setLoadMsg(`${syncNote} · ${tpl ? "아래 틀의 '느낌:' 칸을 채운 뒤 [메모 추가]" : "이 날짜의 기록이 없습니다"}`);
        });
    };

    const submit = () => {
        if (!text.trim()) return;
        onAdd(async () => {
            await addDiaryNote(date, source, text);
            setText("");
        });
    };

    return (
        <div className="diary-form">
            <textarea
                value={text}
                onChange={(e) => setText(e.target.value)}
                placeholder="오늘 있었던 일, AI(Claude·ChatGPT·Gemini 등) 대화 정리를 붙여넣기…"
                rows={5}
            />
            <div className="diary-form-row">
                <select value={source} onChange={(e) => setSource(e.target.value as NoteSource)}>
                    <option value="manual">직접 쓴 메모</option>
                    <option value="app">Claude 앱 정리</option>
                    <option value="cli">Claude Code 정리</option>
                    <option value="gpt">ChatGPT 정리</option>
                    <option value="gemini">Gemini 정리</option>
                    <option value="ai">기타 AI 정리</option>
                </select>
                <button onClick={loadRecords} disabled={busy} title="운동 시트를 바로 가져와 그날 운동·식단·걸음 수·업무 일지로 메모 틀을 채웁니다">
                    🏋️ 기록 불러오기
                </button>
                <button className="primary" onClick={submit} disabled={busy || !text.trim()}>
                    {busy ? "처리 중…" : "메모 추가"}
                </button>
            </div>
            {loadMsg && <div className="diary-drop-result">{loadMsg}</div>}
        </div>
    );
}

type Rec = Record<string, unknown>;

/** 시트 마커([sheet#12], [cardio#…])는 메모에서 뺀다. */
const stripMarker = (s: unknown) =>
    typeof s === "string" ? s.replace(/\[(sheet|cardio)#[^\]]*\]\s*/g, "").trim() : "";

/** 그날 기록 → 사람이 느낌을 덧붙일 메모 틀. 기록이 하나도 없으면 빈 문자열. */
function recordTemplate(records?: Rec): string {
    if (!records) return "";
    const arr = (k: string) => (Array.isArray(records[k]) ? (records[k] as Rec[]) : []);
    const lines: string[] = [];

    for (const s of arr("fitness")) {
        lines.push(`## 헬스${s.isPT ? " (PT)" : ""}`);
        for (const ex of (Array.isArray(s.exercises) ? s.exercises : []) as Rec[]) {
            const sets = Array.isArray(ex.sets) ? (ex.sets as string[]) : [];
            const cardio = ex.durationMin != null || ex.distanceKm != null;
            const detail = cardio
                ? [ex.durationMin != null && `${ex.durationMin}분`, ex.distanceKm != null && `${ex.distanceKm}km`, ex.kcal != null && `${ex.kcal}kcal`]
                      .filter(Boolean)
                      .join(" ")
                : sets.join(", ");
            const memo = stripMarker(ex.memo);
            lines.push(`- ${ex.name ?? "?"}${detail ? `: ${detail}` : ""}${memo ? ` (${memo})` : ""}`);
        }
        lines.push("느낌: ");
    }
    for (const r of arr("rides")) {
        const km = ((Number(r.distanceM) || 0) / 1000).toFixed(1);
        const min = Math.round((Number(r.movingTimeSec) || 0) / 60);
        lines.push(`## 라이딩`, `- ${r.name ?? "라이딩"}: ${km}km, ${min}분${r.ascentM ? `, 상승 ${Math.round(Number(r.ascentM))}m` : ""}`, "느낌: ");
    }
    const phone = arr("phoneExercises");
    if (phone.length) {
        lines.push("## 폰 운동 기록");
        for (const p of phone) {
            const km = p.distanceM ? `, ${((Number(p.distanceM) || 0) / 1000).toFixed(1)}km` : "";
            lines.push(`- ${p.title || p.type}: ${p.durationMin}분${km}`);
        }
        lines.push("느낌: ");
    }
    const steps = arr("dailyActivity").reduce((s, a) => s + (Number(a.steps) || 0), 0);
    if (steps > 0) lines.push(`걸음 수: ${steps.toLocaleString()}보`);
    const meals = arr("meals");
    if (meals.length) {
        const names = meals.map((m) => m.name).filter(Boolean).slice(0, 8).join(", ");
        lines.push(`## 식단`, `- ${names}`, "한 줄 (외식·과식 등 있으면): ");
    }
    const work = records.workLog as Rec | undefined;
    if (work) {
        lines.push("## 회사 (업무 일지)");
        if (work.today_done) lines.push(`금일 실적:\n${work.today_done}`);
        if (work.issues) lines.push(`이슈:\n${work.issues}`);
        lines.push("느낌: ");
        if (work.tomorrow_plan) lines.push(`내일: ${String(work.tomorrow_plan).split("\n")[0]}`);
    }
    if (!lines.length) return "";
    lines.push("", "## 오늘의 생각", "");
    return lines.join("\n");
}

/**
 * 파일 이름으로 출처를 정한다(서버 폴더 규칙과 같음: gpt*·chatgpt* / gemini* / ai-* / cli* / manual*).
 * 접두어가 없으면 Claude 앱 정리로 본다 — 앱에서 받은 .md 를 올리는 게 주 용도.
 */
function fileSource(name: string): NoteSource {
    const n = name.toLowerCase();
    if (n.startsWith("cli")) return "cli";
    if (n.startsWith("gpt") || n.startsWith("chatgpt")) return "gpt";
    if (n.startsWith("gemini")) return "gemini";
    if (n.startsWith("ai-")) return "ai";
    if (n.startsWith("manual")) return "manual";
    return "app";
}

/** .md/.txt 업로드 — 버튼 또는 끌어다 놓기. 여러 개를 한 번에 올리고, 실패한 파일은 이름과 이유를 모아 보여준다. */
function UploadZone({ date, busy, onAdd }: { date: string; busy: boolean; onAdd: (fn: () => Promise<unknown>) => void }) {
    const [over, setOver] = useState(false);
    const [result, setResult] = useState<string | null>(null);

    const upload = (list: FileList | null) => {
        const files = Array.from(list ?? []).filter((f) => /\.(md|txt|markdown)$/i.test(f.name));
        if (!files.length) {
            setResult(".md 또는 .txt 파일만 올릴 수 있어요.");
            return;
        }
        setResult(null);
        onAdd(async () => {
            const failed: string[] = [];
            let ok = 0;
            for (const f of files) {
                try {
                    await addDiaryNote(date, fileSource(f.name), await f.text(), f.name.normalize("NFC"));
                    ok++;
                } catch (e) {
                    failed.push(`${f.name}: ${errorMessage(e)}`);
                }
            }
            setResult(failed.length ? `${ok}개 올림, ${failed.length}개 실패 — ${failed.join(" / ")}` : `${ok}개 올림`);
        });
    };

    const onPick = (e: ChangeEvent<HTMLInputElement>) => {
        const files = e.target.files;
        upload(files);
        e.target.value = "";
    };

    return (
        <div
            className={`diary-drop ${over ? "over" : ""}`}
            onDragOver={(e) => {
                e.preventDefault();
                setOver(true);
            }}
            onDragLeave={() => setOver(false)}
            onDrop={(e) => {
                e.preventDefault();
                setOver(false);
                upload(e.dataTransfer.files);
            }}
        >
            <label className={`diary-drop-btn ${busy ? "disabled" : ""}`}>
                {busy ? "올리는 중…" : "📎 .md 파일 올리기"}
                <input type="file" accept=".md,.txt,.markdown,text/markdown,text/plain" multiple onChange={onPick} disabled={busy} hidden />
            </label>
            <span className="diary-drop-hint">
                AI 대화 정리 파일을 여기로 끌어다 놓아도 됩니다 · {date} 메모로 저장, 원본은 NAS 에도 보관
            </span>
            {result && <div className="diary-drop-result">{result}</div>}
        </div>
    );
}

function EntryCard({
    entry,
    subs,
    defaultSub,
    busy,
    run,
}: {
    entry: DiaryEntry;
    subs: DiarySubMenu[];
    defaultSub?: number;
    busy: boolean;
    run: (label: string, fn: () => Promise<unknown>) => void;
}) {
    const [editing, setEditing] = useState(false);
    const [title, setTitle] = useState(entry.title);
    const [content, setContent] = useState(entry.content);
    const [visibility, setVisibility] = useState<"public" | "private">("public");
    // 일기는 휴먼 소메뉴 전체에서(기본: 서버가 정한 일기 소메뉴), 독서 글은 독서 소메뉴에서 고른다.
    const choices = entry.kind === "book" ? subs.filter((s) => s.category === "독서") : subs;
    const [picked, setPicked] = useState<number | undefined>(undefined);
    const subId = picked ?? (entry.kind === "diary" ? defaultSub : undefined);
    const published = entry.status === "published";

    useEffect(() => {
        setTitle(entry.title);
        setContent(entry.content);
        setEditing(false);
    }, [entry]);

    const publish = () => {
        if (!subId) return;
        const s = subs.find((x) => x.id === subId);
        const where = s ? `${s.category} > ${s.name}` : "블로그";
        if (!window.confirm(`'${entry.title}'을(를) ${where}에 ${visibility === "public" ? "공개" : "비공개"}로 게시할까요?`)) return;
        run("publish", () => publishDiaryEntry(entry.id, visibility, subId));
    };

    return (
        <article className={`diary-entry ${published ? "published" : ""}`}>
            <div className="diary-entry-meta">
                <span className="kind">{entry.kind === "diary" ? "일기" : "독서"}</span>
                {published ? (
                    <span className="status ok">게시함 {entry.publishedAt?.slice(5, 16).replace("T", " ")}</span>
                ) : (
                    <span className="status">{entry.edited ? "고친 초안" : "초안"} · {entry.generatedAt.slice(5, 16).replace("T", " ")}</span>
                )}
                {published && entry.postId && (
                    <Link className="diary-link" to={`/human/post/${entry.postId}`}>
                        블로그에서 보기
                    </Link>
                )}
            </div>

            {!published && entry.warnings.length > 0 && (
                <div className="diary-warn">
                    <b>게시 전 확인</b>
                    <ul>
                        {entry.warnings.map((w, i) => (
                            <li key={i}>{w}</li>
                        ))}
                    </ul>
                </div>
            )}

            {editing ? (
                <div className="diary-edit">
                    <input value={title} onChange={(e) => setTitle(e.target.value)} />
                    <textarea value={content} onChange={(e) => setContent(e.target.value)} rows={18} />
                    <div className="diary-form-row">
                        <button onClick={() => setEditing(false)}>취소</button>
                        <button
                            className="primary"
                            disabled={busy}
                            onClick={() => run("save", () => updateDiaryEntry(entry.id, title, content))}
                        >
                            저장
                        </button>
                    </div>
                </div>
            ) : (
                <>
                    <h3 className="diary-title">{entry.title}</h3>
                    <div className="md-body diary-body">
                        <ReactMarkdown remarkPlugins={[remarkGfm]}>{entry.content}</ReactMarkdown>
                    </div>
                </>
            )}

            {!published && !editing && (
                <div className="diary-actions">
                    <button onClick={() => setEditing(true)} disabled={busy}>
                        수정
                    </button>
                    <button
                        className="danger"
                        disabled={busy}
                        onClick={() => window.confirm("이 초안을 버릴까요?") && run("discard", () => discardDiaryEntry(entry.id))}
                    >
                        버리기
                    </button>
                    <span className="spacer" />
                    <select value={subId ?? ""} onChange={(e) => setPicked(e.target.value ? Number(e.target.value) : undefined)}>
                        <option value="">{entry.kind === "book" ? "독서 소메뉴 선택" : "소메뉴 선택"}</option>
                        {choices.map((s) => (
                            <option key={s.id} value={s.id}>
                                {s.category} &gt; {s.name}
                            </option>
                        ))}
                    </select>
                    <select value={visibility} onChange={(e) => setVisibility(e.target.value as "public" | "private")}>
                        <option value="public">공개</option>
                        <option value="private">비공개</option>
                    </select>
                    <button className="primary" onClick={publish} disabled={busy || !subId}>
                        게시
                    </button>
                </div>
            )}
        </article>
    );
}

/** 그날 기록을 한 줄로: "웨이트 1회 · 라이딩 32km · 체성분 측정" */
function summarizeRecords(records?: Record<string, unknown>) {
    if (!records) return null;
    const parts: string[] = [];
    const arr = (k: string) => (Array.isArray(records[k]) ? (records[k] as Record<string, unknown>[]) : []);
    const fitness = arr("fitness");
    if (fitness.length) parts.push(`헬스 ${fitness.length}회`);
    const rides = arr("rides");
    if (rides.length) {
        const km = rides.reduce((s, r) => s + (Number(r.distanceM) || 0), 0) / 1000;
        parts.push(`라이딩 ${rides.length}회 ${km.toFixed(1)}km`);
    }
    if (arr("bodyRecords").length) parts.push("체성분 측정");
    if (arr("phoneExercises").length) parts.push(`폰 운동 ${arr("phoneExercises").length}건`);
    const steps = arr("dailyActivity").reduce((s, a) => s + (Number(a.steps) || 0), 0);
    if (steps > 0) parts.push(`걸음 ${steps.toLocaleString()}보`);
    if (arr("meals").length) parts.push(`식단 ${arr("meals").length}건`);
    if (records.workLog) parts.push("업무 일지");
    return parts.length ? parts.join(" · ") : null;
}
