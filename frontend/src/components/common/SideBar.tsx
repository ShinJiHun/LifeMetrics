import { useEffect, useState } from "react";
import { NavLink, useLocation } from "react-router-dom";
import { PERSONA_META, resolvePersonaFromPath } from "@/lib/persona";
import PersonaContentMenu from "@/components/common/PersonaContentMenu";
import MenuGroup from "@/components/common/MenuGroup";
import { useAdmin } from "@/lib/admin";
import { useDevRequestsEnabled } from "@/api/devRequests";

const subLinkStyle = (accent: string) => ({ isActive }: { isActive: boolean }) => ({
    padding: "8px 14px 8px 28px",
    textDecoration: "none",
    color: isActive ? accent : "#555",
    fontWeight: isActive ? "bold" : "normal",
    fontSize: 14,
});

export default function SideBar({ open = false }: { open?: boolean }) {
    const { pathname } = useLocation();
    const persona = resolvePersonaFromPath(pathname);
    const meta = PERSONA_META[persona];
    const { isAdmin } = useAdmin();
    const devRequestsEnabled = useDevRequestsEnabled(isAdmin);

    return (
        <aside
            className={`sidebar${open ? " open" : ""}`}
            style={{
                width: 220,
                borderRight: "1px solid #e5e7eb",
                display: "flex",
                flexDirection: "column",
                height: "100%",
            }}
        >
            <div style={{ flex: 1, padding: 16, overflowY: "auto" }}>
                {/* 페르소나 선택으로 돌아가기 */}
                <NavLink
                    to="/"
                    style={{
                        display: "inline-block",
                        fontSize: 13,
                        color: "#8a90a3",
                        textDecoration: "none",
                        marginBottom: 8,
                    }}
                >
                    ← 페르소나 선택
                </NavLink>

                {/* 현재 페르소나 헤더 */}
                <div
                    style={{
                        display: "flex",
                        alignItems: "center",
                        gap: 8,
                        fontWeight: 700,
                        fontSize: 15,
                        color: meta.accent,
                        marginBottom: 16,
                    }}
                >
                    <span style={{ fontSize: 18 }}>{meta.emoji}</span>
                    <span>{meta.title}</span>
                </div>

                {persona === "athlete" ? (
                    <AthleteMenu accent={meta.accent} />
                ) : (
                    <PersonaContentMenu persona={persona} accent={meta.accent} />
                )}

                {persona === "human" && isAdmin && (
                    <MenuGroup id="human.life" label="💼 생활"
                               active={pathname.startsWith("/human/handler-") || pathname.startsWith("/lottery/lotto")}>
                        <HumanHandlerMenu accent={meta.accent} />
                        <HumanLottoMenu accent={meta.accent} />
                    </MenuGroup>
                )}

                {isAdmin && devRequestsEnabled && (
                    <div style={{ marginTop: 24, borderTop: "1px solid #f0f1f4", paddingTop: 12 }}>
                        <NavLink to="/dev-requests" style={subLinkStyle(meta.accent)}>
                            🛠 개발 요청
                        </NavLink>
                    </div>
                )}

                {isAdmin && (
                    <div style={{ marginTop: devRequestsEnabled ? 0 : 24, borderTop: devRequestsEnabled ? "none" : "1px solid #f0f1f4", paddingTop: devRequestsEnabled ? 0 : 12 }}>
                        <NavLink to="/docs" style={subLinkStyle(meta.accent)}>
                            📄 기획서·결과서
                        </NavLink>
                    </div>
                )}
            </div>

            {persona === "developer" && isAdmin && (
                <NavLink
                    to="/persona/developer/experiences"
                    style={({ isActive }) => ({
                        display: "flex",
                        alignItems: "center",
                        gap: 8,
                        padding: "14px 16px",
                        borderTop: "1px solid #e5e7eb",
                        textDecoration: "none",
                        color: isActive ? meta.accent : "#111",
                        fontWeight: isActive ? 700 : 600,
                        fontSize: 14,
                        flexShrink: 0,
                    })}
                >
                    🗂️ 경험 카드
                </NavLink>
            )}
            {persona === "developer" && (
                <NavLink
                    to="/persona/developer/chat"
                    style={({ isActive }) => ({
                        display: "flex",
                        alignItems: "center",
                        gap: 8,
                        padding: "14px 16px",
                        borderTop: "1px solid #e5e7eb",
                        textDecoration: "none",
                        color: isActive ? meta.accent : "#111",
                        fontWeight: isActive ? 700 : 600,
                        fontSize: 14,
                        flexShrink: 0,
                    })}
                >
                    💬 페르소나 챗
                </NavLink>
            )}
        </aside>
    );
}

