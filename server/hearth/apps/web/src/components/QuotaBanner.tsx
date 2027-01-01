"use client";

import { useCallback, useEffect, useState } from "react";
import { AlertTriangle, ShieldAlert, X } from "lucide-react";
import {
  formatBytes,
  hearthApi,
  type QuotaAlertItem,
  type UnifiedUsageReport,
} from "@/lib/hearth-api";

export function QuotaBanner() {
  const [usage, setUsage] = useState<UnifiedUsageReport | null>(null);
  const [alerts, setAlerts] = useState<QuotaAlertItem[]>([]);
  const [ackingId, setAckingId] = useState<string | null>(null);

  const load = useCallback(async () => {
    try {
      const [u, a] = await Promise.all([
        hearthApi.getUsage().catch(() => null),
        hearthApi.listQuotaAlerts().catch(() => ({ alerts: [] })),
      ]);
      if (u) setUsage(u);
      setAlerts(a.alerts.filter((item) => !item.acknowledgedAt));
    } catch {
      // Quietly degrade if usage endpoint is unavailable.
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  async function ack(alertId: string) {
    setAckingId(alertId);
    try {
      await hearthApi.ackQuotaAlert(alertId);
      setAlerts((prev) => prev.filter((a) => a.id !== alertId));
    } catch {
      // Leave banner visible on error.
    } finally {
      setAckingId(null);
    }
  }

  const state = usage?.quota.state ?? "ok";
  const highestAlert = alerts.reduce<QuotaAlertItem | null>(
    (best, cur) => (!best || cur.thresholdPct > best.thresholdPct ? cur : best),
    null,
  );

  if (state === "ok" && !highestAlert) {
    return null;
  }

  const isBlocked = state === "blocked_100" || (highestAlert?.thresholdPct ?? 0) >= 100;
  const isCritical = !isBlocked && (state === "warn_95" || (highestAlert?.thresholdPct ?? 0) >= 95);
  const borderColor = isBlocked || isCritical ? "var(--error)" : "var(--warning)";
  const bg = isBlocked || isCritical ? "rgba(248,81,73,0.09)" : "rgba(210,153,34,0.09)";
  const pct = usage ? `${usage.quota.pct.toFixed(1)}%` : `${highestAlert?.thresholdPct ?? 80}%`;
  const usedLabel = usage
    ? `${formatBytes(usage.storage.totalUsedBytes)} / ${formatBytes(usage.storage.quotaBytes)}`
    : highestAlert
      ? `${formatBytes(Number(highestAlert.usedBytes))} / ${formatBytes(Number(highestAlert.quotaBytes))}`
      : "";

  return (
    <div
      role="status"
      aria-live="polite"
      style={{
        display: "flex",
        alignItems: "flex-start",
        gap: 10,
        padding: "10px 14px",
        marginBottom: 16,
        borderRadius: 8,
        border: `1px solid ${borderColor}`,
        background: bg,
        color: "var(--text-primary)",
        fontSize: 12.5,
      }}
    >
      {isBlocked || isCritical ? (
        <ShieldAlert size={16} strokeWidth={1.8} style={{ color: borderColor, flexShrink: 0, marginTop: 1 }} />
      ) : (
        <AlertTriangle size={16} strokeWidth={1.8} style={{ color: borderColor, flexShrink: 0, marginTop: 1 }} />
      )}
      <div style={{ flex: 1 }}>
        <div style={{ fontWeight: 600 }}>
          {isBlocked
            ? `Storage quota reached (${pct}) — new writes are soft-blocked`
            : isCritical
              ? `Storage usage critical (${pct})`
              : `Storage warning (${pct})`}
        </div>
        <div className="tabular-nums" style={{ fontSize: 12, color: "var(--text-secondary)", marginTop: 2 }}>
          {usedLabel && <span>{usedLabel} · </span>}
          {isBlocked
            ? "No data has been deleted. Free space by removing old checkpoints or large sandbox files, or upgrade your plan to resume writes."
            : "Remove unused checkpoints or files, or upgrade your plan before reaching 100% soft-block."}
        </div>
      </div>
      {highestAlert && (
        <button
          disabled={ackingId === highestAlert.id}
          onClick={() => void ack(highestAlert.id)}
          aria-label="Acknowledge quota alert"
          title="Dismiss alert"
          style={{
            background: "transparent",
            border: "1px solid var(--border)",
            borderRadius: 5,
            color: "var(--text-secondary)",
            cursor: "pointer",
            padding: "3px 6px",
            display: "inline-flex",
            alignItems: "center",
            gap: 4,
            fontSize: 11,
          }}
        >
          <X size={12} /> Dismiss
        </button>
      )}
    </div>
  );
}
