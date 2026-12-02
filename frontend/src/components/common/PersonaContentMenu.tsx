import { useState } from "react";
import { NavLink, useLocation } from "react-router-dom";
import MenuGroup from "@/components/common/MenuGroup";
import type { Persona } from "@/types/content";
import { categoriesOf, subMenusOf, useContent } from "@/lib/contentStore";
import { useAdmin } from "@/lib/admin";

// 관리자 전용 작성 도구. 같은 이름의 카테고리 맨 위에 붙이고,
// 그 카테고리가 없으면 아래 "작성 도구" 묶음으로 보여 준다(메뉴가 사라지지 않게).
interface ToolLink {
    to: string;
    label: string;
}

const HUMAN_TOOLS: Record<string, ToolLink> = {
    일기: { to: "/human/diary", label: "✍️ 일기 쓰기" },
    독서: { to: "/human/reading-notes", label: "📤 독서 노트 올리기" },
    강연: { to: "/human/lectures", label: "🎤 강연 목록" },
};

const linkStyle = (accent: string) => ({ isActive }: { isActive: boolean }) => ({
    padding: "8px 14px 8px 28px",
    textDecoration: "none",
    color: isActive ? accent : "#555",
    fontWeight: isActive ? 700 : 400,
    fontSize: 14,
    display: "block",
});

export default function PersonaContentMenu({
    persona,
    accent,
}: {
    persona: Persona;
    accent: string;
}) {
    const data = useContent();
    const { isAdmin } = useAdmin();
    const { pathname } = useLocation();
    const categories = categoriesOf(data, persona);
    const base = `/${persona}`;
    const tools: Record<string, ToolLink> = persona === "human" && isAdmin ? HUMAN_TOOLS : {};
    const catNames = new Set(categories.map((c) => c.name));
    const orphanTools = Object.entries(tools)
        .filter(([cat]) => !catNames.has(cat))
        .map(([, t]) => t);

    const col = { display: "flex", flexDirection: "column" as const, gap: 2 };

    // 대메뉴: 소개·업무(개발자) / 복권(복권) / 콘텐츠·관리(그 외). 지금 페이지가 들어 있는 묶음은 자동으로 펼친다.
    return (
        <>
            <nav style={{ ...col, marginBottom: 10 }}>
                <NavLink to={base} end style={linkRoot(accent)}>
                    🏠 홈
                </NavLink>
            </nav>

            {persona === "developer" ? (
                <>
                    <MenuGroup id="developer.intro" label="🙋 소개" first
                               active={pathname.startsWith("/persona/developer/") && !pathname.startsWith("/persona/developer/worklog")}>
                        <nav style={col}>
                            <NavLink to="/persona/developer/overview" style={linkRoot(accent)}>🙋 자기소개</NavLink>
                            <NavLink to="/persona/developer/career" style={linkRoot(accent)}>💼 경력</NavLink>
                            <NavLink to="/persona/developer/education" style={linkRoot(accent)}>🎓 학력</NavLink>
                            <NavLink to="/persona/developer/career-detail" style={linkRoot(accent)}>📄 경력기술서</NavLink>
                            <NavLink to="/persona/developer/projects" style={linkRoot(accent)}>🚀 프로젝트</NavLink>
                            <NavLink to="/persona/developer/contact" style={linkRoot(accent)}>✉️ 연락처</NavLink>
                        </nav>
                    </MenuGroup>
                    {/* 본인 전용 — 지금 하는 일의 일일·주간보고 (포트폴리오 방문자에게는 안 보임) */}
                    {isAdmin && (
                        <MenuGroup id="developer.work" label="🗂 업무" active={pathname.startsWith("/persona/developer/worklog")}>
                            <nav style={col}>
                                <NavLink to="/persona/developer/worklog" end style={linkRoot(accent)}>🗂 업무 일지</NavLink>
                                <NavLink to="/persona/developer/worklog/upload" style={linkRoot(accent)}>📤 보고 JSON 업로드</NavLink>
                            </nav>
                        </MenuGroup>
                    )}
                </>
            ) : persona === "lottery" ? (
                <MenuGroup id="lottery.games" label="🎰 복권" first active={pathname.startsWith("/lottery/")}>
                    <LotteryCategory accent={accent} />
                    <PensionCategory accent={accent} />
                </MenuGroup>
            ) : (
                <>
                    <MenuGroup id={`${persona}.content`} label="📚 콘텐츠" first active={pathname.startsWith(`${base}/sub/`)}>
                        {categories.length === 0 ? (
                            <div style={{ fontSize: 13, color: "#9aa0b2", padding: "8px 14px", lineHeight: 1.7 }}>
                                아직 메뉴가 없어요.
                                <br />
                                <NavLink to={`${base}/manage`} style={{ color: accent }}>
                                    메뉴 만들기 →
                                </NavLink>
                            </div>
                        ) : (
                            categories.map((cat) => (
                                <CategoryBlock
                                    key={cat.id}
                                    categoryId={cat.id}
                                    name={cat.name}
                                    accent={accent}
                                    base={base}
                                    data={data}
                                    tool={tools[cat.name]}
                                />
                            ))
                        )}
                    </MenuGroup>
                    <MenuGroup id={`${persona}.manage`} label="🛠 관리"
                               active={pathname.startsWith(`${base}/manage`) || pathname.startsWith("/stock/toss")
                                   || orphanTools.some((t) => pathname.startsWith(t.to))}>
                        <nav style={col}>
                            {/* 본인 전용 — 토스증권 계좌·거래내역 */}
                            {persona === "stock" && isAdmin && (
                                <NavLink to="/stock/toss" style={linkRoot(accent)}>💹 토스증권 계좌</NavLink>
                            )}
                            <NavLink to={`${base}/manage`} style={linkRoot(accent)}>✏️ 메뉴·글 관리</NavLink>
                        </nav>
                        {orphanTools.length > 0 && <ToolsBlock tools={orphanTools} accent={accent} />}
                    </MenuGroup>
                </>
            )}
        </>
    );
}

