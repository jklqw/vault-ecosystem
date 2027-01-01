"use client";

import { ChevronLeft, ChevronRight, FileText, ShieldAlert } from "lucide-react";
import type { AdminAuditEvent, AdminOverviewResponse } from "@/lib/admin-api";
import { formatRelativeTime } from "@/lib/hearth-api";

function safeMetadataPreview(meta: unknown): string {
  if (meta === null || meta === undefined) return "—";
  try {
    const s = JSON.stringify(meta);
    return s.length > 220 ? `${s.slice(0, 220)}…` : s;
  } catch {
    return "[unserializable]";
  }
}

export function AuditLogPanel({
  overview,
  events,
  total,
  page,
  totalPages,
  actionFilter,
  onActionFilterChange,
  onPageChange,
}: {
  overview: AdminOverviewResponse | null;
  events: AdminAuditEvent[];
  total: number;
  page: number;
  totalPages: number;
  actionFilter: string;
  onActionFilterChange: (next: string) => void;
  onPageChange: (next: number) => void;
}) {
  return (
    <div style={{ display: "flex", flexDirection: "column", gap: 14 }}>
      {/* Abuse Summary */}
      <section
        aria-label="Abuse overview"
        style={{
          background: "var(--bg-panel)",
          border: "1px solid var(--border)",
          borderRadius: 8,
          padding: 16,
          display: "flex",
          justifyContent: "space-between",
          alignItems: "center",
          flexWrap: "wrap",
          gap: 12,
        }}
      >
        <div style={{ display: "flex", alignItems: "center", gap: 8 }}>
          <ShieldAlert size={16} strokeWidth={1.6} style={{ color: overview?.abuse.openTotal ? "var(--warning)" : "var(--text-muted)" }} />
          <div>
            <div style={{ fontSize: 13, fontWeight: 600 }}>Abuse Incidents</div>
            <div style={{ fontSize: 11.5, color: "var(--text-muted)" }}>
              Open / warned / suspended incidents across all users
            </div>
          </div>
        </div>
        <div className="tabular-nums" style={{ display: "flex", gap: 14, fontSize: 12 }}>
          <span>Open: <strong>{overview?.abuse.byStatus.open ?? 0}</strong></span>
          <span>Warned: <strong>{overview?.abuse.byStatus.warned ?? 0}</strong></span>
          <span>Suspended: <strong>{overview?.abuse.byStatus.suspended ?? 0}</strong></span>
          <span>Resolved: <strong>{overview?.abuse.byStatus.resolved ?? 0}</strong></span>
        </div>
      </section>

      {/* Audit Log Table */}
      <section
        aria-label="Audit logs"
        style={{
          background: "var(--bg-panel)",
          border: "1px solid var(--border)",
          borderRadius: 8,
          padding: 16,
        }}
      >
        <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center", gap: 10, marginBottom: 12, flexWrap: "wrap" }}>
          <div style={{ display: "flex", alignItems: "center", gap: 8 }}>
            <FileText size={15} strokeWidth={1.6} style={{ color: "var(--text-secondary)" }} />
            <h2 style={{ fontSize: 13.5, fontWeight: 600, margin: 0 }}>
              Audit Log <span className="tabular-nums" style={{ color: "var(--text-muted)", fontWeight: 400 }}>({total})</span>
            </h2>
          </div>
          <input
            aria-label="Filter audit logs by action"
            value={actionFilter}
            onChange={(e) => onActionFilterChange(e.target.value)}
            placeholder="Filter by action prefix…"
            style={{
              padding: "5px 9px",
              borderRadius: 5,
              border: "1px solid var(--border)",
              background: "var(--bg-surface)",
              color: "var(--text-primary)",
              fontSize: 12,
              width: 220,
            }}
          />
        </div>

        <div style={{ overflowX: "auto" }}>
          <table style={{ width: "100%", borderCollapse: "collapse", fontSize: 12 }}>
            <thead>
              <tr style={{ borderBottom: "1px solid var(--border)", color: "var(--text-muted)", textAlign: "left" }}>
                <th style={thStyle}>Time</th>
                <th style={thStyle}>Actor</th>
                <th style={thStyle}>Action</th>
                <th style={thStyle}>Outcome</th>
                <th style={thStyle}>Metadata (redacted)</th>
              </tr>
            </thead>
            <tbody>
              {events.length === 0 ? (
                <tr>
                  <td colSpan={5} style={{ padding: 20, textAlign: "center", color: "var(--text-muted)" }}>
                    No audit events found.
                  </td>
                </tr>
              ) : (
                events.map((ev) => (
                  <tr key={ev.id} style={{ borderBottom: "1px solid var(--border)" }}>
                    <td className="tabular-nums" style={{ ...tdStyle, whiteSpace: "nowrap", color: "var(--text-secondary)" }}>
                      {formatRelativeTime(ev.createdAt)}
                    </td>
                    <td style={tdStyle}>
                      {ev.user ? `${ev.user.displayName} (${ev.user.email})` : ev.userId || "system"}
                    </td>
                    <td style={{ ...tdStyle, fontFamily: "ui-monospace, monospace", fontSize: 11.5 }}>
                      {ev.action}
                    </td>
                    <td style={tdStyle}>
                      <span
                        style={{
                          fontSize: 11,
                          fontFamily: "ui-monospace, monospace",
                          color: ev.outcome === "denied" || ev.outcome === "failure" ? "var(--error)" : "var(--success, #22c55e)",
                        }}
                      >
                        {ev.outcome}
                      </span>
                    </td>
                    <td style={{ ...tdStyle, maxWidth: 380 }}>
                      <code
                        style={{
                          fontSize: 11,
                          color: "var(--text-secondary)",
                          wordBreak: "break-all",
                          fontFamily: "ui-monospace, monospace",
                        }}
                      >
                        {safeMetadataPreview(ev.metadata)}
                      </code>
                    </td>
                  </tr>
                ))
              )}
            </tbody>
          </table>
        </div>

        <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center", marginTop: 12, fontSize: 12, color: "var(--text-muted)" }}>
          <span className="tabular-nums">
            Page {page} of {totalPages}
          </span>
          <div style={{ display: "flex", gap: 6 }}>
            <button
              type="button"
              disabled={page <= 1}
              onClick={() => onPageChange(page - 1)}
              style={{ ...pageBtnStyle, opacity: page <= 1 ? 0.45 : 1 }}
            >
              <ChevronLeft size={13} /> Prev
            </button>
            <button
              type="button"
              disabled={page >= totalPages}
              onClick={() => onPageChange(page + 1)}
              style={{ ...pageBtnStyle, opacity: page >= totalPages ? 0.45 : 1 }}
            >
              Next <ChevronRight size={13} />
            </button>
          </div>
        </div>
      </section>
    </div>
  );
}

const thStyle: React.CSSProperties = {
  padding: "7px 8px",
  fontSize: 11,
  fontWeight: 600,
  textTransform: "uppercase",
  letterSpacing: 0.4,
};

const tdStyle: React.CSSProperties = {
  padding: "8px 8px",
  verticalAlign: "top",
};

const pageBtnStyle: React.CSSProperties = {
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
