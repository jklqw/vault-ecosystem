"use client";

import dynamic from "next/dynamic";
import Link from "next/link";
import { useParams } from "next/navigation";
import { useCallback, useEffect, useRef, useState } from "react";
import { Panel, PanelGroup, PanelResizeHandle } from "react-resizable-panels";
import {
  AlertTriangle,
  ArrowLeft,
  ChevronRight,
  FileCode2,
  FilePlus2,
  Globe,
  Moon,
  Play,
  RefreshCw,
  Save,
  Sun,
  TerminalSquare,
  Trash2,
  X,
} from "lucide-react";
import { ApiError } from "@/lib/api-client";
import {
  hearthApi,
  type HomeTreeEntry,
  type SandboxSummary,
} from "@/lib/hearth-api";
import { SandboxBottomPanel } from "@/components/SandboxBottomPanel";
import { SandboxStateBadge } from "@/components/SandboxStateBadge";

const Editor = dynamic(() => import("@monaco-editor/react").then((m) => m.default), { ssr: false });

interface OpenTab {
  path: string;
  content: string;
  etag: string | null;
  dirty: boolean;
  saving: boolean;
}

function detectLanguage(path: string): string {
  const lower = path.toLowerCase();
  if (lower.endsWith(".ts") || lower.endsWith(".tsx")) return "typescript";
  if (lower.endsWith(".js") || lower.endsWith(".jsx") || lower.endsWith(".mjs")) return "javascript";
  if (lower.endsWith(".py")) return "python";
  if (lower.endsWith(".go")) return "go";
  if (lower.endsWith(".rs")) return "rust";
  if (lower.endsWith(".java")) return "java";
  if (lower.endsWith(".c") || lower.endsWith(".h")) return "c";
  if (lower.endsWith(".cpp") || lower.endsWith(".hpp")) return "cpp";
  if (lower.endsWith(".json")) return "json";
  if (lower.endsWith(".md")) return "markdown";
  if (lower.endsWith(".sh")) return "shell";
  if (lower.endsWith(".yaml") || lower.endsWith(".yml")) return "yaml";
  if (lower.endsWith(".html")) return "html";
  if (lower.endsWith(".css")) return "css";
  return "plaintext";
}

