"use client";

import { useRouter } from "next/navigation";
import { useCallback, useEffect, useState } from "react";
import {
  AlertCircle,
  Copy,
  GitCompare,
  History,
  Plus,
  RotateCcw,
  Trash2,
  X,
} from "lucide-react";
import { ApiError } from "@/lib/api-client";
import {
  formatBytes,
  formatRelativeTime,
  hearthApi,
  type CheckpointItem,
  type DiffResult,
} from "@/lib/hearth-api";

export function SandboxCheckpointsPanel({ sandboxId }: { sandboxId: string }) {
  const router = useRouter();
  const [checkpoints, setCheckpoints] = useState<CheckpointItem[]>([]);
  const [loading, setLoading] = useState(true);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);
  const [statusMsg, setStatusMsg] = useState<string | null>(null);

  const [label, setLabel] = useState("");
  const [scope, setScope] = useState<"both" | "home" | "system">("both");
  const [creating, setCreating] = useState(false);

  const [diffTarget, setDiffTarget] = useState<CheckpointItem | null>(null);
  const [diffData, setDiffData] = useState<DiffResult | null>(null);
  const [diffLoading, setDiffLoading] = useState(false);

  const [cloneTarget, setCloneTarget] = useState<CheckpointItem | null>(null);
  const [cloneName, setCloneName] = useState("");
  const [cloneError, setCloneError] = useState<string | null>(null);
  const [cloning, setCloning] = useState(false);

  const [confirmAction, setConfirmAction] = useState<{
    kind: "restore" | "delete";
    checkpoint: CheckpointItem;
  } | null>(null);
  const [confirmText, setConfirmText] = useState("");
  const [confirmBusy, setConfirmBusy] = useState(false);

  const load = useCallback(async () => {
    try {
      const res = await hearthApi.listCheckpoints(sandboxId);
      setCheckpoints(res.checkpoints);
      setErrorMsg(null);
    } catch (err) {
      if (err instanceof ApiError && err.status === 503) {
        setCheckpoints([]);
      } else {
        setErrorMsg(err instanceof Error ? err.message : "Failed to load checkpoints");
      }
    } finally {
      setLoading(false);
    }
  }, [sandboxId]);

  useEffect(() => {
    void load();
  }, [load]);

  async function handleCreate() {
    setCreating(true);
    setErrorMsg(null);
    setStatusMsg(null);
    try {
      const res = await hearthApi.createCheckpoint(sandboxId, {
        scope,
        ...(label.trim() ? { label: label.trim() } : {}),
      });
      setLabel("");
      setStatusMsg(`Checkpoint job queued (${res.jobId})`);
      await load();
    } catch (err) {
      if (err instanceof ApiError && err.code === "quota_exceeded") {
        setErrorMsg(`Storage quota reached (100% soft-block): ${err.message}`);
      } else {
        setErrorMsg(err instanceof Error ? err.message : "Failed to create checkpoint");
      }
    } finally {
      setCreating(false);
    }
  }

  async function openDiff(cp: CheckpointItem) {
    setDiffTarget(cp);
    setDiffData(null);
    setDiffLoading(true);
    try {
      const res = await hearthApi.diffSandbox(sandboxId, cp.id);
      setDiffData(res);
    } catch (err) {
      setErrorMsg(err instanceof Error ? err.message : "Failed to load diff");
      setDiffTarget(null);
    } finally {
      setDiffLoading(false);
    }
  }

  async function handleClone() {
    if (!cloneTarget || !cloneName.trim()) return;
    setCloning(true);
    setCloneError(null);
    try {
      const res = await hearthApi.cloneSandbox(sandboxId, {
        name: cloneName.trim().toLowerCase(),
        checkpointId: cloneTarget.id,
      });
      setCloneTarget(null);
      setCloneName("");
      router.push(`/sandboxes/${res.sandbox.id}`);
    } catch (err) {
      setCloneError(err instanceof Error ? err.message : "Clone failed");
    } finally {
      setCloning(false);
    }
  }

  const requiredConfirmToken = confirmAction
    ? confirmAction.checkpoint.label?.trim() || confirmAction.checkpoint.id
    : "";

  async function executeConfirmed() {
    if (!confirmAction || confirmText.trim() !== requiredConfirmToken) return;
    setConfirmBusy(true);
    setErrorMsg(null);
    try {
      if (confirmAction.kind === "restore") {
        const res = await hearthApi.restoreCheckpoint(sandboxId, confirmAction.checkpoint.id);
        setStatusMsg(`Restore job queued (${res.jobId})`);
      } else {
        await hearthApi.deleteCheckpoint(sandboxId, confirmAction.checkpoint.id);
        setStatusMsg(`Deleted checkpoint ${confirmAction.checkpoint.id}`);
      }
      setConfirmAction(null);
      setConfirmText("");
      await load();
    } catch (err) {
      setErrorMsg(err instanceof Error ? err.message : "Operation failed");
    } finally {
      setConfirmBusy(false);
    }
  }

  return (
    <section
      style={{
        padding: "14px 16px",
        borderRadius: 8,
        background: "var(--bg-panel)",
        border: "1px solid var(--border)",
        marginTop: 16,
      }}
    >
      <div style={{ display: "flex", flexWrap: "wrap", alignItems: "center", gap: 8, marginBottom: 12 }}>
        <span style={{ display: "inline-flex", alignItems: "center", gap: 6, fontWeight: 600, fontSize: 13 }}>
          <History size={15} strokeWidth={1.6} style={{ color: "var(--accent)" }} />
          Checkpoints
        </span>
        <div style={{ flex: 1 }} />
        <input
          value={label}
          onChange={(e) => setLabel(e.target.value)}
          placeholder="Optional label (e.g. before-upgrade)"
          style={{
            padding: "5px 8px",
            borderRadius: 5,
            border: "1px solid var(--border)",
            background: "var(--bg-surface)",
            color: "var(--text-primary)",
            fontSize: 12,
            width: 210,
          }}
        />
        <select
          value={scope}
          onChange={(e) => setScope(e.target.value as "both" | "home" | "system")}
          style={{
            padding: "5px 8px",
            borderRadius: 5,
            border: "1px solid var(--border)",
            background: "var(--bg-surface)",
            color: "var(--text-primary)",
            fontSize: 12,
          }}
        >
          <option value="both">both</option>
          <option value="home">home</option>
          <option value="system">system</option>
        </select>
        <button
          disabled={creating}
          onClick={() => void handleCreate()}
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
          }}
        >
          <Plus size={13} strokeWidth={1.8} />
          {creating ? "Creating…" : "Create"}
        </button>
      </div>

      {errorMsg && (
        <div role="alert" style={{ display: "flex", alignItems: "center", gap: 6, padding: "8px 10px", marginBottom: 10, borderRadius: 6, border: "1px solid var(--error)", background: "rgba(248,81,73,0.1)", color: "var(--error)", fontSize: 12 }}>
          <AlertCircle size={14} strokeWidth={1.8} />
          <span>{errorMsg}</span>
        </div>
      )}
      {statusMsg && (
        <div style={{ padding: "6px 10px", marginBottom: 10, borderRadius: 6, border: "1px solid var(--border)", background: "var(--bg-surface)", color: "var(--success)", fontSize: 12 }}>
          {statusMsg}
        </div>
      )}

      {loading ? (
        <div style={{ fontSize: 12.5, color: "var(--text-muted)" }}>Loading checkpoints…</div>
      ) : checkpoints.length === 0 ? (
        <div style={{ fontSize: 12.5, color: "var(--text-muted)" }}>
          No checkpoints yet. Create one before making risky changes.
        </div>
      ) : (
        <table style={{ width: "100%", borderCollapse: "collapse", fontSize: 12 }}>
          <thead>
            <tr style={{ borderBottom: "1px solid var(--border)", color: "var(--text-muted)", textAlign: "left" }}>
              <th style={{ padding: "6px 8px" }}>Label / ID</th>
              <th style={{ padding: "6px 8px" }}>Scope</th>
              <th style={{ padding: "6px 8px" }}>Size</th>
              <th style={{ padding: "6px 8px" }}>Created</th>
              <th style={{ padding: "6px 8px", textAlign: "right" }}>Actions</th>
            </tr>
          </thead>
          <tbody>
            {checkpoints.map((cp) => (
              <tr key={cp.id} style={{ borderBottom: "1px solid var(--border)" }}>
                <td style={{ padding: "7px 8px" }}>
                  <div style={{ fontWeight: 500 }}>{cp.label || cp.id}</div>
                  {cp.label && (
                    <div className="mono" style={{ fontSize: 11, color: "var(--text-muted)" }}>
                      {cp.id}
                    </div>
                  )}
                </td>
                <td style={{ padding: "7px 8px", color: "var(--text-secondary)" }}>{cp.scope}</td>
                <td className="tabular-nums" style={{ padding: "7px 8px" }}>
                  {cp.total_bytes !== undefined ? formatBytes(cp.total_bytes) : "—"}
                </td>
                <td className="tabular-nums" style={{ padding: "7px 8px", color: "var(--text-secondary)" }}>
                  {formatRelativeTime(cp.created_at)}
                </td>
                <td style={{ padding: "7px 8px", textAlign: "right" }}>
                  <div style={{ display: "inline-flex", gap: 5 }}>
                    <button onClick={() => void openDiff(cp)} style={actBtn}>
                      <GitCompare size={12} strokeWidth={1.6} /> Diff
                    </button>
                    <button
                      onClick={() => {
                        setCloneError(null);
                        setCloneName("");
                        setCloneTarget(cp);
                      }}
                      style={actBtn}
                    >
                      <Copy size={12} strokeWidth={1.6} /> Clone
                    </button>
                    <button
                      onClick={() => {
                        setConfirmText("");
                        setConfirmAction({ kind: "restore", checkpoint: cp });
                      }}
                      style={{ ...actBtn, color: "var(--warning)" }}
                    >
                      <RotateCcw size={12} strokeWidth={1.6} /> Restore
                    </button>
                    <button
                      onClick={() => {
                        setConfirmText("");
                        setConfirmAction({ kind: "delete", checkpoint: cp });
                      }}
                      style={{ ...actBtn, color: "var(--error)" }}
                    >
                      <Trash2 size={12} strokeWidth={1.6} /> Delete
                    </button>
                  </div>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      )}

      {/* Diff Modal */}
      {diffTarget && (
        <Modal title={`Diff against ${diffTarget.label || diffTarget.id}`} onClose={() => setDiffTarget(null)}>
          {diffLoading ? (
            <div style={{ fontSize: 12.5, color: "var(--text-muted)" }}>Computing diff…</div>
          ) : (
            <pre
              className="mono"
              style={{
                maxHeight: 340,
                overflow: "auto",
                margin: 0,
                padding: 10,
                borderRadius: 6,
                background: "var(--bg-surface)",
                border: "1px solid var(--border)",
                fontSize: 12,
                whiteSpace: "pre-wrap",
              }}
            >
              {JSON.stringify(diffData ?? {}, null, 2)}
            </pre>
          )}
        </Modal>
      )}

      {/* Clone Modal */}
      {cloneTarget && (
        <Modal title={`Clone from ${cloneTarget.label || cloneTarget.id}`} onClose={() => setCloneTarget(null)}>
          {cloneError && (
            <div role="alert" style={{ padding: "8px 10px", marginBottom: 10, borderRadius: 6, border: "1px solid var(--error)", color: "var(--error)", fontSize: 12 }}>
              {cloneError}
            </div>
          )}
          <label style={{ display: "block", fontSize: 12, color: "var(--text-secondary)", marginBottom: 4 }}>
            New sandbox name
          </label>
          <input
            autoFocus
            value={cloneName}
            onChange={(e) => setCloneName(e.target.value)}
            placeholder="my-clone"
            style={inputStyle}
          />
          <div style={{ display: "flex", justifyContent: "flex-end", gap: 8 }}>
            <button onClick={() => setCloneTarget(null)} style={actBtn}>Cancel</button>
            <button
              disabled={cloning || !cloneName.trim()}
              onClick={() => void handleClone()}
              style={{ ...actBtn, background: "var(--accent)", color: "#fff", border: "none" }}
            >
              {cloning ? "Cloning…" : "Clone sandbox"}
            </button>
          </div>
        </Modal>
      )}

      {/* Typed Destructive Confirmation Modal (Restore / Delete) */}
      {confirmAction && (
        <Modal
          title={confirmAction.kind === "restore" ? "Restore checkpoint" : "Delete checkpoint"}
          onClose={() => setConfirmAction(null)}
        >
          <p style={{ fontSize: 12.5, color: "var(--text-secondary)", margin: "0 0 12px" }}>
            {confirmAction.kind === "restore"
              ? "Restoring will replace current unsaved sandbox state with this checkpoint."
              : "This permanently deletes the checkpoint metadata and unreferenced blocks."}{" "}
            Type <strong>{requiredConfirmToken}</strong> to confirm.
          </p>
          <input
            autoFocus
            value={confirmText}
            onChange={(e) => setConfirmText(e.target.value)}
            placeholder={requiredConfirmToken}
            style={inputStyle}
          />
          <div style={{ display: "flex", justifyContent: "flex-end", gap: 8 }}>
            <button onClick={() => setConfirmAction(null)} style={actBtn}>Cancel</button>
            <button
              disabled={confirmBusy || confirmText.trim() !== requiredConfirmToken}
              onClick={() => void executeConfirmed()}
              style={{
                ...actBtn,
                background: confirmAction.kind === "restore" ? "var(--warning)" : "var(--error)",
                color: confirmAction.kind === "restore" ? "#0c0e12" : "#fff",
                border: "none",
                opacity: confirmBusy || confirmText.trim() !== requiredConfirmToken ? 0.5 : 1,
              }}
            >
              {confirmBusy ? "Working…" : confirmAction.kind === "restore" ? "Confirm Restore" : "Confirm Delete"}
            </button>
          </div>
        </Modal>
      )}
    </section>
  );
}

function Modal({
  title,
  onClose,
  children,
}: {
  title: string;
  onClose: () => void;
  children: React.ReactNode;
}) {
  return (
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
      onClick={onClose}
    >
      <div
        role="dialog"
        aria-label={title}
        onClick={(e) => e.stopPropagation()}
        style={{
          width: "100%",
          maxWidth: 480,
          background: "var(--bg-panel)",
          border: "1px solid var(--border)",
          borderRadius: 10,
          padding: 18,
        }}
      >
        <div style={{ display: "flex", alignItems: "center", marginBottom: 12 }}>
          <h3 style={{ fontSize: 14.5, fontWeight: 600, margin: 0 }}>{title}</h3>
          <div style={{ flex: 1 }} />
          <button onClick={onClose} style={{ background: "transparent", border: "none", color: "var(--text-secondary)", cursor: "pointer" }} aria-label="Close">
            <X size={15} />
          </button>
        </div>
        {children}
      </div>
    </div>
  );
}

const actBtn: React.CSSProperties = {
  display: "inline-flex",
  alignItems: "center",
  gap: 4,
  padding: "4px 8px",
  borderRadius: 5,
  border: "1px solid var(--border)",
  background: "var(--bg-surface)",
  color: "var(--text-primary)",
  fontSize: 11.5,
  cursor: "pointer",
};

const inputStyle: React.CSSProperties = {
  width: "100%",
  padding: "8px 10px",
  borderRadius: 6,
  border: "1px solid var(--border)",
  background: "var(--bg-surface)",
  color: "var(--text-primary)",
  fontSize: 13,
  boxSizing: "border-box",
  marginBottom: 12,
};
