import { useEffect, useMemo, useState } from "react";
import { Link } from "react-router-dom";
import GlossaryText from "@/components/glossary/GlossaryText";
import { CYCLING_GLOSSARY, glossaryAnchor, type GlossaryEntry } from "@/data/cyclingGlossary";
import { fetchQuizHistory, gradeQuiz, type QuizAttempt } from "@/api/glossaryQuiz";
import "@/styles/glossary.css";

// ── 오늘의 용어 퀴즈 ─────────────────────────────────────────────
// 하루 한 용어. 뜻을 내 말로 적으면 AI 가 용어 사전 풀이와 비교해 채점한다.
// 오늘의 용어: 오늘 이미 푼 게 있으면 그 용어, 아니면 아직 "맞음"을 받지 못한 용어 중 날짜로 하나를 고른다.

const VERDICT_LABEL: Record<string, string> = { correct: "⭕ 맞음", partial: "🔺 반쯤 맞음", wrong: "❌ 틀림" };

function todayKst(): string {
    return new Date(Date.now() + 9 * 3600 * 1000).toISOString().slice(0, 10);
}

/** 날짜(+보너스 순번) → 후보 중 하나. 같은 날엔 항상 같은 용어, 사전 순서대로 나오지 않게 섞는다 */
function pickTerm(date: string, salt: number, candidates: GlossaryEntry[]): GlossaryEntry {
    const day = Math.floor(Date.parse(date) / 86400000) + salt * 7919;
    const idx = ((day * 2654435761) % 4294967296 + 4294967296) % 4294967296 % candidates.length;
    return candidates[idx];
}

/** 오늘(아직이면 어제)부터 거꾸로 하루도 안 빠지고 푼 날 수 */
function streak(history: QuizAttempt[], today: string): number {
    const days = new Set(history.map((h) => h.quizDate));
    let n = 0;
    const d = new Date(today);
    if (!days.has(today)) d.setDate(d.getDate() - 1);
    while (days.has(d.toISOString().slice(0, 10))) {
        n++;
        d.setDate(d.getDate() - 1);
    }
    return n;
}