export default function SandboxIdePage() {
  const params = useParams<{ sandboxId: string }>();
  const sandboxId = params?.sandboxId ?? "";

  const [theme, setTheme] = useState<"dark" | "light">("dark");
  const [sandbox, setSandbox] = useState<SandboxSummary | null>(null);
  const [entries, setEntries] = useState<HomeTreeEntry[]>([]);
  const [tabs, setTabs] = useState<OpenTab[]>([]);
  const [activePath, setActivePath] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);
  const [waking, setWaking] = useState(false);
  const [statusMsg, setStatusMsg] = useState<string | null>(null);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);
  const [newFilePath, setNewFilePath] = useState("");
  const [showNewFile, setShowNewFile] = useState(false);
  const [showDrawer, setShowDrawer] = useState(true);

  const [conflict, setConflict] = useState<{
    path: string;
    localContent: string;
    serverEtag: string | null;
  } | null>(null);

  const autosaveTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  const tabsRef = useRef<OpenTab[]>([]);
  tabsRef.current = tabs;

  useEffect(() => {
    const saved = localStorage.getItem("webide-theme") as "dark" | "light" | null;
    if (saved === "light" || saved === "dark") {
      setTheme(saved);
      document.documentElement.dataset.theme = saved;
    }
    const onKeyDown = (e: KeyboardEvent) => {
      if ((e.ctrlKey || e.metaKey) && e.key === "`") {
        e.preventDefault();
        setShowDrawer((v) => !v);
      }
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, []);

  function toggleTheme() {
    const next = theme === "dark" ? "light" : "dark";
    setTheme(next);
    localStorage.setItem("webide-theme", next);
    document.documentElement.dataset.theme = next;
  }

  const loadTree = useCallback(async () => {
    if (!sandboxId) return;
    const res = await hearthApi.listHomeTree(sandboxId);
    const filesOnly = res.entries
      .filter((e) => e.type === "file")
      .sort((a, b) => a.path.localeCompare(b.path));
    setEntries(filesOnly);
  }, [sandboxId]);

  const loadSandboxAndFiles = useCallback(async () => {
    if (!sandboxId) return;
    setErrorMsg(null);
    try {
      const sbxRes = await hearthApi.getSandbox(sandboxId);
      setSandbox(sbxRes.sandbox);
      if (sbxRes.sandbox.state === "running") {
        await loadTree();
      }
    } catch (err) {
      setErrorMsg(err instanceof Error ? err.message : "Failed to load sandbox");
    } finally {
      setLoading(false);
    }
  }, [sandboxId, loadTree]);

  useEffect(() => {
    void loadSandboxAndFiles();
  }, [loadSandboxAndFiles]);

  async function handleWake() {
    if (!sandbox) return;
    setWaking(true);
    setErrorMsg(null);
    try {
      const res = await hearthApi.lifecycle(sandbox.id, "wake");
      setSandbox(res.sandbox);
      await loadTree();
    } catch (err) {
      setErrorMsg(err instanceof Error ? err.message : "Failed to wake sandbox");
    } finally {
      setWaking(false);
    }
  }

  async function openFile(path: string) {
    const existing = tabsRef.current.find((t) => t.path === path);
    if (existing) {
      setActivePath(path);
      return;
    }
    setErrorMsg(null);
    try {
      const file = await hearthApi.readHomeFile(sandboxId, path);
      setTabs((prev) => [
        ...prev,
        { path: file.path, content: file.content, etag: file.etag, dirty: false, saving: false },
      ]);
      setActivePath(file.path);
    } catch (err) {
      setErrorMsg(err instanceof Error ? err.message : `Failed to open ${path}`);
    }
  }

  const saveTab = useCallback(
    async (path: string, forceOverwrite = false) => {
      const target = tabsRef.current.find((t) => t.path === path);
      if (!target || (!target.dirty && !forceOverwrite)) return;

      setTabs((prev) => prev.map((t) => (t.path === path ? { ...t, saving: true } : t)));
      try {
        const res = await hearthApi.writeHomeFile(
          sandboxId,
          path,
          target.content,
          forceOverwrite ? undefined : (target.etag ?? undefined),
        );
        setTabs((prev) =>
          prev.map((t) =>
            t.path === path ? { ...t, etag: res.etag, dirty: false, saving: false } : t,
          ),
        );
        setStatusMsg(`Saved ${path}`);
        setTimeout(() => setStatusMsg(null), 2_000);
      } catch (err) {
        setTabs((prev) => prev.map((t) => (t.path === path ? { ...t, saving: false } : t)));
        if (err instanceof ApiError && err.status === 409) {
          const details = err.details as { currentEtag?: string | null } | undefined;
          setConflict({
            path,
            localContent: target.content,
            serverEtag: details?.currentEtag ?? null,
          });
          return;
        }
        setErrorMsg(err instanceof Error ? `Save failed: ${err.message}` : "Save failed");
      }
    },
    [sandboxId],
  );

  function updateTabContent(path: string, value: string) {
    setTabs((prev) =>
      prev.map((t) => (t.path === path ? { ...t, content: value, dirty: true } : t)),
    );
    if (autosaveTimerRef.current) clearTimeout(autosaveTimerRef.current);
    autosaveTimerRef.current = setTimeout(() => {
      void saveTab(path);
    }, 750);
  }

  async function handleCreateFile() {
    const cleaned = newFilePath.trim();
    if (!cleaned) return;
    setErrorMsg(null);
    try {
      await hearthApi.writeHomeFile(sandboxId, cleaned, "");
      setShowNewFile(false);
      setNewFilePath("");
      await loadTree();
      await openFile(cleaned);
    } catch (err) {
      setErrorMsg(err instanceof Error ? err.message : "Failed to create file");
    }
  }

  async function handleDeleteFile(path: string) {
    if (!confirm(`Delete "${path}" from sandbox home?`)) return;
    setErrorMsg(null);
    try {
      await hearthApi.deleteHomeFile(sandboxId, path);
      setTabs((prev) => prev.filter((t) => t.path !== path));
      if (activePath === path) {
        const remaining = tabsRef.current.filter((t) => t.path !== path);
        setActivePath(remaining[0]?.path ?? null);
      }
      await loadTree();
    } catch (err) {
      setErrorMsg(err instanceof Error ? err.message : "Failed to delete file");
    }
  }

  async function handleConflictReload() {
    if (!conflict) return;
    const p = conflict.path;
    setConflict(null);
    try {
      const fresh = await hearthApi.readHomeFile(sandboxId, p);
      setTabs((prev) =>
        prev.map((t) =>
          t.path === p ? { ...t, content: fresh.content, etag: fresh.etag, dirty: false } : t,
        ),
      );
      setStatusMsg(`Reloaded ${p} from sandbox`);
    } catch (err) {
      setErrorMsg(err instanceof Error ? err.message : "Failed to reload file");
    }
  }

  async function handleConflictOverwrite() {
    if (!conflict) return;
    const p = conflict.path;
    setConflict(null);
    await saveTab(p, true);
  }

  function closeTab(path: string) {
    const nextTabs = tabs.filter((t) => t.path !== path);
    setTabs(nextTabs);
    if (activePath === path) {
      setActivePath(nextTabs[nextTabs.length - 1]?.path ?? null);
    }
  }

  const activeTab = tabs.find((t) => t.path === activePath) ?? null;

  return (
    <div style={{ height: "100vh", display: "flex", flexDirection: "column", background: "var(--bg-canvas)" }}>
      {/* Top IDE Bar */}
      <header
        style={{
          height: 40,
          display: "flex",
          alignItems: "center",
          gap: 10,
          padding: "0 12px",
          borderBottom: "1px solid var(--border)",
          background: "var(--bg-surface)",
          flexShrink: 0,
        }}
      >
        <Link
          href={`/sandboxes/${sandboxId}`}
          style={{ display: "inline-flex", alignItems: "center", gap: 5, color: "var(--text-secondary)", textDecoration: "none", fontSize: 12 }}
        >
          <ArrowLeft size={14} strokeWidth={1.6} />
          Back
        </Link>
        <span style={{ color: "var(--border)" }}>|</span>
        <span style={{ fontWeight: 600, fontSize: 13 }}>{sandbox?.name ?? "Sandbox IDE"}</span>
        {sandbox && <SandboxStateBadge state={sandbox.state} />}
        {activeTab && (
          <div style={{ display: "inline-flex", alignItems: "center", gap: 4, fontSize: 12, color: "var(--text-muted)", marginLeft: 8 }}>
            <ChevronRight size={12} />
            <span className="mono">{activeTab.path}</span>
          </div>
        )}
        <div style={{ flex: 1 }} />
        {statusMsg && <span style={{ fontSize: 11.5, color: "var(--success)" }}>{statusMsg}</span>}
        {activeTab && (
          <button
            onClick={() => void saveTab(activeTab.path)}
            disabled={!activeTab.dirty || activeTab.saving}
            style={{
              display: "inline-flex",
              alignItems: "center",
              gap: 5,
              padding: "4px 10px",
              borderRadius: 5,
              border: "1px solid var(--border)",
              background: activeTab.dirty ? "var(--accent)" : "var(--bg-panel)",
              color: activeTab.dirty ? "#fff" : "var(--text-muted)",
              fontSize: 12,
              cursor: activeTab.dirty ? "pointer" : "default",
            }}
          >
            <Save size={13} strokeWidth={1.7} />
            {activeTab.saving ? "Saving…" : "Save"}
          </button>
        )}
        <Link
          href={`/sandboxes/${sandboxId}#ports`}
          style={{ ...iconBtn, textDecoration: "none", gap: 4, alignItems: "center", fontSize: 11.5, padding: "4px 8px" }}
          title="Manage Ports & Preview URLs"
        >
          <Globe size={13} strokeWidth={1.6} /> Ports
        </Link>
        <button
          onClick={() => setShowDrawer((v) => !v)}
          style={{
            ...iconBtn,
            background: showDrawer ? "var(--bg-panel)" : "transparent",
          }}
          aria-label="Toggle terminal panel"
          title="Toggle Terminal (Ctrl+`)"
        >
          <TerminalSquare size={15} strokeWidth={1.6} />
        </button>
        <button onClick={toggleTheme} style={iconBtn} aria-label="Toggle theme">
          {theme === "dark" ? <Sun size={15} strokeWidth={1.6} /> : <Moon size={15} strokeWidth={1.6} />}
        </button>
      </header>

      {errorMsg && (
        <div role="alert" style={{ display: "flex", alignItems: "center", gap: 8, padding: "6px 12px", background: "rgba(248,81,73,0.1)", borderBottom: "1px solid var(--error)", color: "var(--error)", fontSize: 12 }}>
          <AlertTriangle size={14} strokeWidth={1.8} />
          <span style={{ flex: 1 }}>{errorMsg}</span>
          <button onClick={() => setErrorMsg(null)} style={{ background: "transparent", border: "none", color: "inherit", cursor: "pointer" }}>
            <X size={13} />
          </button>
        </div>
      )}

      {/* Auto-wake prompt when sandbox is not running */}
      {!loading && sandbox && sandbox.state !== "running" ? (
        <div style={{ flex: 1, display: "grid", placeItems: "center", padding: 24 }}>
          <div style={{ maxWidth: 420, textAlign: "center", padding: 24, borderRadius: 8, background: "var(--bg-panel)", border: "1px solid var(--border)" }}>
            <SandboxStateBadge state={sandbox.state} />
            <h2 style={{ fontSize: 16, fontWeight: 600, margin: "12px 0 6px" }}>
              Sandbox is {sandbox.state}
            </h2>
            <p style={{ fontSize: 12.5, color: "var(--text-secondary)", margin: "0 0 16px" }}>
              Wake this sandbox to hydrate your Drive home directory and open the IDE.
            </p>
            <button
              onClick={() => void handleWake()}
              disabled={waking}
              style={{
                display: "inline-flex",
                alignItems: "center",
                gap: 6,
                padding: "8px 16px",
                borderRadius: 6,
                border: "none",
                background: "var(--accent)",
                color: "#fff",
                fontWeight: 600,
                fontSize: 13,
                cursor: "pointer",
              }}
            >
              <Play size={14} strokeWidth={1.8} />
              {waking ? "Waking sandbox…" : "Wake & open IDE"}
            </button>
          </div>
        </div>
      ) : (
        <div style={{ flex: 1, minHeight: 0 }}>
          <PanelGroup direction="horizontal">
            {/* Explorer */}
            <Panel defaultSize={20} minSize={14} maxSize={38}>
              <div style={{ height: "100%", display: "flex", flexDirection: "column", background: "var(--bg-surface)", borderRight: "1px solid var(--border)" }}>
                <div style={{ display: "flex", alignItems: "center", padding: "6px 10px", borderBottom: "1px solid var(--border)", fontSize: 11, textTransform: "uppercase", letterSpacing: 0.4, color: "var(--text-muted)" }}>
                  <span>/home/{sandbox?.username ?? "user"}</span>
                  <div style={{ flex: 1 }} />
                  <button onClick={() => setShowNewFile((v) => !v)} style={miniBtn} title="New file" aria-label="New file">
                    <FilePlus2 size={14} strokeWidth={1.6} />
                  </button>
                  <button onClick={() => void loadTree()} style={miniBtn} title="Refresh tree" aria-label="Refresh tree">
                    <RefreshCw size={13} strokeWidth={1.6} />
                  </button>
                </div>

                {showNewFile && (
                  <div style={{ display: "flex", gap: 4, padding: 6, borderBottom: "1px solid var(--border)" }}>
                    <input
                      autoFocus
                      value={newFilePath}
                      onChange={(e) => setNewFilePath(e.target.value)}
                      onKeyDown={(e) => e.key === "Enter" && void handleCreateFile()}
                      placeholder="src/main.ts"
                      style={{ flex: 1, minWidth: 0, padding: "4px 6px", fontSize: 12, borderRadius: 4, border: "1px solid var(--border)", background: "var(--bg-panel)", color: "var(--text-primary)" }}
                    />
                    <button onClick={() => void handleCreateFile()} style={{ padding: "4px 8px", borderRadius: 4, border: "none", background: "var(--accent)", color: "#fff", fontSize: 11.5, cursor: "pointer" }}>
                      Add
                    </button>
                  </div>
                )}

                <div style={{ flex: 1, overflow: "auto", padding: 4 }}>
                  {entries.length === 0 ? (
                    <div style={{ padding: 12, fontSize: 12, color: "var(--text-muted)" }}>
                      No files in home directory.
                    </div>
                  ) : (
                    entries.map((entry) => {
                      const active = entry.path === activePath;
                      return (
                        <div
                          key={entry.path}
                          onClick={() => void openFile(entry.path)}
                          style={{
                            display: "flex",
                            alignItems: "center",
                            gap: 6,
                            padding: "5px 8px",
                            borderRadius: 4,
                            cursor: "pointer",
                            fontSize: 12,
                            background: active ? "var(--bg-hover)" : "transparent",
                            color: active ? "var(--text-primary)" : "var(--text-secondary)",
                          }}
                        >
                          <FileCode2 size={14} strokeWidth={1.6} style={{ flexShrink: 0, opacity: 0.8 }} />
                          <span style={{ flex: 1, overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap" }}>
                            {entry.path}
                          </span>
                          <button
                            onClick={(e) => {
                              e.stopPropagation();
                              void handleDeleteFile(entry.path);
                            }}
                            style={{ ...miniBtn, opacity: 0.6 }}
                            title={`Delete ${entry.path}`}
                            aria-label={`Delete ${entry.path}`}
                          >
                            <Trash2 size={12} />
                          </button>
                        </div>
                      );
                    })
                  )}
                </div>
              </div>
            </Panel>

            <PanelResizeHandle style={{ width: 2, background: "var(--border)" }} />

            {/* Editor + Bottom Drawer Column */}
            <Panel defaultSize={80} minSize={40}>
              <PanelGroup direction="vertical">
                <Panel defaultSize={showDrawer ? 68 : 100} minSize={25}>
                  <div style={{ height: "100%", display: "flex", flexDirection: "column" }}>
                    {/* Tabs */}
                    <div style={{ display: "flex", alignItems: "center", height: 34, borderBottom: "1px solid var(--border)", background: "var(--bg-surface)", overflowX: "auto" }}>
                      {tabs.map((t) => {
                        const isActive = t.path === activePath;
                        return (
                          <div
                            key={t.path}
                            onClick={() => setActivePath(t.path)}
                            style={{
                              display: "inline-flex",
                              alignItems: "center",
                              gap: 6,
                              padding: "0 10px",
                              height: "100%",
                              borderRight: "1px solid var(--border)",
                              background: isActive ? "var(--bg-canvas)" : "transparent",
                              color: isActive ? "var(--text-primary)" : "var(--text-secondary)",
                              fontSize: 12,
                              cursor: "pointer",
                              whiteSpace: "nowrap",
                            }}
                          >
                            <span>{t.path.split("/").pop()}</span>
                            {t.dirty && <span style={{ width: 6, height: 6, borderRadius: 3, background: "var(--warning)" }} />}
                            <button
                              onClick={(e) => {
                                e.stopPropagation();
                                closeTab(t.path);
                              }}
                              style={{ background: "transparent", border: "none", color: "inherit", cursor: "pointer", padding: 0, display: "flex" }}
                              aria-label={`Close ${t.path}`}
                            >
                              <X size={12} />
                            </button>
                          </div>
                        );
                      })}
                    </div>

                    {/* Monaco pane */}
                    <div style={{ flex: 1, minHeight: 0 }}>
                      {activeTab ? (
                        <Editor
                          height="100%"
                          theme={theme === "dark" ? "vs-dark" : "light"}
                          language={detectLanguage(activeTab.path)}
                          value={activeTab.content}
                          onChange={(val) => updateTabContent(activeTab.path, val ?? "")}
                          onMount={(editor, monaco) => {
                            editor.addCommand(monaco.KeyMod.CtrlCmd | monaco.KeyCode.KeyS, () => {
                              if (activePath) void saveTab(activePath);
                            });
                          }}
                          options={{
                            fontSize: 13,
                            fontFamily: '"JetBrains Mono", "Fira Code", monospace',
                            automaticLayout: true,
                            scrollBeyondLastLine: false,
                            minimap: { enabled: false },
                            padding: { top: 8 },
                          }}
                        />
                      ) : (
                        <div style={{ height: "100%", display: "grid", placeItems: "center", color: "var(--text-muted)", fontSize: 13 }}>
                          Select a file from the explorer to edit.
                        </div>
                      )}
                    </div>
                  </div>
                </Panel>

                {showDrawer && (
                  <>
                    <PanelResizeHandle style={{ height: 2, background: "var(--border)" }} />
                    <Panel defaultSize={32} minSize={15} maxSize={65}>
                      <SandboxBottomPanel
                        sandboxId={sandboxId}
                        theme={theme}
                        onClose={() => setShowDrawer(false)}
                      />
                    </Panel>
                  </>
                )}
              </PanelGroup>
            </Panel>
          </PanelGroup>
        </div>
      )}

      {/* Optimistic 409 Conflict Modal */}
      {conflict && (
        <div
          style={{
            position: "fixed",
            inset: 0,
            background: "rgba(0,0,0,0.55)",
            display: "grid",
            placeItems: "center",
            zIndex: 50,
            padding: 16,
          }}
        >
          <div
            role="dialog"
            aria-label="File conflict"
            style={{
              width: "100%",
              maxWidth: 440,
              background: "var(--bg-panel)",
              border: "1px solid var(--warning)",
              borderRadius: 10,
              padding: 20,
            }}
          >
            <div style={{ display: "flex", alignItems: "center", gap: 8, color: "var(--warning)", marginBottom: 8 }}>
              <AlertTriangle size={18} strokeWidth={1.8} />
              <h2 style={{ fontSize: 15, fontWeight: 600, margin: 0 }}>Edit conflict detected</h2>
            </div>
            <p style={{ fontSize: 12.5, color: "var(--text-secondary)", margin: "0 0 16px" }}>
              <span className="mono">{conflict.path}</span> was modified inside the sandbox after you opened it. Choose whether to reload the sandbox version or overwrite it with your local edits.
            </p>
            <div style={{ display: "flex", justifyContent: "flex-end", gap: 8 }}>
              <button
                onClick={() => void handleConflictReload()}
                style={{ padding: "7px 14px", borderRadius: 6, border: "1px solid var(--border)", background: "var(--bg-surface)", color: "var(--text-primary)", cursor: "pointer", fontSize: 12.5 }}
              >
                Reload from sandbox
              </button>
              <button
                onClick={() => void handleConflictOverwrite()}
                style={{ padding: "7px 14px", borderRadius: 6, border: "none", background: "var(--warning)", color: "#0c0e12", fontWeight: 600, cursor: "pointer", fontSize: 12.5 }}
              >
                Overwrite
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}

const iconBtn: React.CSSProperties = {
  padding: 5,
  borderRadius: 5,
  border: "1px solid var(--border)",
  background: "transparent",
  color: "var(--text-secondary)",
  cursor: "pointer",
  display: "inline-flex",
};

const miniBtn: React.CSSProperties = {
  padding: 3,
  borderRadius: 4,
  border: "none",
  background: "transparent",
  color: "var(--text-secondary)",
  cursor: "pointer",
  display: "inline-flex",
};