/** 카테고리에 붙지 못한 관리자 작성 도구 묶음 — 제목을 누르면 접고 편다. */
function ToolsBlock({ tools, accent }: { tools: ToolLink[]; accent: string }) {
    const [open, setOpen] = useState(true);
    return (
        <div style={{ marginBottom: 10 }}>
            <button
                type="button"
                onClick={() => setOpen((v) => !v)}
                aria-expanded={open}
                style={{
                    display: "flex",
                    alignItems: "center",
                    gap: 6,
                    width: "100%",
                    background: "none",
                    border: "none",
                    cursor: "pointer",
                    padding: "8px 6px",
                    font: "inherit",
                    fontWeight: 700,
                    color: "#1b2236",
                    textAlign: "left",
                }}
            >
                <span style={{ fontSize: 11, color: "#9aa0b2" }}>{open ? "▾" : "▸"}</span>
                <span>🛠 작성 도구</span>
            </button>
            {open && (
                <nav style={{ display: "flex", flexDirection: "column", gap: 2 }}>
                    {tools.map((t) => (
                        <NavLink key={t.to} to={t.to} style={linkStyle(accent)}>
                            {t.label}
                        </NavLink>
                    ))}
                </nav>
            )}
        </div>
    );
}

function LotteryCategory({ accent }: { accent: string }) {
    const [open, setOpen] = useState(true);

    return (
        <div style={{ marginBottom: 10 }}>
            <button
                type="button"
                onClick={() => setOpen((v) => !v)}
                style={{
                    display: "flex",
                    alignItems: "center",
                    gap: 6,
                    width: "100%",
                    background: "none",
                    border: "none",
                    cursor: "pointer",
                    padding: "8px 6px",
                    font: "inherit",
                    fontWeight: 700,
                    color: "#1b2236",
                    textAlign: "left",
                }}
            >
                <span style={{ fontSize: 11, color: "#9aa0b2" }}>{open ? "▾" : "▸"}</span>
                <span>🎱 로또</span>
            </button>
            {open && (
                <nav style={{ display: "flex", flexDirection: "column", gap: 2 }}>
                    <NavLink to="/lottery/lotto/stats" style={linkStyle(accent)}>
                        통계
                    </NavLink>
                    <NavLink to="/lottery/lotto/records" style={linkStyle(accent)}>
                        기록
                    </NavLink>
                    <NavLink to="/lottery/lotto/create" style={linkStyle(accent)}>
                        생성
                    </NavLink>
                </nav>
            )}
        </div>
    );
}

