"use client";

import { useState } from "react";
import { AlertTriangle, Square, X } from "lucide-react";

export interface StopCandidate {
  id: string;
  name: string;
  state: string;
  lastActivityAt?: string;
}

export function CapacityExceededModal({
  title,
  message,
  candidates,
  retryAfterSeconds,
  onStopAndRetry,
  onClose,
}: {
  title: string;
  message: string;
  candidates: StopCandidate[];
  retryAfterSeconds?: number | undefined;
  onStopAndRetry: (candidateId: string) => Promise<void>;
  onClose: () => void;
}) {
  const [busyId, setBusyId] = useState<string | null>(null);
  const [errMsg, setErrMsg] = useState<string | null>(null);

  async function handleStop(candidateId: string) {
    setBusyId(candidateId);
    setErrMsg(null);
    try {
      await onStopAndRetry(candidateId);
    } catch (err) {
      setErrMsg(err instanceof Error ? err.message : "Failed to stop candidate sandbox");
    } finally {
      setBusyId(null);
    }
  }

  return (
    <div
      style={{
        position: "fixed",
        inset: 0,
        background: "rgba(0,0,0,0.55)",
        display: "grid",
        placeItems: "center",
        zIndex: 60,
        padding: 16,
      }}
      onClick={onClose}
    >
      <div
        role="dialog"
        aria-label={title}
        onClick={(e) => e.stopPropagation()}
        style={{
          width: "100%",
          maxWidth: 460,
          background: "var(--bg-panel)",
          border: "1px solid var(--warning)",
          borderRadius: 10,
          padding: 20,
        }}
      >
        <div style={{ display: "flex", alignItems: "center", gap: 8, marginBottom: 8 }}>
          <AlertTriangle size={17} strokeWidth={1.8} style={{ color: "var(--warning)" }} />
          <h2 style={{ fontSize: 15, fontWeight: 600, margin: 0 }}>{title}</h2>
          <div style={{ flex: 1 }} />
          <button
            onClick={onClose}
            style={{ background: "transparent", border: "none", color: "var(--text-secondary)", cursor: "pointer" }}
            aria-label="Close"
          >
            <X size={15} />
          </button>
        </div>

        <p style={{ fontSize: 12.5, color: "var(--text-secondary)", margin: "0 0 12px" }}>
          {message}
          {retryAfterSeconds !== undefined && retryAfterSeconds > 0 && (
            <span className="tabular-nums"> Retry suggested in {retryAfterSeconds}s.</span>
          )}
        </p>

        {errMsg && (
          <div role="alert" style={{ padding: "7px 10px", marginBottom: 10, borderRadius: 6, border: "1px solid var(--error)", color: "var(--error)", fontSize: 12 }}>
            {errMsg}
          </div>
        )}

        {candidates.length === 0 ? (
          <div style={{ fontSize: 12, color: "var(--text-muted)", marginBottom: 12 }}>
            No running sandboxes available to stop. Try again shortly.
          </div>
        ) : (
          <div style={{ display: "grid", gap: 6, marginBottom: 14 }}>
            {candidates.map((c) => (
              <div
                key={c.id}
                style={{
                  display: "flex",
                  alignItems: "center",
                  gap: 10,
                  padding: "8px 10px",
                  borderRadius: 6,
                  border: "1px solid var(--border)",
                  background: "var(--bg-surface)",
                }}
              >
                <div style={{ flex: 1, minWidth: 0 }}>
                  <div style={{ fontWeight: 600, fontSize: 12.5 }}>{c.name}</div>
                  <div style={{ fontSize: 11, color: "var(--text-muted)" }}>{c.state}</div>
                </div>
                <button
                  disabled={busyId !== null}
                  onClick={() => void handleStop(c.id)}
                  style={{
                    display: "inline-flex",
                    alignItems: "center",
                    gap: 5,
                    padding: "5px 10px",
                    borderRadius: 5,
                    border: "1px solid var(--warning)",
                    background: "transparent",
                    color: "var(--warning)",
                    fontSize: 12,
                    fontWeight: 600,
                    cursor: "pointer",
                  }}
                >
                  <Square size={11} strokeWidth={2} />
                  {busyId === c.id ? "Stopping…" : "Stop & Retry"}
                </button>
              </div>
            ))}
          </div>
        )}

        <div style={{ display: "flex", justifyContent: "flex-end" }}>
          <button
            onClick={onClose}
            style={{
              padding: "6px 14px",
              borderRadius: 6,
              border: "1px solid var(--border)",
              background: "var(--bg-surface)",
              color: "var(--text-primary)",
              fontSize: 12.5,
              cursor: "pointer",
            }}
          >
            Close
          </button>
        </div>
      </div>
    </div>
  );
}
