"use client";

import Link from "next/link";
import { useParams } from "next/navigation";
import { useCallback, useEffect, useState } from "react";
import {
  AlertCircle,
  AlertTriangle,
  Archive,
  ArrowLeft,
  Code2,
  Cpu,
  Download,
  HardDrive,
  MemoryStick,
  Pause,
  Play,
  RefreshCw,
  RotateCcw,
  ShieldAlert,
  Square,
} from "lucide-react";
import { SandboxShell, iconBtnStyle } from "@/components/SandboxShell";
import { SandboxStateBadge } from "@/components/SandboxStateBadge";
import { SandboxCheckpointsPanel } from "@/components/SandboxCheckpointsPanel";
import { SandboxPortsPanel } from "@/components/SandboxPortsPanel";
import { Sparkline } from "@/components/Sparkline";
import { CapacityExceededModal, type StopCandidate } from "@/components/CapacityExceededModal";
import { ApiError } from "@/lib/api-client";
import {
  formatBytes,
  formatRelativeTime,
  hearthApi,
  type OOMEvent,
  type PublishedTemplateItem,
  type QuotaAlertItem,
  type SandboxLifecycleAction,
  type SandboxStatsSample,
  type SandboxSummary,
  type SandboxUsageBreakdown,
} from "@/lib/hearth-api";

const MAX_SAMPLES = 30;
const POLL_MS = 4_000;

