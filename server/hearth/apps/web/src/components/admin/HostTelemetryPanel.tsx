"use client";

import { Activity, Cpu, Database, HardDrive, MemoryStick, Pause, Play } from "lucide-react";
import { Sparkline } from "@/components/Sparkline";
import type { SystemTelemetryResponse } from "@/lib/admin-api";
import { formatBytes } from "@/lib/hearth-api";

function barColor(pct: number): string {
  if (pct >= 95) return "var(--error)";
  if (pct >= 80) return "var(--warning)";
  return "var(--accent)";
}

function formatUptime(seconds: number): string {
  const h = Math.floor(seconds / 3600);
  const m = Math.floor((seconds % 3600) / 60);
  const s = seconds % 60;
  if (h > 0) return `${h}h ${m}m`;
  if (m > 0) return `${m}m ${s}s`;
  return `${s}s`;
}

export function HostTelemetryPanel({
  telemetry,
  cpuHistory,
  ramHistory,
  pollingPaused,
  onTogglePolling,
}: {
  telemetry: SystemTelemetryResponse | null;
  cpuHistory: number[];
  ramHistory: number[];
  pollingPaused: boolean;
  onTogglePolling: () => void;
}) {
  const host = telemetry?.host;
  const db = telemetry?.database;
  const redis = telemetry?.redis;

  return (
    <section
      aria-label="Host telemetry"
      style={{
        background: "var(--bg-panel)",
        border: "1px solid var(--border)",
        borderRadius: 8,
        padding: 16,
      }}
    >
      <div
        style={{
          display: "flex",
          alignItems: "center",
          justifyContent: "space-between",
          gap: 12,
          marginBottom: 14,
          flexWrap: "wrap",
        }}
      >
        <div style={{ display: "flex", alignItems: "center", gap: 8 }}>
          <Activity size={15} strokeWidth={1.6} style={{ color: "var(--accent)" }} />
          <h2 style={{ fontSize: 13.5, fontWeight: 600, margin: 0 }}>Host Telemetry</h2>
          {host && (
            <span
              className="tabular-nums"
              style={{ fontSize: 11.5, color: "var(--text-muted)", fontFamily: "ui-monospace, monospace" }}
            >
              {host.hostname} · {host.platform}/{host.arch} · up {formatUptime(host.process.uptimeSeconds)}
            </span>
          )}
        </div>
        <button
          type="button"
          onClick={onTogglePolling}
          aria-label={pollingPaused ? "Resume auto-refresh" : "Pause auto-refresh"}
          style={{
            display: "inline-flex",
            alignItems: "center",
            gap: 5,
            padding: "4px 10px",
            borderRadius: 5,
            border: pollingPaused ? "1px solid var(--warning)" : "1px solid var(--border)",
            background: "var(--bg-surface)",
            color: pollingPaused ? "var(--warning)" : "var(--text-secondary)",
            fontSize: 11.5,
            fontWeight: 500,
            cursor: "pointer",
          }}
        >
          {pollingPaused ? <Play size={12} strokeWidth={1.7} /> : <Pause size={12} strokeWidth={1.7} />}
          {pollingPaused ? "Resume (5s)" : "Live (5s)"}
        </button>
      </div>

      {!host ? (
        <div style={{ fontSize: 12.5, color: "var(--text-muted)", padding: "16px 0" }}>
          Waiting for host telemetry…
        </div>
      ) : (
        <div style={{ display: "grid", gridTemplateColumns: "repeat(auto-fit, minmax(280px, 1fr))", gap: 14 }}>
          {/* CPU card */}
          <div
            style={{
              background: "var(--bg-surface)",
              border: "1px solid var(--border)",
              borderRadius: 6,
              padding: 12,
            }}
          >
            <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center", marginBottom: 8 }}>
              <span style={{ display: "inline-flex", alignItems: "center", gap: 6, fontSize: 12, color: "var(--text-secondary)", fontWeight: 500 }}>
                <Cpu size={14} strokeWidth={1.6} /> CPU ({host.cpu.cores} cores)
              </span>
              <span
                className="tabular-nums"
                data-testid="host-cpu-pct"
                style={{ fontSize: 15, fontWeight: 700, color: "var(--text-primary)" }}
              >
                {host.cpu.usagePct.toFixed(1)}%
              </span>
            </div>
            <Sparkline
              values={cpuHistory}
              max={100}
              color={barColor(host.cpu.usagePct)}
              height={46}
              label="Host CPU usage history"
            />
            <div
              className="tabular-nums"
              style={{
                display: "flex",
                justifyContent: "space-between",
                marginTop: 8,
                fontSize: 11.5,
                color: "var(--text-muted)",
              }}
            >
              <span>Load avg (1m / 5m / 15m)</span>
              <span style={{ color: "var(--text-secondary)", fontFamily: "ui-monospace, monospace" }}>
                {host.cpu.loadAvg.m1.toFixed(2)} / {host.cpu.loadAvg.m5.toFixed(2)} / {host.cpu.loadAvg.m15.toFixed(2)}
              </span>
            </div>
          </div>

          {/* RAM card */}
          <div
            style={{
              background: "var(--bg-surface)",
              border: "1px solid var(--border)",
              borderRadius: 6,
              padding: 12,
            }}
          >
            <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center", marginBottom: 8 }}>
              <span style={{ display: "inline-flex", alignItems: "center", gap: 6, fontSize: 12, color: "var(--text-secondary)", fontWeight: 500 }}>
                <MemoryStick size={14} strokeWidth={1.6} /> RAM
              </span>
              <span
                className="tabular-nums"
                data-testid="host-ram-pct"
                style={{ fontSize: 15, fontWeight: 700, color: "var(--text-primary)" }}
              >
                {host.memory.usedPct.toFixed(1)}%
              </span>
            </div>
            <div
              style={{
                height: 6,
                borderRadius: 3,
                background: "var(--bg-panel)",
                border: "1px solid var(--border)",
                overflow: "hidden",
                marginBottom: 8,
              }}
            >
              <div
                style={{
                  width: `${Math.min(100, Math.max(0, host.memory.usedPct))}%`,
                  height: "100%",
                  background: barColor(host.memory.usedPct),
                  transition: "width 150ms ease-out",
                }}
              />
            </div>
            <Sparkline
              values={ramHistory}
              max={100}
              color={barColor(host.memory.usedPct)}
              height={32}
              label="Host RAM usage history"
            />
            <div
              className="tabular-nums"
              style={{
                display: "grid",
                gridTemplateColumns: "1fr 1fr",
                gap: "4px 12px",
                marginTop: 8,
                fontSize: 11,
                color: "var(--text-muted)",
              }}
            >
              <span>Used: {formatBytes(host.memory.usedBytes)} / {formatBytes(host.memory.totalBytes)}</span>
              <span>Avail: {formatBytes(host.memory.availableBytes)}</span>
              <span>Cached: {formatBytes(host.memory.cachedBytes)}</span>
              <span>Swap: {formatBytes(host.memory.swapUsedBytes)} / {formatBytes(host.memory.swapTotalBytes)}</span>
            </div>
          </div>

          {/* Disk + Data Stores card */}
          <div
            style={{
              background: "var(--bg-surface)",
              border: "1px solid var(--border)",
              borderRadius: 6,
              padding: 12,
              display: "flex",
              flexDirection: "column",
              gap: 10,
            }}
          >
            <div style={{ display: "flex", alignItems: "center", gap: 6, fontSize: 12, color: "var(--text-secondary)", fontWeight: 500 }}>
              <HardDrive size={14} strokeWidth={1.6} /> Disk Mounts
            </div>
            {host.disks.map((d) => (
              <div key={d.path} style={{ fontSize: 11.5 }}>
                <div style={{ display: "flex", justifyContent: "space-between", marginBottom: 4 }}>
                  <span style={{ fontFamily: "ui-monospace, monospace", color: "var(--text-primary)" }}>{d.path}</span>
                  <span className="tabular-nums" style={{ color: d.ok ? "var(--text-secondary)" : "var(--error)" }}>
                    {d.ok
                      ? `${formatBytes(d.usedBytes)} / ${formatBytes(d.totalBytes)} (${d.usedPct.toFixed(1)}%)`
                      : d.error || "unavailable"}
                  </span>
                </div>
                {d.ok && (
                  <div
                    style={{
                      height: 5,
                      borderRadius: 3,
                      background: "var(--bg-panel)",
                      border: "1px solid var(--border)",
                      overflow: "hidden",
                    }}
                  >
                    <div
                      style={{
                        width: `${Math.min(100, Math.max(0, d.usedPct))}%`,
                        height: "100%",
                        background: barColor(d.usedPct),
                      }}
                    />
                  </div>
                )}
              </div>
            ))}

            <div
              style={{
                borderTop: "1px solid var(--border)",
                paddingTop: 8,
                display: "grid",
                gridTemplateColumns: "1fr 1fr",
                gap: 8,
                fontSize: 11.5,
              }}
            >
              <div>
                <div style={{ display: "inline-flex", alignItems: "center", gap: 4, color: "var(--text-muted)" }}>
                  <Database size={12} strokeWidth={1.6} /> PostgreSQL
                </div>
                <div className="tabular-nums" style={{ color: db?.ok ? "var(--text-primary)" : "var(--error)", fontWeight: 500, marginTop: 2 }}>
                  {db?.ok
                    ? `${db.sizeBytes !== null ? formatBytes(db.sizeBytes) : "—"} · ${db.latencyMs.toFixed(1)}ms`
                    : "Unreachable"}
                </div>
              </div>
              <div>
                <div style={{ color: "var(--text-muted)" }}>Redis</div>
                <div className="tabular-nums" style={{ color: redis?.ok ? "var(--text-primary)" : "var(--error)", fontWeight: 500, marginTop: 2 }}>
                  {redis?.ok
                    ? `${redis.usedMemoryBytes !== null ? formatBytes(redis.usedMemoryBytes) : "—"} · ${redis.connectedClients ?? 0} clients`
                    : "Unreachable"}
                </div>
              </div>
            </div>
          </div>
        </div>
      )}
    </section>
  );
}