function PensionCategory({ accent }: { accent: string }) {
    const [open, setOpen] = useState(true);

    return (
        <div style={{ marginBottom: 10 }}>
            <button
                type="button"
                onClick={() => setOpen((v) => !v)}
                style={{
                    display: "flex",
                    alignItems: "center",
                    gap: 6,
                    width: "100%",
                    background: "none",
                    border: "none",
                    cursor: "pointer",
                    padding: "8px 6px",
                    font: "inherit",
                    fontWeight: 700,
                    color: "#1b2236",
                    textAlign: "left",
                }}
            >
                <span style={{ fontSize: 11, color: "#9aa0b2" }}>{open ? "▾" : "▸"}</span>
                <span>🎫 연금복권</span>
            </button>
            {open && (
                <nav style={{ display: "flex", flexDirection: "column", gap: 2 }}>
                    <NavLink to="/lottery/pension/stats" style={linkStyle(accent)}>
                        통계
                    </NavLink>
                    <NavLink to="/lottery/pension/records" style={linkStyle(accent)}>
                        기록
                    </NavLink>
                    <NavLink to="/lottery/pension/create" style={linkStyle(accent)}>
                        생성
                    </NavLink>
                </nav>
            )}
        </div>
    );
}

function CategoryBlock({
    categoryId,
    name,
    accent,
    base,
    data,
    tool,
}: {
    categoryId: string;
    name: string;
    accent: string;
    base: string;
    data: ReturnType<typeof useContent>;
    tool?: ToolLink;
}) {
    const [open, setOpen] = useState(true);
    const subs = subMenusOf(data, categoryId);

    return (
        <div style={{ marginBottom: 10 }}>
            <button
                type="button"
                onClick={() => setOpen((v) => !v)}
                style={{
                    display: "flex",
                    alignItems: "center",
                    gap: 6,
                    width: "100%",
                    background: "none",
                    border: "none",
                    cursor: "pointer",
                    padding: "8px 6px",
                    font: "inherit",
                    fontWeight: 700,
                    color: "#1b2236",
                    textAlign: "left",
                }}
            >
                <span style={{ fontSize: 11, color: "#9aa0b2" }}>{open ? "▾" : "▸"}</span>
                <span>📂 {name}</span>
            </button>
            {open && (
                <nav style={{ display: "flex", flexDirection: "column", gap: 2 }}>
                    {tool && (
                        <NavLink to={tool.to} style={linkStyle(accent)}>
                            {tool.label}
                        </NavLink>
                    )}
                    {subs.length === 0 && !tool ? (
                        <span style={{ padding: "4px 14px 4px 28px", fontSize: 13, color: "#bcc1cf" }}>
                            (소메뉴 없음)
                        </span>
                    ) : (
                        subs.map((s) => (
                            <NavLink key={s.id} to={`${base}/sub/${s.id}`} style={linkStyle(accent)}>
                                {s.name}
                            </NavLink>
                        ))
                    )}
                </nav>
            )}
        </div>
    );
}

const linkRoot = (accent: string) => ({ isActive }: { isActive: boolean }) => ({
    padding: "8px 14px",
    textDecoration: "none",
    color: isActive ? accent : "#111",
    fontWeight: isActive ? 700 : 500,
    fontSize: 14,
});