export default function GlossaryQuizPage() {
    const today = todayKst();
    const [history, setHistory] = useState<QuizAttempt[] | null>(null);
    const [error, setError] = useState<string | null>(null);
    const [answer, setAnswer] = useState("");
    const [hint, setHint] = useState(false);
    const [grading, setGrading] = useState(false);
    const [result, setResult] = useState<QuizAttempt | null>(null);
    const [retrying, setRetrying] = useState(false);
    /** "한 문제 더" 로 고른 용어 (고른 순간 고정 — 풀고 나서 바뀌지 않게) */
    const [bonus, setBonus] = useState<{ entry: GlossaryEntry; n: number } | null>(null);

    useEffect(() => {
        fetchQuizHistory().then(setHistory).catch((e: Error) => setError(e.message));
    }, []);

    const solved = useMemo(() => new Set((history ?? []).filter((h) => h.verdict === "correct").map((h) => h.term)), [history]);
    const todays = useMemo(() => (history ?? []).filter((h) => h.quizDate === today), [history, today]);

    // 오늘의 용어: 오늘 처음 푼 용어(기록은 최신순이라 마지막), 없으면 아직 못 맞힌 용어 중 날짜로
    const mainEntry = useMemo(() => {
        if (!history) return null;
        const first = todays[todays.length - 1];
        const fromToday = first && CYCLING_GLOSSARY.find((g) => g.term === first.term);
        if (fromToday) return fromToday;
        const open = CYCLING_GLOSSARY.filter((g) => !solved.has(g.term));
        return pickTerm(today, 0, open.length ? open : CYCLING_GLOSSARY);
    }, [history, todays, solved, today]);

    const entry = bonus?.entry ?? mainEntry;

    useEffect(() => { setAnswer(""); setHint(false); setResult(null); setRetrying(false); }, [entry?.term]);

    // 오늘 이 용어로 이미 푼 기록이 있으면 그 결과를 보여준다 (새로고침해도 유지)
    const shown = useMemo(() => {
        if (!entry || retrying) return null;
        if (result && result.term === entry.term) return result;
        return todays.find((h) => h.term === entry.term) ?? null;
    }, [entry, retrying, result, todays]);

    const onGrade = async () => {
        if (!entry || !answer.trim()) return;
        setGrading(true);
        setError(null);
        try {
            const r = await gradeQuiz({ term: entry.term, full: entry.full, definition: entry.short, detail: entry.detail, answer });
            setResult(r);
            setRetrying(false);
            setHistory((h) => [r, ...(h ?? [])]);
        } catch (e) {
            setError((e as Error).message);
        } finally {
            setGrading(false);
        }
    };

    const onBonus = () => {
        const done = new Set(todays.map((h) => h.term));
        if (entry) done.add(entry.term);
        let pool = CYCLING_GLOSSARY.filter((g) => !solved.has(g.term) && !done.has(g.term));
        if (!pool.length) pool = CYCLING_GLOSSARY.filter((g) => !done.has(g.term));
        if (!pool.length) return;
        const n = (bonus?.n ?? 0) + 1;
        setBonus({ entry: pickTerm(today, n, pool), n });
    };

    const n = history ? streak(history, today) : 0;
    const recent = (history ?? []).slice(0, 30);

    return (
        <div className="glossary-page quiz-page">
            <h2>🧩 오늘의 용어 퀴즈</h2>
            <p className="glossary-desc">
                하루 한 용어. 뜻을 <b>내 말로</b> 적으면 AI 가 <Link to="/guide/glossary">용어 사전</Link> 풀이와 비교해 채점해요.
                {history && <> · 연속 <b>{n}일</b> · 맞힌 용어 <b>{solved.size}</b>/{CYCLING_GLOSSARY.length}</>}
            </p>

            {error && <div className="quiz-error">{error}</div>}
            {!history && !error && <div className="glossary-empty">불러오는 중…</div>}

            {entry && (
                <section className="quiz-card">
                    <div className="quiz-meta">
                        {bonus ? `보너스 문제 ${bonus.n}` : "오늘의 용어"} · {entry.category}
                        {bonus && <button className="quiz-link" onClick={() => setBonus(null)}>오늘의 용어로 돌아가기</button>}
                    </div>
                    {/* 정답이 툴팁으로 새지 않게 문제에는 GlossaryText 를 쓰지 않는다 */}
                    <div className="quiz-term">{entry.term}</div>
                    {entry.quizBasis && <div className="quiz-basis">📏 {entry.quizBasis}</div>}
                    {hint && (
                        <div className="quiz-hint">
                            {entry.full && <>영문: {entry.full}</>}
                            {entry.aliases?.length ? <>{entry.full ? " · " : ""}다른 이름: {entry.aliases.join(", ")}</> : null}
                            {!entry.full && !entry.aliases?.length && "힌트가 없는 용어예요."}
                        </div>
                    )}

                    {!shown ? (
                        <>
                            <textarea className="quiz-answer" rows={4} value={answer} disabled={grading} maxLength={1000}
                                      placeholder="이 용어가 무슨 뜻인지 내 말로 적어 보세요. 몰라도 아는 만큼 적으면 돼요."
                                      onChange={(e) => setAnswer(e.target.value)} />
                            <div className="quiz-actions">
                                <button className="quiz-btn" disabled={grading || !answer.trim()} onClick={onGrade}>
                                    {grading ? "채점 중… (10초 정도)" : "채점하기"}
                                </button>
                                {!hint && <button className="quiz-btn ghost" disabled={grading} onClick={() => setHint(true)}>힌트</button>}
                            </div>
                        </>
                    ) : (
                        <div className={`quiz-result ${shown.verdict}`}>
                            <div className="quiz-verdict">{VERDICT_LABEL[shown.verdict] ?? shown.verdict} <span>{shown.score}점</span></div>
                            <div className="quiz-mine"><b>내 답</b> {shown.answer}</div>
                            {shown.feedback && <p><GlossaryText>{shown.feedback}</GlossaryText></p>}
                            {shown.missing && <p className="quiz-missing"><b>놓친 점</b> <GlossaryText>{shown.missing}</GlossaryText></p>}
                            <div className="quiz-answer-key">
                                <b>사전 풀이</b>
                                <p><GlossaryText>{entry.short}</GlossaryText></p>
                                {entry.detail && <p className="glossary-card-detail"><GlossaryText>{entry.detail}</GlossaryText></p>}
                                <Link to={`/guide/glossary#${glossaryAnchor(entry.term)}`}>용어 사전에서 보기 →</Link>
                            </div>
                            <div className="quiz-actions">
                                {shown.verdict !== "correct" && (
                                    <button className="quiz-btn ghost" onClick={() => { setAnswer(""); setRetrying(true); }}>
                                        다시 적어 보기
                                    </button>
                                )}
                                <button className="quiz-btn ghost" onClick={onBonus}>한 문제 더</button>
                            </div>
                        </div>
                    )}
                </section>
            )}

            {recent.length > 0 && (
                <section className="glossary-section">
                    <h3 className="glossary-section-title">지난 퀴즈</h3>
                    <div className="quiz-history">
                        {recent.map((h) => (
                            <div key={h.id} className={`quiz-history-row ${h.verdict}`}>
                                <span className="quiz-history-date">{h.quizDate.slice(5)}</span>
                                <Link to={`/guide/glossary#${glossaryAnchor(h.term)}`}>{h.term}</Link>
                                <span className="quiz-history-verdict">{VERDICT_LABEL[h.verdict] ?? h.verdict} · {h.score}점</span>
                            </div>
                        ))}
                    </div>
                </section>
            )}
        </div>
    );
}