export default function SandboxDetailPage() {
  const params = useParams<{ sandboxId: string }>();
  const sandboxId = params?.sandboxId ?? "";

  const [sandbox, setSandbox] = useState<SandboxSummary | null>(null);
  const [samples, setSamples] = useState<SandboxStatsSample[]>([]);
  const [usage, setUsage] = useState<SandboxUsageBreakdown | null>(null);
  const [oomEvents, setOomEvents] = useState<OOMEvent[]>([]);
  const [quotaAlerts, setQuotaAlerts] = useState<QuotaAlertItem[]>([]);
  const [templates, setTemplates] = useState<PublishedTemplateItem[]>([]);
  const [loading, setLoading] = useState(true);
  const [busyAction, setBusyAction] = useState<string | null>(null);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);
  const [capacityModal, setCapacityModal] = useState<{
    action: SandboxLifecycleAction["action"];
    title: string;
    message: string;
    candidates: StopCandidate[];
    retryAfterSeconds?: number | undefined;
  } | null>(null);

  const loadCore = useCallback(async () => {
    if (!sandboxId) return;
    try {
      const [sbxRes, usageRes, oomRes, alertsRes, tplRes] = await Promise.all([
        hearthApi.getSandbox(sandboxId),
        hearthApi.getSandboxUsage(sandboxId).catch(() => null),
        hearthApi.getSandboxOom(sandboxId).catch(() => ({ sandbox_id: sandboxId, events: [] })),
        hearthApi.listQuotaAlerts().catch(() => ({ alerts: [] })),
        hearthApi.listPublishedTemplates().catch(() => ({ templates: [] })),
      ]);
      setSandbox(sbxRes.sandbox);
      setTemplates(tplRes.templates);
      if (usageRes) setUsage(usageRes);
      setOomEvents(oomRes.events);
      setQuotaAlerts(alertsRes.alerts.filter((a) => !a.acknowledgedAt));
      setErrorMsg(null);
    } catch (err) {
      setErrorMsg(err instanceof Error ? err.message : "Failed to load sandbox");
    } finally {
      setLoading(false);
    }
  }, [sandboxId]);

  const pollStats = useCallback(async () => {
    if (!sandboxId) return;
    try {
      const res = await hearthApi.getSandboxStats(sandboxId, false);
      const latest = res.latest;
      if (latest) {
        setSamples((prev) => {
          const next = [...prev, latest];
          return next.length > MAX_SAMPLES ? next.slice(next.length - MAX_SAMPLES) : next;
        });
      }
    } catch {
      // Gracefully keep previous samples when sandbox is stopped/unreachable.
    }
  }, [sandboxId]);

  useEffect(() => {
    void loadCore();
  }, [loadCore]);

  useEffect(() => {
    if (!sandbox || sandbox.state !== "running") return;
    void pollStats();
    const timer = setInterval(() => {
      void pollStats();
    }, POLL_MS);
    return () => clearInterval(timer);
  }, [sandbox, pollStats]);

  async function runAction(action: SandboxLifecycleAction["action"]) {
    if (!sandbox) return;
    setBusyAction(action);
    setErrorMsg(null);
    try {
      const res = await hearthApi.lifecycle(sandbox.id, action);
      setSandbox(res.sandbox);
      await loadCore();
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
        setCapacityModal({
          action,
          title: err.code === "plan_limit_exceeded" ? "Running sandbox limit reached" : "Host capacity exceeded",
          message: err.message,
          candidates: rawList
            .filter((c): c is { id: string; name?: string; state?: string } => typeof c.id === "string")
            .map((c) => ({ id: c.id, name: c.name ?? c.id, state: c.state ?? "running" })),
          retryAfterSeconds: details?.retry_after,
        });
      } else {
        setErrorMsg(err instanceof Error ? `${action} failed: ${err.message}` : "Action failed");
      }
    } finally {
      setBusyAction(null);
    }
  }

  const latest = samples.at(-1) ?? null;
  const cpuValues = samples.map((s) => s.cpu_percent);
  const ramPctValues = samples.map((s) =>
    s.mem_limit_bytes > 0 ? (s.mem_current_bytes / s.mem_limit_bytes) * 100 : 0,
  );
  const totalBillable = usage?.totalBillableBytes ?? 0;
  const resolvedTemplate = sandbox
    ? templates
        .flatMap((t) =>
          t.versions.map((v) => ({
            name: t.name,
            version: v.version,
            ref: v.strataImageRef,
          })),
        )
        .find((item) => item.ref === sandbox.image) ?? null
    : null;

  return (
    <SandboxShell>
      {/* Back breadcrumb */}
      <div style={{ marginBottom: 14 }}>
        <Link
          href="/sandboxes"
          style={{
            display: "inline-flex",
            alignItems: "center",
            gap: 6,
            color: "var(--text-secondary)",
            textDecoration: "none",
            fontSize: 12.5,
          }}
        >
          <ArrowLeft size={14} strokeWidth={1.6} />
          Back to Sandboxes
        </Link>
      </div>

      {errorMsg && (
        <div role="alert" style={errorBannerStyle}>
          <AlertCircle size={15} strokeWidth={1.8} />
          <span>{errorMsg}</span>
        </div>
      )}

      {loading || !sandbox ? (
        <div style={{ padding: 24, color: "var(--text-muted)" }}>
          {loading ? "Loading sandbox details…" : "Sandbox not found."}
        </div>
      ) : (
        <>
          {/* Header & lifecycle controls */}
          <section
            style={{
              display: "flex",
              flexWrap: "wrap",
              alignItems: "center",
              gap: 12,
              padding: "16px 18px",
              marginBottom: 16,
              background: "var(--bg-panel)",
              border: "1px solid var(--border)",
              borderRadius: 8,
            }}
          >
            <div style={{ flex: 1, minWidth: 220 }}>
              <div style={{ display: "flex", alignItems: "center", gap: 10 }}>
                <h1 style={{ fontSize: 18, fontWeight: 600, margin: 0 }}>{sandbox.name}</h1>
                <SandboxStateBadge state={sandbox.state} />
              </div>
              <div
                style={{
                  marginTop: 6,
                  display: "flex",
                  flexWrap: "wrap",
                  gap: 10,
                  fontSize: 12,
                  color: "var(--text-secondary)",
                }}
              >
                <span className="mono">{sandbox.username}</span>
                <span>{sandbox.image}</span>
                {resolvedTemplate && (
                  <span style={chipStyle} title={`Template ref: ${resolvedTemplate.ref}`}>
                    {resolvedTemplate.name} · {resolvedTemplate.version}
                  </span>
                )}
                {sandbox.toolchains.map((tc) => (
                  <span key={tc} style={chipStyle}>
                    {tc}
                  </span>
                ))}
                <span className="tabular-nums">
                  Active {formatRelativeTime(sandbox.lastActivityAt)}
                </span>
              </div>
            </div>

            <div style={{ display: "flex", flexWrap: "wrap", alignItems: "center", gap: 6 }}>
              <Link href={`/sandboxes/${sandbox.id}/ide`} style={primaryLinkStyle}>
                <Code2 size={14} strokeWidth={1.8} />
                Open in IDE
              </Link>
              <button disabled={busyAction !== null} onClick={() => void runAction("wake")} style={ctrlBtnStyle}>
                <Play size={13} strokeWidth={1.8} />
                Wake
              </button>
              <button disabled={busyAction !== null} onClick={() => void runAction("start")} style={ctrlBtnStyle}>
                <Play size={13} strokeWidth={1.6} />
                Start
              </button>
              <button disabled={busyAction !== null} onClick={() => void runAction("stop")} style={ctrlBtnStyle}>
                <Square size={12} strokeWidth={1.8} />
                Stop
              </button>
              <button disabled={busyAction !== null} onClick={() => void runAction("restart")} style={ctrlBtnStyle}>
                <RotateCcw size={13} strokeWidth={1.6} />
                Restart
              </button>
              <button disabled={busyAction !== null} onClick={() => void runAction("pause")} style={ctrlBtnStyle}>
                <Pause size={13} strokeWidth={1.6} />
                Pause
              </button>
              <button disabled={busyAction !== null} onClick={() => void runAction("resume")} style={ctrlBtnStyle}>
                <Play size={13} strokeWidth={1.6} />
                Resume
              </button>
              <button disabled={busyAction !== null} onClick={() => void runAction("evict")} style={ctrlBtnStyle}>
                <Archive size={13} strokeWidth={1.6} />
                Evict
              </button>
              <button disabled={busyAction !== null} onClick={() => void runAction("hydrate")} style={ctrlBtnStyle}>
                <Download size={13} strokeWidth={1.6} />
                Hydrate
              </button>
              <button onClick={() => void loadCore()} style={iconBtnStyle} title="Refresh">
                <RefreshCw size={14} strokeWidth={1.6} />
              </button>
            </div>
          </section>

          {/* Live CPU & RAM Sparklines */}
          <section
            style={{
              display: "grid",
              gridTemplateColumns: "repeat(auto-fit, minmax(300px, 1fr))",
              gap: 14,
              marginBottom: 16,
            }}
          >
            <div style={cardStyle}>
              <div style={cardHeaderStyle}>
                <span style={{ display: "inline-flex", alignItems: "center", gap: 6, fontWeight: 600 }}>
                  <Cpu size={15} strokeWidth={1.6} style={{ color: "var(--accent)" }} />
                  CPU Utilization
                </span>
                <span className="tabular-nums" style={{ fontSize: 13, fontWeight: 600 }}>
                  {latest ? `${latest.cpu_percent.toFixed(1)}%` : "—"}
                </span>
              </div>
              <Sparkline values={cpuValues} max={100} label="CPU utilization sparkline" />
              <div style={cardFooterStyle} className="tabular-nums">
                <span>{sandbox.state === "running" ? `Polling every ${POLL_MS / 1000}s` : `Sandbox is ${sandbox.state}`}</span>
                <span>{latest ? `PIDs: ${latest.pids_current}` : ""}</span>
              </div>
            </div>

            <div style={cardStyle}>
              <div style={cardHeaderStyle}>
                <span style={{ display: "inline-flex", alignItems: "center", gap: 6, fontWeight: 600 }}>
                  <MemoryStick size={15} strokeWidth={1.6} style={{ color: "var(--success)" }} />
                  Memory Usage
                </span>
                <span className="tabular-nums" style={{ fontSize: 13, fontWeight: 600 }}>
                  {latest
                    ? `${formatBytes(latest.mem_current_bytes)} / ${formatBytes(latest.mem_limit_bytes)}`
                    : "—"}
                </span>
              </div>
              <Sparkline
                values={ramPctValues}
                max={100}
                color="var(--success)"
                label="Memory usage sparkline"
              />
              <div style={cardFooterStyle} className="tabular-nums">
                <span>{latest ? `Peak: ${formatBytes(latest.mem_peak_bytes)}` : `Sandbox is ${sandbox.state}`}</span>
                <span>{latest ? `Uptime: ${Math.floor(latest.uptime_s)}s` : ""}</span>
              </div>
            </div>
          </section>

          {/* Storage Breakdown Card */}
          <section style={{ ...cardStyle, marginBottom: 16 }}>
            <div style={cardHeaderStyle}>
              <span style={{ display: "inline-flex", alignItems: "center", gap: 6, fontWeight: 600 }}>
                <HardDrive size={15} strokeWidth={1.6} style={{ color: "var(--accent)" }} />
                Storage Breakdown
              </span>
              <span className="tabular-nums" style={{ fontSize: 13, fontWeight: 600 }}>
                {usage ? `${formatBytes(totalBillable)} billable` : "—"}
              </span>
            </div>

            {usage ? (
              <>
                <div
                  style={{
                    height: 10,
                    borderRadius: 5,
                    background: "var(--bg-surface)",
                    border: "1px solid var(--border)",
                    display: "flex",
                    overflow: "hidden",
                    marginBottom: 12,
                  }}
                >
                  {totalBillable > 0 && (
                    <>
                      <div
                        style={{
                          width: `${(usage.homeBytes / totalBillable) * 100}%`,
                          background: "var(--accent)",
                        }}
                        title={`Home: ${formatBytes(usage.homeBytes)}`}
                      />
                      <div
                        style={{
                          width: `${(usage.systemDiffBytes / totalBillable) * 100}%`,
                          background: "var(--warning)",
                        }}
                        title={`System Diff: ${formatBytes(usage.systemDiffBytes)}`}
                      />
                      <div
                        style={{
                          width: `${(usage.checkpointsUniqueBytes / totalBillable) * 100}%`,
                          background: "var(--success)",
                        }}
                        title={`Checkpoints (Unique): ${formatBytes(usage.checkpointsUniqueBytes)}`}
                      />
                    </>
                  )}
                </div>

                <div
                  style={{
                    display: "grid",
                    gridTemplateColumns: "repeat(auto-fit, minmax(170px, 1fr))",
                    gap: 10,
                  }}
                >
                  <StorageMetric label="Home" value={formatBytes(usage.homeBytes)} color="var(--accent)" note="Synced with Drive" />
                  <StorageMetric label="System Diff" value={formatBytes(usage.systemDiffBytes)} color="var(--warning)" note="Counted toward quota" />
                  <StorageMetric label="Checkpoints (Unique)" value={formatBytes(usage.checkpointsUniqueBytes)} color="var(--success)" note="Deduplicated blocks" />
                  <StorageMetric label="Shared Base" value={formatBytes(usage.sharedBaseBytes)} color="var(--text-muted)" note="Informational (not billed)" />
                </div>
              </>
            ) : (
              <div style={{ fontSize: 12.5, color: "var(--text-muted)" }}>
                Storage breakdown unavailable while sandbox engine is offline.
              </div>
            )}
          </section>

          {/* OOM & Quota Alerts Panel */}
          <section style={cardStyle}>
            <div style={cardHeaderStyle}>
              <span style={{ display: "inline-flex", alignItems: "center", gap: 6, fontWeight: 600 }}>
                <ShieldAlert size={15} strokeWidth={1.6} style={{ color: "var(--warning)" }} />
                OOM & Quota Alerts
              </span>
              <span className="tabular-nums" style={{ fontSize: 12, color: "var(--text-muted)" }}>
                {oomEvents.length} OOM · {quotaAlerts.length} active quota alerts
              </span>
            </div>

            {quotaAlerts.length > 0 && (
              <div style={{ display: "grid", gap: 6, marginBottom: 12 }}>
                {quotaAlerts.map((a) => (
                  <div
                    key={a.id}
                    style={{
                      display: "flex",
                      alignItems: "center",
                      gap: 8,
                      padding: "8px 10px",
                      borderRadius: 6,
                      border: `1px solid ${a.thresholdPct >= 100 ? "var(--error)" : "var(--warning)"}`,
                      background: "var(--bg-surface)",
                      fontSize: 12,
                    }}
                  >
                    <AlertTriangle
                      size={14}
                      strokeWidth={1.8}
                      style={{ color: a.thresholdPct >= 100 ? "var(--error)" : "var(--warning)" }}
                    />
                    <span className="tabular-nums">
                      Storage crossed <strong>{a.thresholdPct}%</strong> ({formatBytes(Number(a.usedBytes))} / {formatBytes(Number(a.quotaBytes))})
                    </span>
                  </div>
                ))}
              </div>
            )}

            {oomEvents.length === 0 ? (
              <div style={{ fontSize: 12.5, color: "var(--text-muted)" }}>
                No out-of-memory events recorded for this sandbox.
              </div>
            ) : (
              <table style={{ width: "100%", borderCollapse: "collapse", fontSize: 12 }}>
                <thead>
                  <tr style={{ borderBottom: "1px solid var(--border)", color: "var(--text-muted)", textAlign: "left" }}>
                    <th style={{ padding: "6px 8px" }}>Occurred</th>
                    <th style={{ padding: "6px 8px" }}>Peak / Limit</th>
                    <th style={{ padding: "6px 8px" }}>Kills</th>
                    <th style={{ padding: "6px 8px" }}>Action Taken</th>
                  </tr>
                </thead>
                <tbody>
                  {oomEvents.map((ev) => (
                    <tr key={ev.id} style={{ borderBottom: "1px solid var(--border)" }}>
                      <td style={{ padding: "7px 8px" }} className="tabular-nums">
                        {new Date(ev.occurred_at).toLocaleString()}
                      </td>
                      <td style={{ padding: "7px 8px" }} className="tabular-nums">
                        {formatBytes(ev.mem_peak_bytes)} / {formatBytes(ev.mem_limit_bytes)}
                      </td>
                      <td style={{ padding: "7px 8px" }} className="tabular-nums">
                        {ev.oom_kill_count}
                      </td>
                      <td style={{ padding: "7px 8px" }}>{ev.action_taken}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            )}
          </section>

          <SandboxPortsPanel sandboxId={sandbox.id} />
          <SandboxCheckpointsPanel sandboxId={sandbox.id} />
        </>
      )}

      {capacityModal && sandbox && (
        <CapacityExceededModal
          title={capacityModal.title}
          message={capacityModal.message}
          candidates={capacityModal.candidates}
          retryAfterSeconds={capacityModal.retryAfterSeconds}
          onStopAndRetry={async (candidateId) => {
            await hearthApi.lifecycle(candidateId, "stop");
            const retryAction = capacityModal.action;
            setCapacityModal(null);
            await runAction(retryAction);
          }}
          onClose={() => setCapacityModal(null)}
        />
      )}
    </SandboxShell>
  );
}

function StorageMetric({
  label,
  value,
  color,
  note,
}: {
  label: string;
  value: string;
  color: string;
  note: string;
}) {
  return (
    <div
      style={{
        padding: "10px 12px",
        borderRadius: 6,
        border: "1px solid var(--border)",
        background: "var(--bg-surface)",
      }}
    >
      <div style={{ display: "flex", alignItems: "center", gap: 6, fontSize: 11.5, color: "var(--text-secondary)" }}>
        <span style={{ width: 8, height: 8, borderRadius: 2, background: color, display: "inline-block" }} />
        {label}
      </div>
      <div className="tabular-nums" style={{ fontSize: 15, fontWeight: 600, marginTop: 4 }}>
        {value}
      </div>
      <div style={{ fontSize: 11, color: "var(--text-muted)", marginTop: 2 }}>{note}</div>
    </div>
  );
}

const cardStyle: React.CSSProperties = {
  padding: "14px 16px",
  borderRadius: 8,
  background: "var(--bg-panel)",
  border: "1px solid var(--border)",
};

const cardHeaderStyle: React.CSSProperties = {
  display: "flex",
  alignItems: "center",
  justifyContent: "space-between",
  gap: 8,
  marginBottom: 10,
  fontSize: 13,
};

const cardFooterStyle: React.CSSProperties = {
  display: "flex",
  justifyContent: "space-between",
  marginTop: 8,
  fontSize: 11.5,
  color: "var(--text-muted)",
};

const chipStyle: React.CSSProperties = {
  fontSize: 11,
  padding: "1px 6px",
  borderRadius: 4,
  border: "1px solid var(--border)",
  background: "var(--bg-surface)",
  fontFamily: "ui-monospace, monospace",
};

const primaryLinkStyle: React.CSSProperties = {
  display: "inline-flex",
  alignItems: "center",
  gap: 6,
  padding: "6px 12px",
  borderRadius: 6,
  background: "var(--accent)",
  color: "#fff",
  textDecoration: "none",
  fontSize: 12.5,
  fontWeight: 600,
};

const ctrlBtnStyle: React.CSSProperties = {
  display: "inline-flex",
  alignItems: "center",
  gap: 5,
  padding: "5px 10px",
  borderRadius: 6,
  border: "1px solid var(--border)",
  background: "var(--bg-surface)",
  color: "var(--text-primary)",
  cursor: "pointer",
  fontSize: 12,
  fontWeight: 500,
};

const errorBannerStyle: React.CSSProperties = {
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
};
