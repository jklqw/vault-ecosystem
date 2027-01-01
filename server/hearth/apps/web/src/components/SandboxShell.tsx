"use client";

import Link from "next/link";
import { usePathname, useRouter } from "next/navigation";
import { useEffect, useState, type ReactNode } from "react";
import { Layers, LogOut, Moon, Server, Sun, FolderGit2, Settings, Shield } from "lucide-react";
import { api } from "@/lib/api-client";
import { QuotaBanner } from "@/components/QuotaBanner";

export function SandboxShell({
  children,
  maxWidth = 1120,
}: {
  children: ReactNode;
  maxWidth?: number;
}) {
  const pathname = usePathname();
  const router = useRouter();
  const [theme, setTheme] = useState<"dark" | "light">("dark");
  const [displayName, setDisplayName] = useState<string>("");
  const [userRole, setUserRole] = useState<string>("USER");

  useEffect(() => {
    const saved = localStorage.getItem("webide-theme") as "dark" | "light" | null;
    if (saved === "light" || saved === "dark") {
      setTheme(saved);
      document.documentElement.dataset.theme = saved;
    }
    api<{ displayName: string; role?: string }>("/api/v1/auth/me")
      .then((u) => {
        setDisplayName(u.displayName);
        setUserRole(u.role ?? "USER");
      })
      .catch(() => router.replace("/login"));
  }, [router]);

  function toggleTheme() {
    const next = theme === "dark" ? "light" : "dark";
    setTheme(next);
    localStorage.setItem("webide-theme", next);
    document.documentElement.dataset.theme = next;
  }

  async function logout() {
    await api("/api/v1/auth/logout", { method: "POST" }).catch(() => {});
    router.replace("/login");
  }

  const isAdmin = userRole === "ADMIN" || userRole === "OWNER";
  const showTemplateStudio =
    userRole === "OWNER" ||
    (process.env.NEXT_PUBLIC_TEMPLATE_BUILDER_ACCESS === "admin_only" && userRole === "ADMIN");
  const navItems = [
    { href: "/sandboxes", label: "Sandboxes", icon: Server, active: pathname?.startsWith("/sandboxes") },
    { href: "/dashboard", label: "Workspaces", icon: FolderGit2, active: pathname === "/dashboard" || pathname?.startsWith("/workspace") },
    { href: "/settings", label: "Settings", icon: Settings, active: pathname === "/settings" },
    ...(showTemplateStudio
      ? [{ href: "/template-studio", label: "Template Studio", icon: Layers, active: pathname?.startsWith("/template-studio") }]
      : []),
    ...(isAdmin
      ? [{ href: "/admin", label: "Admin", icon: Shield, active: pathname?.startsWith("/admin") }]
      : []),
  ];

  return (
    <div style={{ minHeight: "100vh", background: "var(--bg-canvas)", color: "var(--text-primary)" }}>
      <header
        style={{
          display: "flex",
          alignItems: "center",
          gap: 16,
          padding: "0 20px",
          height: 48,
          borderBottom: "1px solid var(--border)",
          background: "var(--bg-surface)",
        }}
      >
        <Link
          href="/sandboxes"
          style={{
            display: "flex",
            alignItems: "center",
            gap: 8,
            color: "var(--text-primary)",
            textDecoration: "none",
            fontWeight: 700,
            fontSize: 14,
            letterSpacing: -0.2,
          }}
        >
          <span
            style={{
              width: 8,
              height: 8,
              borderRadius: 2,
              background: "var(--accent)",
              display: "inline-block",
            }}
          />
          Hearth
        </Link>

        <nav style={{ display: "flex", alignItems: "center", gap: 4 }}>
          {navItems.map(({ href, label, icon: Icon, active }) => (
            <Link
              key={href}
              href={href}
              style={{
                display: "flex",
                alignItems: "center",
                gap: 6,
                padding: "5px 10px",
                borderRadius: 6,
                textDecoration: "none",
                fontSize: 12.5,
                fontWeight: active ? 600 : 500,
                color: active ? "var(--text-primary)" : "var(--text-secondary)",
                background: active ? "var(--bg-panel)" : "transparent",
                border: active ? "1px solid var(--border)" : "1px solid transparent",
              }}
            >
              <Icon size={15} strokeWidth={1.6} />
              {label}
            </Link>
          ))}
        </nav>

        <div style={{ flex: 1 }} />

        <button
          onClick={toggleTheme}
          aria-label="Toggle theme"
          title="Toggle theme"
          style={iconBtnStyle}
        >
          {theme === "dark" ? (
            <Sun size={16} strokeWidth={1.6} />
          ) : (
            <Moon size={16} strokeWidth={1.6} />
          )}
        </button>
        {displayName && (
          <span style={{ fontSize: 12.5, color: "var(--text-secondary)" }}>{displayName}</span>
        )}
        <button onClick={logout} aria-label="Sign out" title="Sign out" style={iconBtnStyle}>
          <LogOut size={16} strokeWidth={1.6} />
        </button>
      </header>

      <main style={{ maxWidth, margin: "0 auto", padding: "24px 20px 48px" }}>
        <QuotaBanner />
        {children}
      </main>
    </div>
  );
}

export const iconBtnStyle: React.CSSProperties = {
  padding: 6,
  borderRadius: 6,
  border: "1px solid var(--border)",
  background: "transparent",
  color: "var(--text-secondary)",
  cursor: "pointer",
  display: "inline-flex",
  alignItems: "center",
  justifyContent: "center",
};
