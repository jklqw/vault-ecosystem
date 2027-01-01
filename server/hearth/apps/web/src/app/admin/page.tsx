"use client";

import Link from "next/link";
import { useCallback, useEffect, useState } from "react";
import { AlertCircle, Lock, RefreshCw, Shield } from "lucide-react";
import { SandboxShell } from "@/components/SandboxShell";
import { AuditLogPanel } from "@/components/admin/AuditLogPanel";
import { FleetMonitorTable } from "@/components/admin/FleetMonitorTable";
import { HostTelemetryPanel } from "@/components/admin/HostTelemetryPanel";
import { ServicesHealthGrid } from "@/components/admin/ServicesHealthGrid";
import { ApiError } from "@/lib/api-client";
import {
  adminApi,
  type AdminAuditEvent,
  type AdminOverviewResponse,
  type AdminSandboxItem,
  type AdminSandboxSortBy,
  type ServicesTelemetryResponse,
  type SystemTelemetryResponse,
} from "@/lib/admin-api";
import { formatBytes } from "@/lib/hearth-api";

const MAX_SAMPLES = 30;
const POLL_INTERVAL_MS = 5000;

export default function AdminDashboardPage() {
  const [tab, setTab] = useState<"overview" | "audit">("overview");
  const [accessDenied, setAccessDenied] = useState(false);
  const [errorBanner, setErrorBanner] = useState<string | null>(null);
  const [pollingPaused, setPollingPaused] = useState(false);

  const [overview, setOverview] = useState<AdminOverviewResponse | null>(null);
  const [telemetry, setTelemetry] = useState<SystemTelemetryResponse | null>(null);
  const [services, setServices] = useState<ServicesTelemetryResponse | null>(null);
  const [cpuHistory, setCpuHistory] = useState<number[]>([]);
  const [ramHistory, setRamHistory] = useState<number[]>([]);

  const [sandboxes, setSandboxes] = useState<AdminSandboxItem[]>([]);
  const [sbxTotal, setSbxTotal] = useState(0);
  const [sbxPage, setSbxPage] = useState(1);
  const [sbxTotalPages, setSbxTotalPages] = useState(1);
  const [stateFilter, setStateFilter] = useState("all");
  const [search, setSearch] = useState("");
  const [sortBy, setSortBy] = useState<AdminSandboxSortBy>("updatedAt");
  const [sortDir, setSortDir] = useState<"asc" | "desc">("desc");

  const [auditEvents, setAuditEvents] = useState<AdminAuditEvent[]>([]);
  const [auditTotal, setAuditTotal] = useState(0);
  const [auditPage, setAuditPage] = useState(1);
  const [auditTotalPages, setAuditTotalPages] = useState(1);
  const [actionFilter, setActionFilter] = useState("");

  const handleApiError = useCallback((err: unknown) => {
    if (err instanceof ApiError) {
      if (err.status === 403) {
        setAccessDenied(true);
        return;
      }
      if (err.status === 401) {
        return;
      }
      if (err.status === 429) {
        setErrorBanner("Rate limited (429): too many admin requests. Retrying on next poll.");
        return;
      }
    }
    setErrorBanner(err instanceof Error ? err.message : "Failed to load admin telemetry");
  }, []);

  const loadTelemetry = useCallback(async () => {
    try {
      const [ov, sys, svc] = await Promise.all([
        adminApi.getOverview(),
        adminApi.getSystemTelemetry(),
        adminApi.getServicesTelemetry(),
      ]);
      setAccessDenied(false);
      setErrorBanner(null);
      setOverview(ov);
      setTelemetry(sys);
      setServices(svc);
      setCpuHistory((prev) => [...prev.slice(-(MAX_SAMPLES - 1)), sys.host.cpu.usagePct]);
      setRamHistory((prev) => [...prev.slice(-(MAX_SAMPLES - 1)), sys.host.memory.usedPct]);
    } catch (err) {
      handleApiError(err);
    }
  }, [handleApiError]);

  const loadFleet = useCallback(async () => {
    try {
      const res = await adminApi.listSandboxes({
        page: sbxPage,
        limit: 15,
        state: stateFilter,
        search,
        sortBy,
        sortDir,
      });
      setSandboxes(res.sandboxes);
      setSbxTotal(res.total);
      setSbxTotalPages(res.totalPages);
    } catch (err) {
      handleApiError(err);
    }
  }, [sbxPage, stateFilter, search, sortBy, sortDir, handleApiError]);

  const loadAudit = useCallback(async () => {
    try {
      const res = await adminApi.listAuditLogs({
        page: auditPage,
        limit: 20,
        action: actionFilter,
      });
      setAuditEvents(res.events);
      setAuditTotal(res.total);
      setAuditTotalPages(res.totalPages);
    } catch (err) {
      handleApiError(err);
    }
  }, [auditPage, actionFilter, handleApiError]);

  useEffect(() => {
    void loadTelemetry();
  }, [loadTelemetry]);

  useEffect(() => {
    if (!accessDenied) {
      void loadFleet();
    }
  }, [accessDenied, loadFleet]);

  useEffect(() => {
    if (!accessDenied && tab === "audit") {
      void loadAudit();
    }
  }, [accessDenied, tab, loadAudit]);

  useEffect(() => {
    if (pollingPaused || accessDenied) return;
    const id = window.setInterval(() => {
      void loadTelemetry();
      if (tab === "overview") {
        void loadFleet();
      } else {
        void loadAudit();
      }
    }, POLL_INTERVAL_MS);
    return () => window.clearInterval(id);
  }, [pollingPaused, accessDenied, tab, loadTelemetry, loadFleet, loadAudit]);

  return (
    <SandboxShell maxWidth={1280}>
      {accessDenied ? (
        <div
          role="alert"
          style={{
            maxWidth: 460,
            margin: "64px auto",
            background: "var(--bg-panel)",
            border: "1px solid var(--border)",
            borderRadius: 10,
            padding: 28,
            textAlign: "center",
          }}
        >
          <Lock size={28} strokeWidth={1.6} style={{ color: "var(--text-muted)", marginBottom: 10 }} />
          <h1 style={{ fontSize: 17, fontWeight: 600, margin: "0 0 8px" }}>Admin access required</h1>
          <p style={{ fontSize: 13, color: "var(--text-secondary)", margin: "0 0 18px" }}>
            Your account does not have administrator or owner permissions to view system telemetry or fleet controls.
          </p>
          <Link
            href="/sandboxes"
            style={{
              display: "inline-flex",
              alignItems: "center",
              padding: "7px 14px",
              borderRadius: 6,
              background: "var(--accent)",
              color: "#fff",
              textDecoration: "none",
              fontSize: 12.5,
              fontWeight: 600,
            }}
          >
            Back to Sandboxes
          </Link>
        </div>
      ) : (
        <div style={{ display: "flex", flexDirection: "column", gap: 16 }}>
          <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center", flexWrap: "wrap", gap: 12 }}>
            <div>
              <h1 style={{ display: "flex", alignItems: "center", gap: 8, fontSize: 19, fontWeight: 700, margin: 0 }}>
                <Shield size={18} strokeWidth={1.7} style={{ color: "var(--accent)" }} />
                Admin Console
              </h1>
              <p style={{ fontSize: 12.5, color: "var(--text-muted)", margin: "4px 0 0" }}>
                Host telemetry, service health, fleet controls, and redacted audit trail.
              </p>
            </div>
            <div style={{ display: "flex", alignItems: "center", gap: 8 }}>
              <div style={{ display: "inline-flex", border: "1px solid var(--border)", borderRadius: 6, overflow: "hidden" }}>
                <button
                  type="button"
                  onClick={() => setTab("overview")}
                  style={{
                    padding: "6px 12px",
                    fontSize: 12,
                    fontWeight: tab === "overview" ? 600 : 500,
                    background: tab === "overview" ? "var(--bg-panel)" : "transparent",
                    color: tab === "overview" ? "var(--text-primary)" : "var(--text-secondary)",
                    border: "none",
                    cursor: "pointer",
                  }}
                >
                  Overview &amp; Fleet
                </button>
                <button
                  type="button"
                  onClick={() => setTab("audit")}
                  style={{
                    padding: "6px 12px",
                    fontSize: 12,
                    fontWeight: tab === "audit" ? 600 : 500,
                    background: tab === "audit" ? "var(--bg-panel)" : "transparent",
                    color: tab === "audit" ? "var(--text-primary)" : "var(--text-secondary)",
                    border: "none",
                    borderLeft: "1px solid var(--border)",
                    cursor: "pointer",
                  }}
                >
                  Audit &amp; Abuse
                </button>
              </div>
              <button
                type="button"
                onClick={() => {
                  void loadTelemetry();
                  void loadFleet();
                  if (tab === "audit") void loadAudit();
                }}
                style={{
                  display: "inline-flex",
                  alignItems: "center",
                  gap: 5,
                  padding: "6px 10px",
                  borderRadius: 6,
                  border: "1px solid var(--border)",
                  background: "var(--bg-surface)",
                  color: "var(--text-primary)",
                  fontSize: 12,
                  cursor: "pointer",
                }}
              >
                <RefreshCw size={13} strokeWidth={1.6} /> Refresh
              </button>
            </div>
          </div>

          {errorBanner && (
            <div
              role="alert"
              style={{
                display: "flex",
                alignItems: "center",
                gap: 8,
                padding: "9px 12px",
                borderRadius: 6,
                border: "1px solid var(--error)",
                background: "rgba(239,68,68,0.08)",
                color: "var(--error)",
                fontSize: 12.5,
              }}
            >
              <AlertCircle size={15} strokeWidth={1.7} />
              <span>{errorBanner}</span>
            </div>
          )}

          {/* Overview KPI strip */}
          {overview && (
            <div style={{ display: "grid", gridTemplateColumns: "repeat(auto-fit, minmax(170px, 1fr))", gap: 10 }}>
              <KpiCard label="Users" value={String(overview.users.total)} sub={`${overview.users.active} active`} />
              <KpiCard
                label="Sandboxes"
                value={String(overview.sandboxes.total)}
                sub={`${overview.sandboxes.byState.running ?? 0} running · ${overview.sandboxes.byState.cold ?? 0} cold`}
              />
              <KpiCard
                label="Billable Storage"
                value={formatBytes(overview.storage.billableBytes)}
                sub={`Shared base: ${formatBytes(overview.storage.sharedBaseBytes)}`}
              />
              <KpiCard
                label="Quota Alerts"
                value={String(overview.quotaAlerts.activeTotal)}
                sub={`80%: ${overview.quotaAlerts.byThreshold["80"] ?? 0} · 95%: ${overview.quotaAlerts.byThreshold["95"] ?? 0} · 100%: ${overview.quotaAlerts.byThreshold["100"] ?? 0}`}
              />
              <KpiCard
                label="Open Abuse"
                value={String(overview.abuse.openTotal)}
                sub={`Suspended: ${overview.abuse.byStatus.suspended ?? 0}`}
              />
            </div>
          )}

          {tab === "overview" ? (
            <>
              <HostTelemetryPanel
                telemetry={telemetry}
                cpuHistory={cpuHistory}
                ramHistory={ramHistory}
                pollingPaused={pollingPaused}
                onTogglePolling={() => setPollingPaused((p) => !p)}
              />
              {services && <ServicesHealthGrid services={services.services} />}
              <FleetMonitorTable
                sandboxes={sandboxes}
                total={sbxTotal}
                page={sbxPage}
                totalPages={sbxTotalPages}
                stateFilter={stateFilter}
                search={search}
                sortBy={sortBy}
                sortDir={sortDir}
                onStateFilterChange={(next) => {
                  setStateFilter(next);
                  setSbxPage(1);
                }}
                onSearchChange={(next) => {
                  setSearch(next);
                  setSbxPage(1);
                }}
                onSortChange={(nextBy, nextDir) => {
                  setSortBy(nextBy);
                  setSortDir(nextDir);
                  setSbxPage(1);
                }}
                onPageChange={setSbxPage}
                onActionCompleted={() => {
                  void loadFleet();
                  void loadTelemetry();
                }}
              />
            </>
          ) : (
            <AuditLogPanel
              overview={overview}
              events={auditEvents}
              total={auditTotal}
              page={auditPage}
              totalPages={auditTotalPages}
              actionFilter={actionFilter}
              onActionFilterChange={(next) => {
                setActionFilter(next);
                setAuditPage(1);
              }}
              onPageChange={setAuditPage}
            />
          )}
        </div>
      )}
    </SandboxShell>
  );
}

function KpiCard({ label, value, sub }: { label: string; value: string; sub: string }) {
  return (
    <div
      style={{
        background: "var(--bg-panel)",
        border: "1px solid var(--border)",
        borderRadius: 8,
        padding: "12px 14px",
      }}
    >
      <div style={{ fontSize: 11, color: "var(--text-muted)", textTransform: "uppercase", letterSpacing: 0.4, fontWeight: 600 }}>
        {label}
      </div>
      <div className="tabular-nums" style={{ fontSize: 20, fontWeight: 700, marginTop: 4 }}>
        {value}
      </div>
      <div className="tabular-nums" style={{ fontSize: 11, color: "var(--text-secondary)", marginTop: 2 }}>
        {sub}
      </div>
    </div>
  );
}