/** 휴먼 사이드바의 관리자 묶음(핸들러·로또) 제목 — 누르면 하위 메뉴를 접고 편다. */
function ToggleTitle({ open, onToggle, label }: { open: boolean; onToggle: () => void; label: string }) {
    return (
        <button
            type="button"
            onClick={onToggle}
            aria-expanded={open}
            style={{
                display: "flex",
                alignItems: "center",
                gap: 6,
                width: "100%",
                background: "none",
                border: "none",
                cursor: "pointer",
                padding: "10px 14px",
                font: "inherit",
                fontWeight: "bold",
                color: "#111",
                textAlign: "left",
            }}
        >
            <span style={{ fontSize: 11, color: "#9aa0b2" }}>{open ? "▾" : "▸"}</span>
            <span>{label}</span>
        </button>
    );
}

function HumanHandlerMenu({ accent }: { accent: string }) {
    const [open, setOpen] = useState(true);
    return (
        <div>
            <ToggleTitle open={open} onToggle={() => setOpen((v) => !v)} label="💼 핸들러" />
            {open && (
            <nav style={{ display: "flex", flexDirection: "column", gap: 2 }}>
                <NavLink to="/human/handler-settlement" style={subLinkStyle(accent)}>
                    📄 월별 정산
                </NavLink>
                <NavLink to="/human/handler-trips" style={subLinkStyle(accent)}>
                    🚗 핸들 기록
                </NavLink>
            </nav>
            )}
        </div>
    );
}

function HumanLottoMenu({ accent }: { accent: string }) {
    const [open, setOpen] = useState(true);
    return (
        <div>
            <ToggleTitle open={open} onToggle={() => setOpen((v) => !v)} label="🎱 로또" />
            {open && (
            <nav style={{ display: "flex", flexDirection: "column", gap: 2 }}>
                <NavLink to="/lottery/lotto/stats" style={subLinkStyle(accent)} end>
                    📊 통계·기록
                </NavLink>
                <NavLink to="/lottery/lotto/create" style={subLinkStyle(accent)}>
                    ➕ 생성
                </NavLink>
            </nav>
            )}
        </div>
    );
}

// ── 애슬리트 메뉴: 기록(이미 한 것) / 계획(앞으로 할 것) ─────────────────
// 그룹 제목은 고정, 그 아래 섹션만 아코디언으로 하나씩 펼친다.
// 페이지 주소(/records, /plan)는 기존 그대로 두고 메뉴 배치만 정한다.

interface MenuLink {
    to: string;
    label: string;
    end?: boolean;
    adminOnly?: boolean;
}

interface MenuSection {
    key: string;
    label: string;
    adminOnly?: boolean;
    /** 하위 메뉴 없이 바로 이동하는 섹션 */
    to?: string;
    items?: MenuLink[];
}

const ATHLETE_MENU: { label: string; sections: MenuSection[] }[] = [
    {
        label: "📋 기록",
        sections: [
            {key: "athlete-chat", label: "🤖 애슐리트 페르소나", to: "/records/athlete-chat", adminOnly: true},
            {key: "daily-analysis", label: "📊 일일 분석", to: "/records/daily-analysis", adminOnly: true},
            {key: "checkup", label: "🩺 건강검진", to: "/records/body/health-checkup", adminOnly: true},
            {key: "treatment", label: "🩹 치료·부상", to: "/records/body/treatments", adminOnly: true},
            {
                key: "inbody", label: "⚖️ 인바디", items: [
                    {to: "/records/body", label: "인바디 기록", end: true},
                    {to: "/records/body/weight-loss", label: "감량 분석"},
                ],
            },
            {
                key: "fitness", label: "🏋️ 피트니스", items: [
                    {to: "/records/health/history", label: "운동 기록"},
                    {to: "/records/health/cardio", label: "유산소"},
                    {to: "/records/health/log", label: "운동 입력"},
                ],
            },
            {
                key: "riding", label: "🚴 라이딩", items: [
                    {to: "/records/riding", label: "라이딩 기록"},
                    {to: "/records/riding-map", label: "라이딩 지도"},
                    {to: "/records/randonneuring", label: "랜도너스 기록"},
                    {to: "/records/power-profile", label: "파워 프로필"},
                    {to: "/plan/ride-goal", label: "라이딩 목표"},
                ],
            },
            {
                key: "gear", label: "🔧 장비", items: [
                    {to: "/bikes", label: "내 자전거", end: true},
                    {to: "/bikes/devices", label: "센서·기기"},
                    {to: "/bikes/register", label: "자전거 등록", adminOnly: true},
                ],
            },
        ],
    },
    {
        label: "🎯 계획",
        sections: [
            {key: "body-goal", label: "⚖️ 체성분 목표", to: "/plan/body-goal"},
            {
                key: "ride-plan", label: "🚴 라이딩 계획", items: [
                    {to: "/plan/brevet", label: "브레베"},
                    {to: "/plan/permanent", label: "퍼머넌트"},
                    {to: "/plan/touring", label: "투어링"},
                ],
            },
            {
                key: "fit-gear", label: "🔧 피팅·장비", items: [
                    {to: "/plan/fitting", label: "피팅 데이터"},
                    {to: "/plan/gear", label: "장비 변경 계획"},
                ],
            },
        ],
    },
    {
        label: "📚 참고",
        sections: [
            {key: "glossary", label: "📖 용어 사전", to: "/guide/glossary"},
            {key: "glossary-quiz", label: "🧩 용어 퀴즈", to: "/guide/glossary-quiz", adminOnly: true},
        ],
    },
];

