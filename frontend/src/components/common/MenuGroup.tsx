import { useEffect, useState, type ReactNode } from "react";

// 사이드바 대메뉴(기록·계획·참고 등) — 제목을 누르면 아래 메뉴 전체를 접고 편다.
// 접힘 상태는 브라우저에 기억하고, 지금 보고 있는 페이지가 이 묶음 안에 있으면 자동으로 편다.

const storageKey = (id: string) => `sidebar.group.${id}`;

function readOpen(id: string, fallback: boolean): boolean {
    try {
        const v = localStorage.getItem(storageKey(id));
        return v == null ? fallback : v === "1";
    } catch {
        return fallback;
    }
}

export default function MenuGroup({
    id,
    label,
    active = false,
    defaultOpen = true,
    first = false,
    children,
}: {
    id: string;
    label: string;
    /** 지금 페이지가 이 묶음 안에 있음 → 펼친다 */
    active?: boolean;
    defaultOpen?: boolean;
    first?: boolean;
    children: ReactNode;
}) {
    const [open, setOpen] = useState(() => active || readOpen(id, defaultOpen));

    useEffect(() => {
        if (active) setOpen(true);
    }, [active]);

    const toggle = () => {
        setOpen((v) => {
            try {
                localStorage.setItem(storageKey(id), v ? "0" : "1");
            } catch {
                /* 저장 못 해도 동작엔 지장 없음 */
            }
            return !v;
        });
    };

    return (
        <div style={{ marginTop: first ? 0 : 14 }}>
            <button
                type="button"
                onClick={toggle}
                aria-expanded={open}
                style={{
                    display: "flex",
                    alignItems: "center",
                    gap: 6,
                    width: "100%",
                    background: "none",
                    border: "none",
                    cursor: "pointer",
                    padding: "6px 8px",
                    font: "inherit",
                    fontSize: 12,
                    fontWeight: 700,
                    letterSpacing: 0.5,
                    color: active ? "#1b2236" : "#9aa0b2",
                    textAlign: "left",
                }}
            >
                <span style={{ fontSize: 10, width: 10 }}>{open ? "▾" : "▸"}</span>
                <span>{label}</span>
            </button>
            {open && (
                <div style={{ marginLeft: 10, paddingLeft: 4, borderLeft: "1px solid #eef0f4" }}>
                    {children}
                </div>
            )}
        </div>
    );
}
