"use client";

import Link from "next/link";
import { useCallback, useEffect, useState } from "react";
import {
  AlertCircle,
  AlertTriangle,
  Archive,
  Code2,
  HardDrive,
  Play,
  Plus,
  RefreshCw,
  Server,
  ShieldAlert,
  Square,
  Trash2,
  X,
} from "lucide-react";
import { ApiError } from "@/lib/api-client";
import {
  ALL_TOOLCHAINS,
  formatBytes,
  formatRelativeTime,
  hearthApi,
  type PublishedTemplateItem,
  type QuotaState,
  type SandboxSummary,
  type ToolchainId,
  type UnifiedUsageReport,
} from "@/lib/hearth-api";
import { SandboxShell, iconBtnStyle } from "@/components/SandboxShell";
import { SandboxStateBadge } from "@/components/SandboxStateBadge";
import { CapacityExceededModal, type StopCandidate } from "@/components/CapacityExceededModal";

const SANDBOX_NAME_RE = /^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$/;

function quotaBarColor(state: QuotaState): string {
  if (state === "blocked_100") return "var(--error)";
  if (state === "warn_95") return "var(--error)";
  if (state === "warn_80") return "var(--warning)";
  return "var(--accent)";
}

function quotaStatusLabel(state: QuotaState): string {
  if (state === "blocked_100") return "100% soft-blocked (writes paused)";
  if (state === "warn_95") return "95% critical usage";
  if (state === "warn_80") return "80% warning";
  return "Healthy";
}

