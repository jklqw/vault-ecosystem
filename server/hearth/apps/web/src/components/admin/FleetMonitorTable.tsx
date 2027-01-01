"use client";

import { useState } from "react";
import { Archive, ChevronLeft, ChevronRight, Search, Square } from "lucide-react";
import { ApiError } from "@/lib/api-client";
import {
  adminApi,
  type AdminSandboxItem,
  type AdminSandboxSortBy,
} from "@/lib/admin-api";
import { formatBytes, formatRelativeTime } from "@/lib/hearth-api";

export function FleetMonitorTable({
  sandboxes,
  total,
  page,
  totalPages,
  stateFilter,
  search,
  sortBy,
  sortDir,
  onStateFilterChange,
  onSearchChange,
  onSortChange,
  onPageChange,
  onActionCompleted,
}: {
  sandboxes: AdminSandboxItem[];
  total: number;
  page: number;
  totalPages: number;
  stateFilter: string;
  search: string;
  sortBy: AdminSandboxSortBy;
  sortDir: "asc" | "desc";
  onStateFilterChange: (next: string) => void;
  onSearchChange: (next: string) => void;
  onSortChange: (nextBy: AdminSandboxSortBy, nextDir: "asc" | "desc") => void;
  onPageChange: (next: number) => void;
  onActionCompleted: () => void;
}) {
  const [modal, setModal] = useState<{
    kind: "force-stop" | "force-evict";
    sandbox: AdminSandboxItem;
  } | null>(null);
  const [reason, setReason] = useState("");
  const [submitting, setSubmitting] = useState(false);
  const [actionError, setActionError] = useState<string | null>(null);

  async function submitAction() {
    if (!modal) return;
    const trimmed = reason.trim();
    if (!trimmed) {
      setActionError("A non-empty reason is required for audited admin actions.");
      return;
    }
    setSubmitting(true);
    setActionError(null);
    try {
      if (modal.kind === "force-stop") {
        await adminApi.forceStop(modal.sandbox.id, trimmed);
      } else {
        await adminApi.forceEvict(modal.sandbox.id, trimmed);
      }
      setModal(null);
      setReason("");
      onActionCompleted();
    } catch (err) {
      if (err instanceof ApiError && err.status === 429) {
        setActionError("Rate limited (429): too many admin mutations. Wait a moment and retry.");
      } else {
        setActionError(err instanceof Error ? err.message : "Action failed");
      }
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <section
      aria-label="Fleet monitor"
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
          justifyContent: "space-between",
          alignItems: "center",
          gap: 10,
          flexWrap: "wrap",
          marginBottom: 12,
        }}
      >
        <h2 style={{ fontSize: 13.5, fontWeight: 600, margin: 0 }}>
          Fleet Monitor <span className="tabular-nums" style={{ color: "var(--text-muted)", fontWeight: 400 }}>({total})</span>
        </h2>

        <div style={{ display: "flex", alignItems: "center", gap: 8, flexWrap: "wrap" }}>
          <div style={{ position: "relative" }}>
            <Search
              size={13}
              strokeWidth={1.6}
              style={{
                position: "absolute",
                left: 8,
                top: "50%",
                transform: "translateY(-50%)",
                color: "var(--text-muted)",
              }}
            />
            <input
              aria-label="Search fleet sandboxes"
              value={search}
              onChange={(e) => onSearchChange(e.target.value)}
              placeholder="Search name or owner…"
              style={{ ...ctrlStyle, paddingLeft: 26, width: 190 }}
            />
          </div>

          <select
            aria-label="Filter by state"
            value={stateFilter}
            onChange={(e) => onStateFilterChange(e.target.value)}
            style={ctrlStyle}
          >
            <option value="all">All states</option>
            <option value="running">running</option>
            <option value="paused">paused</option>
            <option value="stopped">stopped</option>
            <option value="cold">cold</option>
          </select>

          <select
            aria-label="Sort fleet by"
            value={sortBy}
            onChange={(e) => onSortChange(e.target.value as AdminSandboxSortBy, sortDir)}
            style={ctrlStyle}
          >
            <option value="updatedAt">Updated</option>
            <option value="memoryBytes">Memory</option>
            <option value="cpuPercent">CPU %</option>
            <option value="diskBytes">Disk</option>
            <option value="name">Name</option>
          </select>

          <button
            type="button"
            onClick={() => onSortChange(sortBy, sortDir === "desc" ? "asc" : "desc")}
            style={ctrlStyle}
            title="Toggle sort direction"
          >
            {sortDir === "desc" ? "Desc" : "Asc"}
          </button>
        </div>
      </div>

      <div style={{ overflowX: "auto" }}>
        <table style={{ width: "100%", borderCollapse: "collapse", fontSize: 12 }}>
          <thead>
            <tr style={{ borderBottom: "1px solid var(--border)", color: "var(--text-muted)", textAlign: "left" }}>
              <th style={thStyle}>Sandbox</th>
              <th style={thStyle}>Owner</th>
              <th style={thStyle}>State</th>
              <th style={thStyle}>CPU</th>
              <th style={thStyle}>RAM</th>
              <th style={thStyle}>Disk (billable)</th>
              <th style={thStyle}>Updated</th>
              <th style={{ ...thStyle, textAlign: "right" }}>Controls</th>
            </tr>
          </thead>
          <tbody>
            {sandboxes.length === 0 ? (
              <tr>
                <td colSpan={8} style={{ padding: 20, textAlign: "center", color: "var(--text-muted)" }}>
                  No sandboxes match the current filter.
                </td>
              </tr>
            ) : (
              sandboxes.map((s) => (
                <tr key={s.id} style={{ borderBottom: "1px solid var(--border)" }}>
                  <td style={tdStyle}>
                    <div style={{ fontWeight: 600, color: "var(--text-primary)" }}>{s.name}</div>
                    <div style={{ fontSize: 11, color: "var(--text-muted)", fontFamily: "ui-monospace, monospace" }}>
                      {s.image} · {s.username}
                    </div>
                  </td>
                  <td style={tdStyle}>
                    <div>{s.owner.displayName}</div>
                    <div style={{ fontSize: 11, color: "var(--text-muted)" }}>
                      {s.owner.email} · {s.owner.planSlug}
                    </div>
                  </td>
                  <td style={tdStyle}>
                    <span
                      style={{
                        fontFamily: "ui-monospace, monospace",
                        fontSize: 11,
                        padding: "2px 7px",
                        borderRadius: 4,
                        border: "1px solid var(--border)",
                        background: "var(--bg-surface)",
                        color: s.state === "running" ? "var(--success, #22c55e)" : "var(--text-secondary)",
                      }}
                    >
                      {s.state}
                    </span>
                  </td>
                  <td className="tabular-nums" style={tdStyle}>
                    {s.metrics.cpuPercent.toFixed(1)}%
                  </td>
                  <td className="tabular-nums" style={tdStyle}>
                    {formatBytes(s.metrics.memoryBytes)}
                    {s.metrics.memoryLimitBytes > 0 ? ` / ${formatBytes(s.metrics.memoryLimitBytes)}` : ""}
                  </td>
                  <td className="tabular-nums" style={tdStyle}>
                    {formatBytes(s.metrics.diskBytes)}
                  </td>
                  <td className="tabular-nums" style={{ ...tdStyle, color: "var(--text-secondary)" }}>
                    {formatRelativeTime(s.updatedAt)}
                  </td>
                  <td style={{ ...tdStyle, textAlign: "right" }}>
                    <div style={{ display: "inline-flex", gap: 6 }}>
                      <button
                        type="button"
                        disabled={s.state === "stopped" || s.state === "cold"}
                        onClick={() => {
                          setActionError(null);
                          setReason("");
                          setModal({ kind: "force-stop", sandbox: s });
                        }}
                        style={{
                          ...actBtnStyle,
                          opacity: s.state === "stopped" || s.state === "cold" ? 0.45 : 1,
                        }}
                      >
                        <Square size={11} strokeWidth={1.8} /> Force Stop
                      </button>
                      <button
                        type="button"
                        disabled={s.state === "cold"}
                        onClick={() => {
                          setActionError(null);
                          setReason("");
                          setModal({ kind: "force-evict", sandbox: s });
                        }}
                        style={{
                          ...actBtnStyle,
                          opacity: s.state === "cold" ? 0.45 : 1,
                        }}
                      >
                        <Archive size={11} strokeWidth={1.7} /> Force Evict
                      </button>
                    </div>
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
            style={{ ...actBtnStyle, opacity: page <= 1 ? 0.45 : 1 }}
          >
            <ChevronLeft size={13} /> Prev
          </button>
          <button
            type="button"
            disabled={page >= totalPages}
            onClick={() => onPageChange(page + 1)}
            style={{ ...actBtnStyle, opacity: page >= totalPages ? 0.45 : 1 }}
          >
            Next <ChevronRight size={13} />
          </button>
        </div>
      </div>

      {modal && (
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
          onClick={() => !submitting && setModal(null)}
        >
          <div
            role="dialog"
            aria-label={modal.kind === "force-stop" ? "Force Stop Sandbox" : "Force Evict Sandbox"}
            onClick={(e) => e.stopPropagation()}
            style={{
              width: "100%",
              maxWidth: 440,
              background: "var(--bg-panel)",
              border: "1px solid var(--border)",
              borderRadius: 10,
              padding: 20,
            }}
          >
            <h3 style={{ fontSize: 15, fontWeight: 600, margin: "0 0 6px" }}>
              {modal.kind === "force-stop" ? "Force Stop" : "Force Evict"}{" "}
              <span style={{ fontFamily: "ui-monospace, monospace" }}>{modal.sandbox.name}</span>
            </h3>
            <p style={{ fontSize: 12.5, color: "var(--text-secondary)", margin: "0 0 12px" }}>
              This action is recorded in the immutable admin audit log. Provide a clear reason.
            </p>
            {actionError && (
              <div
                role="alert"
                style={{
                  fontSize: 12,
                  color: "var(--error)",
                  border: "1px solid var(--error)",
                  borderRadius: 6,
                  padding: "7px 10px",
                  marginBottom: 10,
                }}
              >
                {actionError}
              </div>
            )}
            <label htmlFor="admin-action-reason" style={{ display: "block", fontSize: 12, color: "var(--text-secondary)", marginBottom: 4 }}>
              Reason (required)
            </label>
            <textarea
              id="admin-action-reason"
              autoFocus
              rows={3}
              value={reason}
              onChange={(e) => setReason(e.target.value)}
              placeholder="e.g. Runaway CPU spike affecting host headroom"
              style={{
                width: "100%",
                padding: "8px 10px",
                borderRadius: 6,
                border: "1px solid var(--border)",
                background: "var(--bg-surface)",
                color: "var(--text-primary)",
                fontSize: 12.5,
                marginBottom: 14,
                resize: "vertical",
                boxSizing: "border-box",
              }}
            />
            <div style={{ display: "flex", justifyContent: "flex-end", gap: 8 }}>
              <button
                type="button"
                disabled={submitting}
                onClick={() => setModal(null)}
                style={ctrlStyle}
              >
                Cancel
              </button>
              <button
                type="button"
                disabled={submitting || !reason.trim()}
                onClick={() => void submitAction()}
                style={{
                  padding: "6px 12px",
                  borderRadius: 6,
                  border: "none",
                  background: "var(--error)",
                  color: "#fff",
                  fontSize: 12,
                  fontWeight: 600,
                  cursor: submitting || !reason.trim() ? "not-allowed" : "pointer",
                  opacity: submitting || !reason.trim() ? 0.55 : 1,
                }}
              >
                {submitting
                  ? "Submitting…"
                  : modal.kind === "force-stop"
                    ? "Confirm Force Stop"
                    : "Confirm Force Evict"}
              </button>
            </div>
          </div>
        </div>
      )}
    </section>
  );
}

const ctrlStyle: React.CSSProperties = {
  padding: "5px 9px",
  borderRadius: 5,
  border: "1px solid var(--border)",
  background: "var(--bg-surface)",
  color: "var(--text-primary)",
  fontSize: 12,
};

const actBtnStyle: React.CSSProperties = {
  display: "inline-flex",
  alignItems: "center",
  gap: 4,
  padding: "4px 8px",
  borderRadius: 5,
  border: "1px solid var(--border)",
  background: "var(--bg-surface)",
  color: "var(--text-primary)",
  fontSize: 11.5,
  fontWeight: 500,
  cursor: "pointer",
};

const thStyle: React.CSSProperties = {
  padding: "7px 8px",
  fontSize: 11,
  fontWeight: 600,
  textTransform: "uppercase",
  letterSpacing: 0.4,
};

const tdStyle: React.CSSProperties = {
  padding: "8px 8px",
  verticalAlign: "middle",
};