/** 현재 경로가 속한 섹션 (가장 길게 일치하는 메뉴 주소 기준) */
function sectionForPath(pathname: string): string | null {
    let best: { key: string; len: number } | null = null;
    for (const group of ATHLETE_MENU) {
        for (const sec of group.sections) {
            const paths = sec.to ? [sec.to] : (sec.items ?? []).map((i) => i.to);
            for (const p of paths) {
                if ((pathname === p || pathname.startsWith(p + "/")) && (!best || p.length > best.len)) {
                    best = {key: sec.key, len: p.length};
                }
            }
        }
    }
    return best?.key ?? null;
}

function sectionHeaderStyle(open: boolean) {
    return {
        display: "flex",
        alignItems: "center",
        gap: 6,
        width: "100%",
        background: "none",
        border: "none",
        cursor: "pointer",
        padding: "9px 14px",
        font: "inherit",
        fontWeight: 600,
        fontSize: 14,
        color: open ? "#111" : "#555",
        textAlign: "left" as const,
    };
}

function AthleteMenu({ accent }: { accent: string }) {
    const { isAdmin } = useAdmin();
    const { pathname } = useLocation();

    const [openSection, setOpenSection] = useState<string | null>(() => sectionForPath(pathname));

    // 다른 섹션의 페이지로 이동하면 그 섹션이 자동으로 펼쳐지도록 동기화
    useEffect(() => {
        const s = sectionForPath(pathname);
        if (s) setOpenSection(s);
    }, [pathname]);

    const toggle = (key: string) => setOpenSection((prev) => (prev === key ? null : key));

    const current = sectionForPath(pathname);

    return (
        <>
            {ATHLETE_MENU.map((group, gi) => (
                <MenuGroup key={group.label} id={`athlete.${gi}`} label={group.label} first={gi === 0}
                           active={group.sections.some((s) => s.key === current)}>
                    {group.sections
                        .filter((sec) => !sec.adminOnly || isAdmin)
                        .map((sec) =>
                            sec.to ? (
                                <NavLink key={sec.key} to={sec.to} style={({ isActive }) => ({
                                    ...sectionHeaderStyle(isActive),
                                    display: "block",
                                    textDecoration: "none",
                                    paddingLeft: 31,
                                    color: isActive ? accent : "#555",
                                })}>
                                    {sec.label}
                                </NavLink>
                            ) : (
                                <div key={sec.key}>
                                    <button
                                        type="button"
                                        onClick={() => toggle(sec.key)}
                                        style={sectionHeaderStyle(openSection === sec.key)}
                                    >
                                        <span style={{ fontSize: 11, color: "#9aa0b2" }}>
                                            {openSection === sec.key ? "▾" : "▸"}
                                        </span>
                                        <span>{sec.label}</span>
                                    </button>
                                    {openSection === sec.key && (
                                        <nav style={{ display: "flex", flexDirection: "column", gap: 2 }}>
                                            {(sec.items ?? [])
                                                .filter((item) => !item.adminOnly || isAdmin)
                                                .map((item) => (
                                                    <NavLink key={item.to} to={item.to} end={item.end}
                                                             style={subLinkStyle(accent)}>
                                                        {item.label}
                                                    </NavLink>
                                                ))}
                                        </nav>
                                    )}
                                </div>
                            )
                        )}
                </MenuGroup>
            ))}
        </>
    );
}