export default function SandboxesDashboardPage() {
  const [sandboxes, setSandboxes] = useState<SandboxSummary[]>([]);
  const [usage, setUsage] = useState<UnifiedUsageReport | null>(null);
  const [loading, setLoading] = useState(true);
  const [busyId, setBusyId] = useState<string | null>(null);
  const [errorBanner, setErrorBanner] = useState<string | null>(null);

  const [showCreate, setShowCreate] = useState(false);
  const [name, setName] = useState("");
  const [image, setImage] = useState("ubuntu:24.04");
  const [sourceMode, setSourceMode] = useState<"base" | "template">("base");
  const [templates, setTemplates] = useState<PublishedTemplateItem[]>([]);
  const [selectedTemplateVersionId, setSelectedTemplateVersionId] = useState("");
  const [toolchains, setToolchains] = useState<ToolchainId[]>(["node-lts", "python-3.12"]);
  const [createError, setCreateError] = useState<string | null>(null);
  const [creating, setCreating] = useState(false);

  const [deleteTarget, setDeleteTarget] = useState<SandboxSummary | null>(null);
  const [deleteConfirm, setDeleteConfirm] = useState("");
  const [deleting, setDeleting] = useState(false);

  const [capacityState, setCapacityState] = useState<{
    targetId: string;
    action: "wake" | "stop" | "evict";
    title: string;
    message: string;
    candidates: StopCandidate[];
    retryAfterSeconds?: number | undefined;
  } | null>(null);

  const loadAll = useCallback(async () => {
    setErrorBanner(null);
    try {
      const [sbxRes, usageRes, tplRes] = await Promise.all([
        hearthApi.listSandboxes(),
        hearthApi.getUsage().catch(() => null),
        hearthApi.listPublishedTemplates().catch(() => ({ templates: [] })),
      ]);
      setSandboxes(sbxRes.sandboxes);
      setTemplates(tplRes.templates);
      if (usageRes) setUsage(usageRes);
    } catch (err) {
      if (err instanceof ApiError && err.status === 401) return;
      setErrorBanner(err instanceof Error ? err.message : "Failed to load sandboxes");
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void loadAll();
  }, [loadAll]);

  const runningCount = sandboxes.filter((s) => s.state === "running" || s.state === "starting").length;

  function toggleToolchain(id: ToolchainId) {
    setToolchains((prev) =>
      prev.includes(id) ? prev.filter((x) => x !== id) : [...prev, id],
    );
  }

  async function handleCreate() {
    const cleaned = name.trim().toLowerCase();
    if (!SANDBOX_NAME_RE.test(cleaned)) {
      setCreateError("Name must be 1–63 lowercase letters, digits, or hyphens (no leading/trailing hyphen).");
      return;
    }
    setCreateError(null);
    setCreating(true);
    try {
      const useTemplate = sourceMode === "template" && selectedTemplateVersionId.trim().length > 0;
      await hearthApi.createSandbox({
        name: cleaned,
        ...(useTemplate
          ? { templateVersionId: selectedTemplateVersionId.trim() }
          : { image: image.trim() || "ubuntu:24.04" }),
        toolchains,
      });
      setShowCreate(false);
      setName("");
      setSelectedTemplateVersionId("");
      setSourceMode("base");
      await loadAll();
    } catch (err) {
      if (err instanceof ApiError) {
        if (err.code === "plan_limit_exceeded") {
          setCreateError(`Plan limit reached: ${err.message}`);
        } else if (err.code === "quota_exceeded") {
          setCreateError(`Storage quota exceeded (100% soft-block): ${err.message}`);
        } else {
          setCreateError(err.message);
        }
      } else {
        setCreateError("Failed to create sandbox");
      }
    } finally {
      setCreating(false);
    }
  }

  async function handleAction(sbx: SandboxSummary, action: "wake" | "stop" | "evict") {
    setBusyId(sbx.id);
    setErrorBanner(null);
    try {
      await hearthApi.lifecycle(sbx.id, action);
      await loadAll();
    } catch (err) {
      if (
        err instanceof ApiError &&
        (err.code === "capacity_exceeded" || err.code === "plan_limit_exceeded")
      ) {
        const details = err.details as
          | {
              candidates?: Array<{ id?: string; name?: string; state?: string }>;
              runningSandboxes?: Array<{ id?: string; name?: string; state?: string }>;
              retry_after?: number;
            }
          | undefined;
        const rawList = details?.candidates ?? details?.runningSandboxes ?? [];
        const candidates: StopCandidate[] =
          rawList.length > 0
            ? rawList
                .filter((c): c is { id: string; name?: string; state?: string } => typeof c.id === "string")
                .map((c) => ({ id: c.id, name: c.name ?? c.id, state: c.state ?? "running" }))
            : sandboxes
                .filter((s) => s.id !== sbx.id && (s.state === "running" || s.state === "starting"))
                .map((s) => ({ id: s.id, name: s.name, state: s.state }));
        setCapacityState({
          targetId: sbx.id,
          action,
          title: err.code === "plan_limit_exceeded" ? "Running sandbox limit reached" : "Host capacity exceeded",
          message: err.message,
          candidates,
          retryAfterSeconds: details?.retry_after,
        });
      } else {
        setErrorBanner(
          err instanceof Error ? `${action} failed for ${sbx.name}: ${err.message}` : "Action failed",
        );
      }
    } finally {
      setBusyId(null);
    }
  }

  async function handleDelete() {
    if (!deleteTarget || deleteConfirm.trim() !== deleteTarget.name) return;
    setDeleting(true);
    setErrorBanner(null);
    try {
      await hearthApi.deleteSandbox(deleteTarget.id, true);
      setDeleteTarget(null);
      setDeleteConfirm("");
      await loadAll();
    } catch (err) {
      setErrorBanner(err instanceof Error ? err.message : "Delete failed");
    } finally {
      setDeleting(false);
    }
  }

  const quotaPct = usage ? Math.min(100, Math.max(0, usage.quota.pct)) : 0;

  return (
    <SandboxShell>
      {/* Header row */}
      <div style={{ display: "flex", alignItems: "center", gap: 12, marginBottom: 16 }}>
        <div>
          <h1 style={{ fontSize: 18, fontWeight: 600, margin: 0, letterSpacing: -0.2 }}>
            Sandboxes
          </h1>
          <p style={{ fontSize: 12.5, color: "var(--text-secondary)", margin: "2px 0 0" }}>
            Persistent Ubuntu environments synced with Drive.
          </p>
        </div>
        <div style={{ flex: 1 }} />
        <button onClick={() => void loadAll()} style={iconBtnStyle} title="Refresh" aria-label="Refresh">
          <RefreshCw size={15} strokeWidth={1.6} />
        </button>
        <button
          onClick={() => {
            setCreateError(null);
            setShowCreate(true);
          }}
          style={primaryBtnStyle}
        >
          <Plus size={15} strokeWidth={1.8} />
          New sandbox
        </button>
      </div>

      {/* Plan & Quota Header Bar */}
      {usage && (
        <section
          aria-label="Plan and quota summary"
          style={{
            display: "grid",
            gridTemplateColumns: "minmax(0, 1fr) minmax(0, 1fr) minmax(0, 1.5fr)",
            gap: 12,
            padding: "14px 16px",
            marginBottom: 16,
            background: "var(--bg-panel)",
            border: "1px solid var(--border)",
            borderRadius: 8,
          }}
        >
          <div>
            <div style={metricLabelStyle}>Active Plan</div>
            <div style={{ display: "flex", alignItems: "center", gap: 8, marginTop: 4 }}>
              <span style={{ fontSize: 15, fontWeight: 600 }}>{usage.plan.name}</span>
              <span
                style={{
                  fontSize: 11,
                  padding: "1px 6px",
                  borderRadius: 4,
                  border: "1px solid var(--border)",
                  color: "var(--text-secondary)",
                  background: "var(--bg-surface)",
                }}
              >
                {usage.plan.ramMb} MB RAM
              </span>
            </div>
          </div>

          <div>
            <div style={metricLabelStyle}>Sandboxes</div>
            <div
              className="tabular-nums"
              style={{ display: "flex", gap: 14, marginTop: 4, fontSize: 13 }}
            >
              <span>
                <strong>{runningCount}</strong>
                <span style={{ color: "var(--text-muted)" }}> / {usage.plan.maxRunning} running</span>
              </span>
              <span>
                <strong>{sandboxes.length}</strong>
                <span style={{ color: "var(--text-muted)" }}> / {usage.plan.maxStored} stored</span>
              </span>
            </div>
          </div>

          <div>
            <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", gap: 8 }}>
              <span style={{ ...metricLabelStyle, display: "inline-flex", alignItems: "center", gap: 5 }}>
                <HardDrive size={13} strokeWidth={1.6} />
                Unified Storage
              </span>
              <span
                className="tabular-nums"
                style={{
                  fontSize: 11.5,
                  fontWeight: 500,
                  color: quotaBarColor(usage.quota.state),
                  display: "inline-flex",
                  alignItems: "center",
                  gap: 4,
                }}
              >
                {usage.quota.state !== "ok" && <AlertTriangle size={12} strokeWidth={1.8} />}
                {formatBytes(usage.storage.totalUsedBytes)} / {formatBytes(usage.storage.quotaBytes)} ({usage.quota.pct.toFixed(1)}%)
              </span>
            </div>
            <div
              style={{
                height: 6,
                borderRadius: 3,
                background: "var(--bg-surface)",
                border: "1px solid var(--border)",
                overflow: "hidden",
                marginTop: 6,
              }}
            >
              <div
                style={{
                  height: "100%",
                  width: `${quotaPct}%`,
                  background: quotaBarColor(usage.quota.state),
                }}
              />
            </div>
            <div style={{ fontSize: 11, color: "var(--text-muted)", marginTop: 3 }}>
              {quotaStatusLabel(usage.quota.state)} · shared base image is never billed
            </div>
          </div>
        </section>
      )}

      {/* Error Banner */}
      {errorBanner && (
        <div
          role="alert"
          style={{
            display: "flex",
            alignItems: "center",
            gap: 8,
            padding: "10px 12px",
            marginBottom: 14,
            borderRadius: 6,
            border: "1px solid var(--error)",
            background: "rgba(248,81,73,0.1)",
            color: "var(--error)",
            fontSize: 12.5,
          }}
        >
          <AlertCircle size={15} strokeWidth={1.8} />
          <span style={{ flex: 1 }}>{errorBanner}</span>
          <button
            onClick={() => setErrorBanner(null)}
            style={{ background: "transparent", border: "none", color: "inherit", cursor: "pointer", display: "flex" }}
            aria-label="Dismiss error"
          >
            <X size={14} />
          </button>
        </div>
      )}

      {/* Dense Sandboxes Table */}
      <div
        style={{
          background: "var(--bg-panel)",
          border: "1px solid var(--border)",
          borderRadius: 8,
          overflow: "hidden",
        }}
      >
        {loading ? (
          <div style={{ padding: 24, color: "var(--text-muted)", fontSize: 13 }}>
            Loading sandboxes…
          </div>
        ) : sandboxes.length === 0 ? (
          <div style={{ textAlign: "center", padding: "64px 24px", color: "var(--text-muted)" }}>
            <Server size={28} strokeWidth={1.5} style={{ margin: "0 auto 10px", opacity: 0.6 }} />
            <div style={{ fontSize: 13.5, color: "var(--text-secondary)", marginBottom: 4 }}>
              No sandboxes yet
            </div>
            <p style={{ fontSize: 12.5, margin: 0 }}>
              Create a persistent Ubuntu sandbox with all developer toolchains unlocked.
            </p>
          </div>
        ) : (
          <table style={{ width: "100%", borderCollapse: "collapse", fontSize: 12.5 }}>
            <thead>
              <tr
                style={{
                  borderBottom: "1px solid var(--border)",
                  background: "var(--bg-surface)",
                  color: "var(--text-muted)",
                  fontSize: 11,
                  textTransform: "uppercase",
                  letterSpacing: 0.4,
                  textAlign: "left",
                }}
              >
                <th style={thStyle}>Name</th>
                <th style={thStyle}>State</th>
                <th style={thStyle}>User</th>
                <th style={thStyle}>Image / Toolchains</th>
                <th style={thStyle}>Last Activity</th>
                <th style={{ ...thStyle, textAlign: "right" }}>Actions</th>
              </tr>
            </thead>
            <tbody>
              {sandboxes.map((s) => {
                const isRunning = s.state === "running";
                const isBusy = busyId === s.id;
                return (
                  <tr
                    key={s.id}
                    style={{
                      borderBottom: "1px solid var(--border)",
                    }}
                  >
                    <td style={tdStyle}>
                      <Link
                        href={`/sandboxes/${s.id}`}
                        style={{
                          color: "var(--text-primary)",
                          textDecoration: "none",
                          fontWeight: 600,
                        }}
                      >
                        {s.name}
                      </Link>
                    </td>
                    <td style={tdStyle}>
                      <SandboxStateBadge state={s.state} />
                    </td>
                    <td style={{ ...tdStyle, fontFamily: "ui-monospace, monospace", color: "var(--text-secondary)" }}>
                      {s.username}
                    </td>
                    <td style={tdStyle}>
                      <div style={{ display: "flex", flexWrap: "wrap", gap: 4 }}>
                        <span style={chipStyle}>{s.image}</span>
                        {s.toolchains.map((tc) => (
                          <span key={tc} style={{ ...chipStyle, color: "var(--text-secondary)" }}>
                            {tc}
                          </span>
                        ))}
                      </div>
                    </td>
                    <td className="tabular-nums" style={{ ...tdStyle, color: "var(--text-secondary)" }}>
                      {formatRelativeTime(s.lastActivityAt)}
                    </td>
                    <td style={{ ...tdStyle, textAlign: "right" }}>
                      <div style={{ display: "inline-flex", alignItems: "center", gap: 6 }}>
                        <Link
                          href={`/sandboxes/${s.id}/ide`}
                          style={actionLinkStyle}
                          title="Open IDE"
                        >
                          <Code2 size={14} strokeWidth={1.6} />
                          IDE
                        </Link>
                        {isRunning ? (
                          <button
                            disabled={isBusy}
                            onClick={() => void handleAction(s, "stop")}
                            style={actionBtnStyle}
                            title="Stop sandbox"
                          >
                            <Square size={12} strokeWidth={1.8} />
                            Stop
                          </button>
                        ) : (
                          <button
                            disabled={isBusy}
                            onClick={() => void handleAction(s, "wake")}
                            style={{ ...actionBtnStyle, color: "var(--accent)", borderColor: "var(--accent)" }}
                            title="Wake and start sandbox"
                          >
                            <Play size={12} strokeWidth={1.8} />
                            Wake
                          </button>
                        )}
                        <button
                          disabled={isBusy || s.state === "cold"}
                          onClick={() => void handleAction(s, "evict")}
                          style={actionBtnStyle}
                          title="Evict to cold storage (Home synced to Drive)"
                        >
                          <Archive size={12} strokeWidth={1.7} />
                          Evict
                        </button>
                        <button
                          disabled={isBusy}
                          onClick={() => {
                            setDeleteConfirm("");
                            setDeleteTarget(s);
                          }}
                          style={{ ...iconBtnStyle, color: "var(--text-muted)" }}
                          title="Delete sandbox"
                          aria-label={`Delete ${s.name}`}
                        >
                          <Trash2 size={14} strokeWidth={1.6} />
                        </button>
                      </div>
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        )}
      </div>

      {/* Create Sandbox Modal */}
      {showCreate && (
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
          onClick={() => setShowCreate(false)}
        >
          <div
            role="dialog"
            aria-label="Create sandbox"
            onClick={(e) => e.stopPropagation()}
            style={{
              width: "100%",
              maxWidth: 460,
              background: "var(--bg-panel)",
              border: "1px solid var(--border)",
              borderRadius: 10,
              padding: 20,
            }}
          >
            <div style={{ display: "flex", alignItems: "center", marginBottom: 14 }}>
              <h2 style={{ fontSize: 15, fontWeight: 600, margin: 0 }}>Create sandbox</h2>
              <div style={{ flex: 1 }} />
              <button onClick={() => setShowCreate(false)} style={iconBtnStyle} aria-label="Close">
                <X size={14} />
              </button>
            </div>

            {createError && (
              <div
                role="alert"
                style={{
                  display: "flex",
                  gap: 8,
                  padding: "8px 10px",
                  marginBottom: 12,
                  borderRadius: 6,
                  border: "1px solid var(--error)",
                  background: "rgba(248,81,73,0.1)",
                  color: "var(--error)",
                  fontSize: 12,
                }}
              >
                <ShieldAlert size={15} strokeWidth={1.8} style={{ flexShrink: 0, marginTop: 1 }} />
                <span>{createError}</span>
              </div>
            )}

            <label style={fieldLabelStyle} htmlFor="sbx-name">
              Sandbox name
            </label>
            <input
              id="sbx-name"
              autoFocus
              value={name}
              onChange={(e) => setName(e.target.value)}
              placeholder="dev-api"
              style={inputStyle}
            />

            <div style={{ display: "flex", gap: 6, marginBottom: 10 }}>
              <button
                type="button"
                onClick={() => setSourceMode("base")}
                style={{
                  flex: 1,
                  padding: "6px 10px",
                  borderRadius: 6,
                  border: `1px solid ${sourceMode === "base" ? "var(--accent)" : "var(--border)"}`,
                  background: sourceMode === "base" ? "rgba(59,130,246,0.14)" : "var(--bg-surface)",
                  color: sourceMode === "base" ? "var(--text-primary)" : "var(--text-secondary)",
                  fontSize: 12,
                  fontWeight: sourceMode === "base" ? 600 : 400,
                  cursor: "pointer",
                }}
              >
                Base OS Image
              </button>
              <button
                type="button"
                onClick={() => {
                  setSourceMode("template");
                  if (!selectedTemplateVersionId) {
                    const firstVer = templates.flatMap((t) => t.versions)[0];
                    if (firstVer) setSelectedTemplateVersionId(firstVer.id);
                  }
                }}
                style={{
                  flex: 1,
                  padding: "6px 10px",
                  borderRadius: 6,
                  border: `1px solid ${sourceMode === "template" ? "var(--accent)" : "var(--border)"}`,
                  background: sourceMode === "template" ? "rgba(59,130,246,0.14)" : "var(--bg-surface)",
                  color: sourceMode === "template" ? "var(--text-primary)" : "var(--text-secondary)",
                  fontSize: 12,
                  fontWeight: sourceMode === "template" ? 600 : 400,
                  cursor: "pointer",
                }}
              >
                Template ({templates.length})
              </button>
            </div>

            {sourceMode === "base" ? (
              <>
                <label style={fieldLabelStyle} htmlFor="sbx-image">
                  Base image
                </label>
                <input
                  id="sbx-image"
                  value={image}
                  onChange={(e) => setImage(e.target.value)}
                  style={inputStyle}
                />
              </>
            ) : (
              (() => {
                const globalTemplates = templates.filter((t) => t.visibility === "GLOBAL");
                const privateTemplates = templates.filter((t) => t.visibility === "PRIVATE");
                const selectedTemplate = templates.find((t) =>
                  t.versions.some((v) => v.id === selectedTemplateVersionId),
                );
                const selectedVer = selectedTemplate?.versions.find(
                  (v) => v.id === selectedTemplateVersionId,
                );
                return (
                  <div style={{ marginBottom: 12 }}>
                    <label style={fieldLabelStyle} htmlFor="sbx-template-version">
                      Template &amp; version
                    </label>
                    <select
                      id="sbx-template-version"
                      value={selectedTemplateVersionId}
                      onChange={(e) => setSelectedTemplateVersionId(e.target.value)}
                      style={{ ...inputStyle, marginBottom: 6 }}
                    >
                      {templates.length === 0 ? (
                        <option value="">No published templates available</option>
                      ) : (
                        <>
                          {globalTemplates.length > 0 && (
                            <optgroup label="Official / Global Templates">
                              {globalTemplates.flatMap((t) =>
                                t.versions.map((v) => (
                                  <option key={v.id} value={v.id}>
                                    {t.name} · {v.version} ({formatBytes(v.sizeBytes)})
                                  </option>
                                )),
                              )}
                            </optgroup>
                          )}
                          {privateTemplates.length > 0 && (
                            <optgroup label="My Private Templates">
                              {privateTemplates.flatMap((t) =>
                                t.versions.map((v) => (
                                  <option key={v.id} value={v.id}>
                                    {t.name} · {v.version} ({formatBytes(v.sizeBytes)})
                                  </option>
                                )),
                              )}
                            </optgroup>
                          )}
                        </>
                      )}
                    </select>
                    {selectedTemplate?.description && (
                      <div style={{ fontSize: 11.5, color: "var(--text-secondary)", marginBottom: 4 }}>
                        {selectedTemplate.description}
                      </div>
                    )}
                    {selectedVer && (
                      <div style={{ fontSize: 11, color: "var(--text-muted)" }}>
                        Base image size ({formatBytes(selectedVer.sizeBytes)}) counts as{" "}
                        <span className="mono">sharedBaseBytes</span> — not billed to your personal quota.
                      </div>
                    )}
                  </div>
                );
              })()
            )}

            <div style={{ fontSize: 12, color: "var(--text-secondary)", marginBottom: 6 }}>
              Toolchains <span style={{ color: "var(--text-muted)" }}>(all unlocked on every plan)</span>
            </div>
            <div style={{ display: "grid", gridTemplateColumns: "repeat(3, 1fr)", gap: 6, marginBottom: 18 }}>
              {ALL_TOOLCHAINS.map((tc) => {
                const selected = toolchains.includes(tc.id);
                return (
                  <button
                    key={tc.id}
                    type="button"
                    onClick={() => toggleToolchain(tc.id)}
                    style={{
                      padding: "7px 8px",
                      borderRadius: 6,
                      border: `1px solid ${selected ? "var(--accent)" : "var(--border)"}`,
                      background: selected ? "rgba(59,130,246,0.14)" : "var(--bg-surface)",
                      color: selected ? "var(--text-primary)" : "var(--text-secondary)",
                      fontSize: 12,
                      fontWeight: selected ? 600 : 400,
                      cursor: "pointer",
                      textAlign: "left",
                    }}
                  >
                    {tc.label}
                  </button>
                );
              })}
            </div>

            <div style={{ display: "flex", justifyContent: "flex-end", gap: 8 }}>
              <button onClick={() => setShowCreate(false)} style={secondaryBtnStyle}>
                Cancel
              </button>
              <button
                onClick={() => void handleCreate()}
                disabled={creating || !name.trim()}
                style={{ ...primaryBtnStyle, opacity: creating || !name.trim() ? 0.6 : 1 }}
              >
                {creating ? "Creating…" : "Create sandbox"}
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Typed Delete Confirmation Modal */}
      {deleteTarget && (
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
          onClick={() => setDeleteTarget(null)}
        >
          <div
            role="dialog"
            aria-label="Delete sandbox"
            onClick={(e) => e.stopPropagation()}
            style={{
              width: "100%",
              maxWidth: 420,
              background: "var(--bg-panel)",
              border: "1px solid var(--border)",
              borderRadius: 10,
              padding: 20,
            }}
          >
            <h2 style={{ fontSize: 15, fontWeight: 600, margin: "0 0 8px", color: "var(--error)" }}>
              Delete sandbox
            </h2>
            <p style={{ fontSize: 12.5, color: "var(--text-secondary)", margin: "0 0 12px" }}>
              Type <strong>{deleteTarget.name}</strong> to permanently delete this sandbox.
            </p>
            <input
              autoFocus
              value={deleteConfirm}
              onChange={(e) => setDeleteConfirm(e.target.value)}
              placeholder={deleteTarget.name}
              style={inputStyle}
            />
            <div style={{ display: "flex", justifyContent: "flex-end", gap: 8 }}>
              <button onClick={() => setDeleteTarget(null)} style={secondaryBtnStyle}>
                Cancel
              </button>
              <button
                disabled={deleting || deleteConfirm.trim() !== deleteTarget.name}
                onClick={() => void handleDelete()}
                style={{
                  ...primaryBtnStyle,
                  background: "var(--error)",
                  opacity: deleting || deleteConfirm.trim() !== deleteTarget.name ? 0.5 : 1,
                }}
              >
                {deleting ? "Deleting…" : "Delete"}
              </button>
            </div>
          </div>
        </div>
      )}

      {capacityState && (
        <CapacityExceededModal
          title={capacityState.title}
          message={capacityState.message}
          candidates={capacityState.candidates}
          retryAfterSeconds={capacityState.retryAfterSeconds}
          onStopAndRetry={async (candidateId) => {
            await hearthApi.lifecycle(candidateId, "stop");
            const retryTarget = capacityState.targetId;
            const retryAction = capacityState.action;
            setCapacityState(null);
            await hearthApi.lifecycle(retryTarget, retryAction);
            await loadAll();
          }}
          onClose={() => setCapacityState(null)}
        />
      )}
    </SandboxShell>
  );
}

const metricLabelStyle: React.CSSProperties = {
  fontSize: 11,
  color: "var(--text-muted)",
  textTransform: "uppercase",
  letterSpacing: 0.4,
  fontWeight: 500,
};

const thStyle: React.CSSProperties = {
  padding: "9px 12px",
  fontWeight: 500,
};

const tdStyle: React.CSSProperties = {
  padding: "10px 12px",
  verticalAlign: "middle",
};

const chipStyle: React.CSSProperties = {
  fontSize: 11,
  padding: "1px 6px",
  borderRadius: 4,
  border: "1px solid var(--border)",
  background: "var(--bg-surface)",
  color: "var(--text-primary)",
  fontFamily: "ui-monospace, monospace",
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

const secondaryBtnStyle: React.CSSProperties = {
  padding: "7px 14px",
  borderRadius: 6,
  border: "1px solid var(--border)",
  background: "var(--bg-surface)",
  color: "var(--text-primary)",
  cursor: "pointer",
  fontSize: 12.5,
};

const actionBtnStyle: React.CSSProperties = {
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

const actionLinkStyle: React.CSSProperties = {
  ...actionBtnStyle,
  textDecoration: "none",
};

const fieldLabelStyle: React.CSSProperties = {
  display: "block",
  fontSize: 12,
  color: "var(--text-secondary)",
  marginBottom: 4,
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
