// src/api/glossaryQuiz.ts
//
// 용어 퀴즈: 하루 한 용어의 뜻을 내 말로 적으면 AI 가 용어 사전 풀이와 비교해 채점한다.

export type QuizVerdict = "correct" | "partial" | "wrong";

export interface QuizAttempt {
    id: number;
    quizDate: string;
    term: string;
    answer: string;
    verdict: QuizVerdict;
    score: number;
    feedback: string | null;
    missing: string | null;
}

async function errorMessage(res: Response, fallback: string): Promise<string> {
    try {
        const body = await res.json();
        return body.message || fallback;
    } catch {
        return fallback;
    }
}

export async function fetchQuizHistory(userId = 1): Promise<QuizAttempt[]> {
    const res = await fetch(`/api/glossary/quiz/history?userId=${userId}`);
    if (res.status === 403) throw new Error("관리자 로그인이 필요합니다.");
    if (!res.ok) throw new Error("퀴즈 기록을 불러오지 못했습니다.");
    return res.json();
}

export async function gradeQuiz(
    req: { term: string; full?: string; definition: string; detail?: string; answer: string },
    userId = 1,
): Promise<QuizAttempt> {
    const res = await fetch(`/api/glossary/quiz/grade?userId=${userId}`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(req),
    });
    if (res.status === 403) throw new Error("관리자 로그인이 필요합니다.");
    if (!res.ok) throw new Error(await errorMessage(res, "채점하지 못했습니다."));
    return res.json();
}
