"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { Clock, Lock, Play, RefreshCw, TerminalSquare, Trash2 } from "lucide-react";
import type {
  BaseImageItem,
  StartBuildSessionResponse,
  TemplateItem,
} from "@/lib/template-studio-api";

type TermStatus = "idle" | "connecting" | "connected" | "disconnected";

function formatCountdown(expiresAtIso: string, nowMs: number): string {
  const diffSec = Math.max(0, Math.floor((Date.parse(expiresAtIso) - nowMs) / 1000));
  const m = Math.floor(diffSec / 60);
  const s = diffSec % 60;
  return `${String(m).padStart(2, "0")}:${String(s).padStart(2, "0")}`;
}

export function BuildSessionWorkbench({
  templates,
  baseImages,
  selectedTemplateId,
  onSelectTemplateId,
  activeSession,
  starting,
  cancelling,
  onStartSession,
  onOpenSealModal,
  onCancelSession,
}: {
  templates: TemplateItem[];
  baseImages: BaseImageItem[];
  selectedTemplateId: string;
  onSelectTemplateId: (id: string) => void;
  activeSession: StartBuildSessionResponse | null;
  starting: boolean;
  cancelling: boolean;
  onStartSession: (payload: {
    templateId: string;
    targetVersion: string;
    baseImageRef: string;
    ttlMinutes: number;
  }) => Promise<void>;
  onOpenSealModal: () => void;
  onCancelSession: () => Promise<void>;
}) {
  const parentOptions: Array<{ label: string; ref: string }> = [
    ...baseImages.map((img) => ({
      label: `Base OS: ${img.name}@${img.tag}`,
      ref: `${img.name}@${img.tag}`,
    })),
    ...templates.flatMap((t) =>
      t.versions
        .filter((v) => v.status === "PUBLISHED")
        .map((v) => ({
          label: `Template: ${t.slug}:${v.version}`,
          ref: v.strataImageRef,
        })),
    ),
  ];

  const [targetVersion, setTargetVersion] = useState("1.0.0");
  const [baseImageRef, setBaseImageRef] = useState(
    parentOptions[0]?.ref ?? "ubuntu-24.04@1.0.1",
  );
  const [ttlMinutes, setTtlMinutes] = useState(60);
  const [nowMs, setNowMs] = useState(() => Date.now());
  const [termStatus, setTermStatus] = useState<TermStatus>("idle");
  const [termError, setTermError] = useState<string | null>(null);

  const termContainerRef = useRef<HTMLDivElement>(null);
  const wsRef = useRef<WebSocket | null>(null);
  const xtermRef = useRef<{
    write: (data: string) => void;
    dispose: () => void;
    cols: number;
    rows: number;
  } | null>(null);

  useEffect(() => {
    if (!activeSession) return;
    const timer = setInterval(() => setNowMs(Date.now()), 1000);
    return () => clearInterval(timer);
  }, [activeSession]);

  const connectTerminal = useCallback((terminalUrl: string) => {
    setTermError(null);
    setTermStatus("connecting");
    try {
      wsRef.current?.close();
      const ws = new WebSocket(terminalUrl);
      wsRef.current = ws;

      ws.onopen = () => {
        setTermStatus("connected");
      };

      ws.onmessage = (ev) => {
        const raw = String(ev.data);
        try {
          const msg = JSON.parse(raw) as {
            type?: string;
            data?: string;
            exitCode?: number | null;
            message?: string;
          };
          if (msg.type === "data" && typeof msg.data === "string") {
            xtermRef.current?.write(msg.data);
          } else if (msg.type === "exit") {
            setTermStatus("disconnected");
            xtermRef.current?.write(`\r\n[session exited: ${msg.exitCode ?? "?"}]\r\n`);
          } else if (msg.type === "error" && typeof msg.message === "string") {
            setTermError(msg.message);
          }
        } catch {
          xtermRef.current?.write(raw);
        }
      };

      ws.onclose = () => {
        setTermStatus("disconnected");
      };

      ws.onerror = () => {
        setTermError("Build terminal WebSocket connection failed");
        setTermStatus("disconnected");
      };
    } catch (err) {
      setTermError(err instanceof Error ? err.message : "Failed to open terminal");
      setTermStatus("disconnected");
    }
  }, []);

  useEffect(() => {
    if (!activeSession || !termContainerRef.current) return;
    let disposed = false;
    let disposeOnData: (() => void) | undefined;
    let ro: ResizeObserver | undefined;

    (async () => {
      const { Terminal } = await import("@xterm/xterm");
      const { FitAddon } = await import("@xterm/addon-fit");
      const { WebLinksAddon } = await import("@xterm/addon-web-links");
      if (disposed || !termContainerRef.current) return;

      const isLight = document.documentElement.dataset.theme === "light";
      const term = new Terminal({
        fontFamily: '"JetBrains Mono", "Fira Code", ui-monospace, monospace',
        fontSize: 13,
        cursorBlink: true,
        scrollback: 5000,
        theme: isLight
          ? { background: "#ffffff", foreground: "#1f2328", cursor: "#3b82f6" }
          : { background: "#11141a", foreground: "#e6edf3", cursor: "#3b82f6" },
      });
      const fit = new FitAddon();
      term.loadAddon(fit);
      term.loadAddon(new WebLinksAddon());
      term.open(termContainerRef.current);
      fit.fit();

      const dataSub = term.onData((data) => {
        if (wsRef.current && wsRef.current.readyState === WebSocket.OPEN) {
          wsRef.current.send(JSON.stringify({ type: "input", data }));
        }
      });
      disposeOnData = () => dataSub.dispose();

      xtermRef.current = {
        write: (d) => term.write(d),
        dispose: () => term.dispose(),
        get cols() {
          return term.cols;
        },
        get rows() {
          return term.rows;
        },
      };

      ro = new ResizeObserver(() => {
        fit.fit();
        if (wsRef.current && wsRef.current.readyState === WebSocket.OPEN) {
          wsRef.current.send(
            JSON.stringify({
              type: "resize",
              cols: Math.min(300, Math.max(20, term.cols)),
              rows: Math.min(120, Math.max(5, term.rows)),
            }),
          );
        }
      });
      ro.observe(termContainerRef.current);

      if (activeSession.sandbox.terminalUrl) {
        connectTerminal(activeSession.sandbox.terminalUrl);
      }
    })();

    return () => {
      disposed = true;
      disposeOnData?.();
      ro?.disconnect();
      wsRef.current?.close();
      xtermRef.current?.dispose();
      xtermRef.current = null;
    };
  }, [activeSession, connectTerminal]);

  async function handleStart(e: React.FormEvent) {
    e.preventDefault();
    const tplId = selectedTemplateId || templates[0]?.id;
    if (!tplId) return;
    await onStartSession({
      templateId: tplId,
      targetVersion: targetVersion.trim(),
      baseImageRef: baseImageRef.trim() || "ubuntu-24.04@1.0.1",
      ttlMinutes,
    });
  }

  return (
    <div
      style={{
        display: "flex",
        flexDirection: "column",
        borderRadius: 8,
        border: "1px solid var(--border)",
        background: "var(--bg-panel)",
        overflow: "hidden",
      }}
    >
      <div
        style={{
          padding: "10px 14px",
          borderBottom: "1px solid var(--border)",
          background: "var(--bg-surface)",
          display: "flex",
          alignItems: "center",
          gap: 8,
        }}
      >
        <TerminalSquare size={15} strokeWidth={1.6} style={{ color: "var(--accent)" }} />
        <span style={{ fontSize: 12.5, fontWeight: 600 }}>Build Session Workbench</span>
        <div style={{ flex: 1 }} />
        {activeSession && (
          <span
            className="mono tabular-nums"
            style={{
              display: "inline-flex",
              alignItems: "center",
              gap: 4,
              fontSize: 11.5,
              padding: "2px 8px",
              borderRadius: 4,
              border: "1px solid var(--border)",
              color: "var(--text-secondary)",
            }}
          >
            <Clock size={12} strokeWidth={1.6} />
            TTL {formatCountdown(activeSession.session.expiresAt, nowMs)}
          </span>
        )}
      </div>

      {!activeSession ? (
        <form onSubmit={(e) => void handleStart(e)} style={{ padding: 16 }}>
          <p style={{ fontSize: 12.5, color: "var(--text-secondary)", margin: "0 0 12px" }}>
            Spin up an isolated ephemeral builder container, install packages interactively via
            terminal, then scrub and seal an immutable image version.
          </p>

          <label htmlFor="bs-template" style={labelStyle}>
            Target template
          </label>
          <select
            id="bs-template"
            value={selectedTemplateId || templates[0]?.id || ""}
            onChange={(e) => onSelectTemplateId(e.target.value)}
            required
            style={inputStyle}
          >
            {templates.length === 0 ? (
              <option value="">Create a template first</option>
            ) : (
              templates.map((t) => (
                <option key={t.id} value={t.id}>
                  {t.name} ({t.slug})
                </option>
              ))
            )}
          </select>

          <label htmlFor="bs-parent" style={labelStyle}>
            Parent Base OS / Published Template
          </label>
          <select
            id="bs-parent"
            value={baseImageRef}
            onChange={(e) => setBaseImageRef(e.target.value)}
            style={inputStyle}
          >
            {parentOptions.length === 0 ? (
              <option value="ubuntu-24.04@1.0.1">ubuntu-24.04@1.0.1</option>
            ) : (
              parentOptions.map((opt) => (
                <option key={opt.ref} value={opt.ref}>
                  {opt.label}
                </option>
              ))
            )}
          </select>

          <div style={{ display: "grid", gridTemplateColumns: "1fr 120px", gap: 10 }}>
            <div>
              <label htmlFor="bs-version" style={labelStyle}>
                Target version tag
              </label>
              <input
                id="bs-version"
                value={targetVersion}
                onChange={(e) => setTargetVersion(e.target.value)}
                placeholder="1.0.0"
                required
                style={inputStyle}
              />
            </div>
            <div>
              <label htmlFor="bs-ttl" style={labelStyle}>
                TTL (minutes)
              </label>
              <input
                id="bs-ttl"
                type="number"
                min={5}
                max={180}
                value={ttlMinutes}
                onChange={(e) => setTtlMinutes(Number(e.target.value) || 60)}
                style={inputStyle}
              />
            </div>
          </div>

          <button
            type="submit"
            disabled={starting || templates.length === 0 || !targetVersion.trim()}
            style={{
              ...primaryBtnStyle,
              width: "100%",
              justifyContent: "center",
              opacity: starting || templates.length === 0 || !targetVersion.trim() ? 0.6 : 1,
            }}
          >
            <Play size={14} strokeWidth={1.8} />
            {starting ? "Starting build session…" : "Start Build Session"}
          </button>
        </form>
      ) : (
        <div style={{ display: "flex", flexDirection: "column" }}>
          <div
            style={{
              display: "flex",
              alignItems: "center",
              flexWrap: "wrap",
              gap: 8,
              padding: "10px 14px",
              borderBottom: "1px solid var(--border)",
              fontSize: 12,
            }}
          >
            <span className="mono" style={{ fontWeight: 600 }}>
              {activeSession.sandbox.name}
            </span>
            <span
              style={{
                padding: "1px 6px",
                borderRadius: 4,
                border: "1px solid var(--border)",
                color: "var(--text-secondary)",
                fontSize: 11,
              }}
            >
              {activeSession.sandbox.state}
            </span>
            <span
              style={{
                padding: "1px 6px",
                borderRadius: 4,
                border: "1px solid var(--border)",
                fontSize: 11,
                color:
                  termStatus === "connected"
                    ? "var(--success)"
                    : termStatus === "connecting"
                      ? "var(--warning)"
                      : "var(--text-muted)",
              }}
            >
              terminal: {termStatus}
            </span>
            <div style={{ flex: 1 }} />
            <button
              type="button"
              onClick={() => connectTerminal(activeSession.sandbox.terminalUrl)}
              style={smallBtnStyle}
              title="Reconnect terminal"
            >
              <RefreshCw size={12} strokeWidth={1.6} />
              Reconnect
            </button>
            <button
              type="button"
              onClick={onOpenSealModal}
              style={{ ...primaryBtnStyle, padding: "5px 11px", fontSize: 12 }}
            >
              <Lock size={12} strokeWidth={1.8} />
              Save &amp; Seal Version
            </button>
            <button
              type="button"
              disabled={cancelling}
              onClick={() => void onCancelSession()}
              style={{
                ...smallBtnStyle,
                color: "var(--error)",
                borderColor: "var(--error)",
                opacity: cancelling ? 0.6 : 1,
              }}
            >
              <Trash2 size={12} strokeWidth={1.6} />
              {cancelling ? "Destroying…" : "Cancel Session"}
            </button>
          </div>

          {termError && (
            <div
              role="alert"
              style={{
                padding: "6px 14px",
                fontSize: 11.5,
                color: "var(--warning)",
                borderBottom: "1px solid var(--border)",
                background: "rgba(210,153,34,0.08)",
              }}
            >
              {termError}
            </div>
          )}

          <div
            data-testid="template-build-terminal"
            ref={termContainerRef}
            style={{
              height: 360,
              width: "100%",
              padding: 6,
              boxSizing: "border-box",
              background: "#11141a",
            }}
          />
        </div>
      )}
    </div>
  );
}

const labelStyle: React.CSSProperties = {
  display: "block",
  fontSize: 11.5,
  color: "var(--text-secondary)",
  marginBottom: 4,
};

const inputStyle: React.CSSProperties = {
  width: "100%",
  padding: "7px 9px",
  borderRadius: 6,
  border: "1px solid var(--border)",
  background: "var(--bg-surface)",
  color: "var(--text-primary)",
  fontSize: 12.5,
  boxSizing: "border-box",
  marginBottom: 10,
};

const primaryBtnStyle: React.CSSProperties = {
  display: "inline-flex",
  alignItems: "center",
  gap: 6,
  padding: "7px 14px",
  borderRadius: 6,
  background: "var(--accent)",
  color: "#fff",
  border: "none",
  cursor: "pointer",
  fontSize: 12.5,
  fontWeight: 600,
};

const smallBtnStyle: React.CSSProperties = {
  display: "inline-flex",
  alignItems: "center",
  gap: 5,
  padding: "4px 9px",
  borderRadius: 5,
  border: "1px solid var(--border)",
  background: "var(--bg-surface)",
  color: "var(--text-primary)",
  cursor: "pointer",
  fontSize: 11.5,
  fontWeight: 500,
};
