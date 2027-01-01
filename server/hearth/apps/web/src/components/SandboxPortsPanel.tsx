"use client";

import { useCallback, useEffect, useState } from "react";
import {
  AlertCircle,
  Check,
  Copy,
  Globe,
  Lock,
  Plus,
  RefreshCw,
  Trash2,
  X,
} from "lucide-react";
import { hearthApi, type PortItem } from "@/lib/hearth-api";

export function SandboxPortsPanel({ sandboxId }: { sandboxId: string }) {
  const [ports, setPorts] = useState<PortItem[]>([]);
  const [loading, setLoading] = useState(true);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);
  const [newPort, setNewPort] = useState("");
  const [adding, setAdding] = useState(false);
  const [copiedPort, setCopiedPort] = useState<number | null>(null);
  const [confirmPublic, setConfirmPublic] = useState<PortItem | null>(null);
  const [busyPort, setBusyPort] = useState<number | null>(null);

  const load = useCallback(async () => {
    try {
      const res = await hearthApi.listPorts(sandboxId);
      setPorts(res.ports);
      setErrorMsg(null);
    } catch (err) {
      setErrorMsg(err instanceof Error ? err.message : "Failed to load ports");
    } finally {
      setLoading(false);
    }
  }, [sandboxId]);

  useEffect(() => {
    void load();
  }, [load]);

  async function handleAddPort() {
    const portNum = Number(newPort.trim());
    if (!Number.isInteger(portNum) || portNum < 1 || portNum > 65535) {
      setErrorMsg("Enter a valid port (80, 443, or 1024–65535).");
      return;
    }
    setAdding(true);
    setErrorMsg(null);
    try {
      await hearthApi.createPort(sandboxId, portNum, false);
      setNewPort("");
      await load();
    } catch (err) {
      setErrorMsg(err instanceof Error ? err.message : "Failed to add port route");
    } finally {
      setAdding(false);
    }
  }

  async function setVisibility(item: PortItem, isPublic: boolean) {
    setBusyPort(item.port);
    setErrorMsg(null);
    try {
      if (!item.routeId) {
        await hearthApi.createPort(sandboxId, item.port, isPublic);
      } else {
        await hearthApi.togglePortVisibility(sandboxId, item.port, isPublic);
      }
      setConfirmPublic(null);
      await load();
    } catch (err) {
      setErrorMsg(err instanceof Error ? err.message : "Failed to update visibility");
    } finally {
      setBusyPort(null);
    }
  }

  async function handleDelete(item: PortItem) {
    if (!item.routeId) return;
    setBusyPort(item.port);
    setErrorMsg(null);
    try {
      await hearthApi.deletePort(sandboxId, item.port);
      await load();
    } catch (err) {
      setErrorMsg(err instanceof Error ? err.message : "Failed to delete port route");
    } finally {
      setBusyPort(null);
    }
  }

  async function copyUrl(item: PortItem) {
    try {
      await navigator.clipboard.writeText(item.previewUrl);
      setCopiedPort(item.port);
      setTimeout(() => setCopiedPort(null), 1500);
    } catch {
      setErrorMsg("Clipboard access denied; copy URL manually.");
    }
  }

  return (
    <section
      id="ports"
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
          <Globe size={15} strokeWidth={1.6} style={{ color: "var(--accent)" }} />
          Ports & Preview URLs
        </span>
        <span style={{ fontSize: 11.5, color: "var(--text-muted)" }}>
          Private by default (owner only)
        </span>
        <div style={{ flex: 1 }} />
        <input
          value={newPort}
          onChange={(e) => setNewPort(e.target.value)}
          onKeyDown={(e) => e.key === "Enter" && void handleAddPort()}
          placeholder="Port (e.g. 3000)"
          style={{
            padding: "5px 8px",
            borderRadius: 5,
            border: "1px solid var(--border)",
            background: "var(--bg-surface)",
            color: "var(--text-primary)",
            fontSize: 12,
            width: 130,
          }}
        />
        <button
          disabled={adding}
          onClick={() => void handleAddPort()}
          style={{
            display: "inline-flex",
            alignItems: "center",
            gap: 4,
            padding: "5px 10px",
            borderRadius: 5,
            border: "none",
            background: "var(--accent)",
            color: "#fff",
            fontSize: 12,
            fontWeight: 600,
            cursor: "pointer",
          }}
        >
          <Plus size={13} strokeWidth={1.8} /> Add port
        </button>
        <button onClick={() => void load()} style={actBtn} aria-label="Refresh ports">
          <RefreshCw size={13} strokeWidth={1.6} />
        </button>
      </div>

      {errorMsg && (
        <div role="alert" style={{ display: "flex", alignItems: "center", gap: 6, padding: "8px 10px", marginBottom: 10, borderRadius: 6, border: "1px solid var(--error)", background: "rgba(248,81,73,0.1)", color: "var(--error)", fontSize: 12 }}>
          <AlertCircle size={14} strokeWidth={1.8} />
          <span>{errorMsg}</span>
        </div>
      )}

      {loading ? (
        <div style={{ fontSize: 12.5, color: "var(--text-muted)" }}>Loading ports…</div>
      ) : ports.length === 0 ? (
        <div style={{ fontSize: 12.5, color: "var(--text-muted)" }}>
          No listening ports discovered or configured yet.
        </div>
      ) : (
        <table style={{ width: "100%", borderCollapse: "collapse", fontSize: 12 }}>
          <thead>
            <tr style={{ borderBottom: "1px solid var(--border)", color: "var(--text-muted)", textAlign: "left" }}>
              <th style={{ padding: "6px 8px" }}>Port</th>
              <th style={{ padding: "6px 8px" }}>Preview URL</th>
              <th style={{ padding: "6px 8px" }}>Visibility</th>
              <th style={{ padding: "6px 8px", textAlign: "right" }}>Actions</th>
            </tr>
          </thead>
          <tbody>
            {ports.map((p) => (
              <tr key={p.port} style={{ borderBottom: "1px solid var(--border)" }}>
                <td className="mono tabular-nums" style={{ padding: "7px 8px", fontWeight: 600 }}>
                  {p.port}
                  {p.discovered && (
                    <span style={{ marginLeft: 6, fontSize: 10.5, fontWeight: 400, color: "var(--success)" }}>
                      live
                    </span>
                  )}
                </td>
                <td className="mono" style={{ padding: "7px 8px", fontSize: 11.5, color: "var(--text-secondary)" }}>
                  {p.previewUrl}
                </td>
                <td style={{ padding: "7px 8px" }}>
                  <span
                    style={{
                      display: "inline-flex",
                      alignItems: "center",
                      gap: 4,
                      padding: "2px 7px",
                      borderRadius: 4,
                      fontSize: 11,
                      fontWeight: 500,
                      border: `1px solid ${p.isPublic ? "var(--warning)" : "var(--border)"}`,
                      color: p.isPublic ? "var(--warning)" : "var(--text-secondary)",
                      background: "var(--bg-surface)",
                    }}
                  >
                    {p.isPublic ? (
                      <>
                        <Globe size={11} strokeWidth={1.8} /> Public (Anyone with URL)
                      </>
                    ) : (
                      <>
                        <Lock size={11} strokeWidth={1.8} /> Private (Owner Only)
                      </>
                    )}
                  </span>
                </td>
                <td style={{ padding: "7px 8px", textAlign: "right" }}>
                  <div style={{ display: "inline-flex", gap: 5 }}>
                    <button onClick={() => void copyUrl(p)} style={actBtn} title="Copy preview URL">
                      {copiedPort === p.port ? (
                        <>
                          <Check size={12} style={{ color: "var(--success)" }} /> Copied
                        </>
                      ) : (
                        <>
                          <Copy size={12} strokeWidth={1.6} /> Copy URL
                        </>
                      )}
                    </button>
                    {p.isPublic ? (
                      <button
                        disabled={busyPort === p.port}
                        onClick={() => void setVisibility(p, false)}
                        style={actBtn}
                      >
                        <Lock size={12} strokeWidth={1.6} /> Make Private
                      </button>
                    ) : (
                      <button
                        disabled={busyPort === p.port}
                        onClick={() => setConfirmPublic(p)}
                        style={{ ...actBtn, color: "var(--warning)" }}
                      >
                        <Globe size={12} strokeWidth={1.6} /> Make Public
                      </button>
                    )}
                    {p.routeId && (
                      <button
                        disabled={busyPort === p.port}
                        onClick={() => void handleDelete(p)}
                        style={{ ...actBtn, color: "var(--error)" }}
                        aria-label={`Delete port ${p.port}`}
                      >
                        <Trash2 size={12} />
                      </button>
                    )}
                  </div>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      )}

      {confirmPublic && (
        <div
          style={{ position: "fixed", inset: 0, background: "rgba(0,0,0,0.55)", display: "grid", placeItems: "center", zIndex: 50, padding: 16 }}
          onClick={() => setConfirmPublic(null)}
        >
          <div
            role="dialog"
            aria-label="Make port public"
            onClick={(e) => e.stopPropagation()}
            style={{ width: "100%", maxWidth: 420, background: "var(--bg-panel)", border: "1px solid var(--warning)", borderRadius: 10, padding: 18 }}
          >
            <div style={{ display: "flex", alignItems: "center", marginBottom: 8 }}>
              <h3 style={{ fontSize: 14.5, fontWeight: 600, margin: 0, color: "var(--warning)" }}>
                Expose port {confirmPublic.port} publicly?
              </h3>
              <div style={{ flex: 1 }} />
              <button onClick={() => setConfirmPublic(null)} style={{ background: "transparent", border: "none", color: "var(--text-secondary)", cursor: "pointer" }} aria-label="Close">
                <X size={15} />
              </button>
            </div>
            <p style={{ fontSize: 12.5, color: "var(--text-secondary)", margin: "0 0 14px" }}>
              Anyone with <span className="mono">{confirmPublic.previewUrl}</span> will be able to access this port without signing in. Hearth cookies remain isolated and are never forwarded.
            </p>
            <div style={{ display: "flex", justifyContent: "flex-end", gap: 8 }}>
              <button onClick={() => setConfirmPublic(null)} style={actBtn}>Cancel</button>
              <button
                onClick={() => void setVisibility(confirmPublic, true)}
                style={{ ...actBtn, background: "var(--warning)", color: "#0c0e12", border: "none", fontWeight: 600 }}
              >
                Confirm Public
              </button>
            </div>
          </div>
        </div>
      )}
    </section>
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
