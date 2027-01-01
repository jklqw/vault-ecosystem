"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { Play, RefreshCw, TerminalSquare, Trash2, AlertCircle, X } from "lucide-react";
import { hearthApi } from "@/lib/hearth-api";

const API_BASE = process.env.NEXT_PUBLIC_API_URL ?? "http://localhost:3001";

type DrawerTab = "terminal" | "output" | "problems";
type ConnState = "idle" | "waking" | "connected" | "reconnecting" | "exited";

interface OutputEntry {
  id: number;
  kind: "command" | "stdout" | "stderr" | "meta";
  text: string;
}

function statusPillColor(state: ConnState): string {
  if (state === "connected") return "var(--success)";
  if (state === "waking" || state === "reconnecting") return "var(--warning)";
  if (state === "exited") return "var(--error)";
  return "var(--text-muted)";
}

export function SandboxBottomPanel({
  sandboxId,
  theme,
  onClose,
}: {
  sandboxId: string;
  theme: "dark" | "light";
  onClose: () => void;
}) {
  const [tab, setTab] = useState<DrawerTab>("terminal");
  const [connState, setConnState] = useState<ConnState>("idle");
  const [termError, setTermError] = useState<string | null>(null);

  const [cmdInput, setCmdInput] = useState("");
  const [runningCmd, setRunningCmd] = useState(false);
  const [outputs, setOutputs] = useState<OutputEntry[]>([]);
  const nextOutId = useRef(1);

  const termContainerRef = useRef<HTMLDivElement>(null);
  const wsRef = useRef<WebSocket | null>(null);
  const xtermRef = useRef<{
    write: (data: string) => void;
    dispose: () => void;
    onData: (cb: (data: string) => void) => { dispose: () => void };
    cols: number;
    rows: number;
    fit: () => void;
  } | null>(null);

  const appendOut = useCallback((kind: OutputEntry["kind"], text: string) => {
    const id = nextOutId.current++;
    setOutputs((prev) => [...prev, { id, kind, text }]);
  }, []);

  const connectTerminal = useCallback(async (isReconnect = false) => {
    if (!sandboxId) return;
    setTermError(null);
    setConnState(isReconnect ? "reconnecting" : "waking");
    try {
      wsRef.current?.close();
      const cols = Math.min(300, Math.max(20, xtermRef.current?.cols ?? 100));
      const rows = Math.min(120, Math.max(5, xtermRef.current?.rows ?? 28));
      const ticketRes = await hearthApi.createTerminalTicket(sandboxId, cols, rows);

      const wsProto = API_BASE.startsWith("https") ? "wss" : "ws";
      const wsHost = API_BASE.replace(/^https?:\/\//, "");
      const ws = new WebSocket(
        `${wsProto}://${wsHost}/api/v1/sandboxes/${encodeURIComponent(sandboxId)}/terminals/stream?ticket=${encodeURIComponent(ticketRes.ticket)}`,
      );
      wsRef.current = ws;

      ws.onopen = () => {
        setConnState("connected");
      };

      ws.onmessage = (ev) => {
        try {
          const msg = JSON.parse(String(ev.data)) as {
            type?: string;
            data?: string;
            exitCode?: number | null;
            message?: string;
          };
          if (msg.type === "data" && typeof msg.data === "string") {
            xtermRef.current?.write(msg.data);
          } else if (msg.type === "exit") {
            setConnState("exited");
            xtermRef.current?.write(`\r\n[session exited: ${msg.exitCode ?? "?"}]\r\n`);
          } else if (msg.type === "error" && typeof msg.message === "string") {
            setTermError(msg.message);
          }
        } catch {
          // Ignore malformed frame.
        }
      };

      ws.onclose = () => {
        setConnState((prev) => (prev === "exited" ? "exited" : "exited"));
      };

      ws.onerror = () => {
        setTermError("WebSocket terminal connection failed");
        setConnState("exited");
      };
    } catch (err) {
      setTermError(err instanceof Error ? err.message : "Failed to connect terminal");
      setConnState("exited");
    }
  }, [sandboxId]);

  useEffect(() => {
    if (tab !== "terminal" || !termContainerRef.current) return;
    let disposed = false;
    let disposeOnData: (() => void) | undefined;
    let ro: ResizeObserver | undefined;

    (async () => {
      const { Terminal } = await import("@xterm/xterm");
      const { FitAddon } = await import("@xterm/addon-fit");
      const { WebLinksAddon } = await import("@xterm/addon-web-links");
      if (disposed || !termContainerRef.current) return;

      const term = new Terminal({
        fontFamily: '"JetBrains Mono", "Fira Code", ui-monospace, monospace',
        fontSize: 13,
        cursorBlink: true,
        scrollback: 5000,
        theme:
          theme === "dark"
            ? { background: "#11141a", foreground: "#e6edf3", cursor: "#3b82f6" }
            : { background: "#ffffff", foreground: "#1f2328", cursor: "#3b82f6" },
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
        onData: (cb) => term.onData(cb),
        fit: () => fit.fit(),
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
          const cols = Math.min(300, Math.max(20, term.cols));
          const rows = Math.min(120, Math.max(5, term.rows));
          wsRef.current.send(JSON.stringify({ type: "resize", cols, rows }));
        }
      });
      ro.observe(termContainerRef.current);
    })();

    return () => {
      disposed = true;
      disposeOnData?.();
      ro?.disconnect();
      xtermRef.current?.dispose();
      xtermRef.current = null;
    };
  }, [tab, theme]);

  useEffect(() => {
    return () => {
      wsRef.current?.close();
    };
  }, []);

  async function runExec() {
    const cmd = cmdInput.trim();
    if (!cmd || runningCmd) return;
    setRunningCmd(true);
    appendOut("command", `$ ${cmd}\n`);
    try {
      const res = await hearthApi.execInSandbox(sandboxId, ["sh", "-c", cmd]);
      if (res.stdout) appendOut("stdout", res.stdout);
      if (res.stderr) appendOut("stderr", res.stderr);
      appendOut(
        "meta",
        `[exit ${res.exitCode ?? "?"} · ${res.durationMs}ms${res.truncated ? " · truncated" : ""}]\n`,
      );
    } catch (err) {
      appendOut("stderr", `${err instanceof Error ? err.message : "Command failed"}\n`);
    } finally {
      setRunningCmd(false);
    }
  }

  return (
    <div
      style={{
        height: "100%",
        display: "flex",
        flexDirection: "column",
        background: "var(--bg-surface)",
        borderTop: "1px solid var(--border)",
      }}
    >
      {/* Tab bar */}
      <div
        style={{
          display: "flex",
          alignItems: "center",
          gap: 4,
          height: 32,
          padding: "0 10px",
          borderBottom: "1px solid var(--border)",
          background: "var(--bg-panel)",
          flexShrink: 0,
        }}
      >
        {(
          [
            ["terminal", "Terminal"],
            ["output", "Output"],
            ["problems", "Problems"],
          ] as const
        ).map(([id, label]) => (
          <button
            key={id}
            onClick={() => setTab(id)}
            style={{
              padding: "4px 10px",
              fontSize: 12,
              border: "none",
              borderBottom: tab === id ? "2px solid var(--accent)" : "2px solid transparent",
              background: "transparent",
              color: tab === id ? "var(--text-primary)" : "var(--text-secondary)",
              cursor: "pointer",
              fontWeight: tab === id ? 600 : 400,
            }}
          >
            {label}
          </button>
        ))}

        <div style={{ flex: 1 }} />

        {tab === "terminal" && (
          <>
            <span
              style={{
                display: "inline-flex",
                alignItems: "center",
                gap: 5,
                fontSize: 11.5,
                color: statusPillColor(connState),
                marginRight: 8,
              }}
            >
              <span
                style={{
                  width: 6,
                  height: 6,
                  borderRadius: 3,
                  background: statusPillColor(connState),
                  display: "inline-block",
                }}
              />
              {connState}
            </span>
            <button
              onClick={() => void connectTerminal(connState !== "idle")}
              style={toolbarBtnStyle}
              title={connState === "idle" ? "Connect terminal" : "Reconnect terminal"}
            >
              {connState === "idle" ? (
                <>
                  <TerminalSquare size={12} strokeWidth={1.7} /> Connect
                </>
              ) : (
                <>
                  <RefreshCw size={12} strokeWidth={1.7} /> Reconnect
                </>
              )}
            </button>
          </>
        )}

        {tab === "output" && (
          <button onClick={() => setOutputs([])} style={toolbarBtnStyle} title="Clear output">
            <Trash2 size={12} strokeWidth={1.7} /> Clear
          </button>
        )}

        <button onClick={onClose} style={iconBtnStyle} aria-label="Hide bottom panel" title="Hide (Ctrl+`)">
          <X size={13} />
        </button>
      </div>

      {/* Body */}
      {tab === "terminal" && (
        <div style={{ flex: 1, minHeight: 0, display: "flex", flexDirection: "column" }}>
          {termError && (
            <div style={{ display: "flex", alignItems: "center", gap: 6, padding: "4px 10px", fontSize: 11.5, color: "var(--error)", borderBottom: "1px solid var(--border)" }}>
              <AlertCircle size={13} strokeWidth={1.8} />
              <span>{termError}</span>
            </div>
          )}
          <div ref={termContainerRef} style={{ flex: 1, minHeight: 0, padding: "4px 6px" }} />
        </div>
      )}

      {tab === "output" && (
        <div style={{ flex: 1, minHeight: 0, display: "flex", flexDirection: "column" }}>
          <div style={{ display: "flex", gap: 6, padding: "6px 10px", borderBottom: "1px solid var(--border)" }}>
            <input
              value={cmdInput}
              onChange={(e) => setCmdInput(e.target.value)}
              onKeyDown={(e) => e.key === "Enter" && void runExec()}
              placeholder="Run command in sandbox (e.g. ls -la)"
              style={{
                flex: 1,
                padding: "5px 8px",
                borderRadius: 5,
                border: "1px solid var(--border)",
                background: "var(--bg-canvas)",
                color: "var(--text-primary)",
                fontFamily: "ui-monospace, monospace",
                fontSize: 12,
              }}
            />
            <button
              onClick={() => void runExec()}
              disabled={runningCmd || !cmdInput.trim()}
              style={{
                display: "inline-flex",
                alignItems: "center",
                gap: 5,
                padding: "5px 12px",
                borderRadius: 5,
                border: "none",
                background: "var(--accent)",
                color: "#fff",
                fontSize: 12,
                fontWeight: 600,
                cursor: "pointer",
                opacity: runningCmd || !cmdInput.trim() ? 0.6 : 1,
              }}
            >
              <Play size={12} strokeWidth={1.8} />
              {runningCmd ? "Running…" : "Run"}
            </button>
          </div>
          <pre
            className="mono tabular-nums"
            style={{
              flex: 1,
              minHeight: 0,
              overflow: "auto",
              margin: 0,
              padding: "8px 12px",
              fontSize: 12,
              whiteSpace: "pre-wrap",
              wordBreak: "break-word",
            }}
          >
            {outputs.length === 0 ? (
              <span style={{ color: "var(--text-muted)" }}>
                Command output will appear here as plain escaped text.
              </span>
            ) : (
              outputs.map((o) => (
                <span
                  key={o.id}
                  style={{
                    color:
                      o.kind === "stderr"
                        ? "var(--error)"
                        : o.kind === "command"
                          ? "var(--accent)"
                          : o.kind === "meta"
                            ? "var(--text-muted)"
                            : "var(--text-primary)",
                  }}
                >
                  {o.text}
                </span>
              ))
            )}
          </pre>
        </div>
      )}

      {tab === "problems" && (
        <div style={{ padding: 14, fontSize: 12, color: "var(--text-muted)" }}>
          No problems reported.
        </div>
      )}
    </div>
  );
}

const toolbarBtnStyle: React.CSSProperties = {
  display: "inline-flex",
  alignItems: "center",
  gap: 4,
  padding: "3px 8px",
  borderRadius: 4,
  border: "1px solid var(--border)",
  background: "var(--bg-surface)",
  color: "var(--text-secondary)",
  fontSize: 11.5,
  cursor: "pointer",
};

const iconBtnStyle: React.CSSProperties = {
  padding: 3,
  borderRadius: 4,
  border: "none",
  background: "transparent",
  color: "var(--text-secondary)",
  cursor: "pointer",
  display: "inline-flex",
};
