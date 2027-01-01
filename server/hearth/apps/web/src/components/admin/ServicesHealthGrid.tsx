"use client";

import { AlertTriangle, CheckCircle2, MinusCircle, ServerCrash } from "lucide-react";
import type { ServiceProbeResult } from "@/lib/admin-api";

function statusMeta(status: ServiceProbeResult["status"]) {
  switch (status) {
    case "healthy":
      return { label: "healthy", color: "var(--success, #22c55e)", Icon: CheckCircle2 };
    case "degraded":
      return { label: "degraded", color: "var(--warning, #eab308)", Icon: AlertTriangle };
    case "unreachable":
      return { label: "unreachable", color: "var(--error, #ef4444)", Icon: ServerCrash };
    default:
      return { label: "unconfigured", color: "var(--text-muted)", Icon: MinusCircle };
  }
}

export function ServicesHealthGrid({ services }: { services: ServiceProbeResult[] }) {
  return (
    <section
      aria-label="Service health"
      style={{
        background: "var(--bg-panel)",
        border: "1px solid var(--border)",
        borderRadius: 8,
        padding: 16,
      }}
    >
      <h2 style={{ fontSize: 13.5, fontWeight: 600, margin: "0 0 12px" }}>
        Services &amp; Infrastructure Health
      </h2>
      <div style={{ display: "grid", gridTemplateColumns: "repeat(auto-fit, minmax(175px, 1fr))", gap: 10 }}>
        {services.map((svc) => {
          const meta = statusMeta(svc.status);
          const Icon = meta.Icon;
          const metricEntries = Object.entries(svc.metrics).slice(0, 2);
          return (
            <div
              key={svc.name}
              data-testid={`service-card-${svc.name}`}
              style={{
                background: "var(--bg-surface)",
                border: "1px solid var(--border)",
                borderRadius: 6,
                padding: 10,
                display: "flex",
                flexDirection: "column",
                gap: 6,
              }}
            >
              <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center", gap: 6 }}>
                <span style={{ fontSize: 12.5, fontWeight: 600, fontFamily: "ui-monospace, monospace" }}>
                  {svc.name}
                </span>
                <span
                  style={{
                    display: "inline-flex",
                    alignItems: "center",
                    gap: 4,
                    fontSize: 11,
                    color: meta.color,
                    fontWeight: 600,
                  }}
                >
                  <Icon size={12} strokeWidth={1.8} />
                  {meta.label}
                </span>
              </div>
              <div className="tabular-nums" style={{ fontSize: 11, color: "var(--text-muted)" }}>
                Latency: {svc.latencyMs !== null ? `${svc.latencyMs.toFixed(1)} ms` : "—"}
              </div>
              {metricEntries.length > 0 && (
                <div style={{ display: "flex", flexDirection: "column", gap: 2, borderTop: "1px solid var(--border)", paddingTop: 5 }}>
                  {metricEntries.map(([k, v]) => (
                    <div
                      key={k}
                      className="tabular-nums"
                      style={{
                        display: "flex",
                        justifyContent: "space-between",
                        gap: 6,
                        fontSize: 10.5,
                        color: "var(--text-secondary)",
                        fontFamily: "ui-monospace, monospace",
                      }}
                    >
                      <span style={{ overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap" }}>{k}</span>
                      <span>{v}</span>
                    </div>
                  ))}
                </div>
              )}
              {svc.error && (
                <div style={{ fontSize: 10.5, color: "var(--error)", wordBreak: "break-word" }}>
                  {svc.error}
                </div>
              )}
            </div>
          );
        })}
      </div>
    </section>
  );
}
