"use client";

import { api } from "./api-client";

export interface DiskUsageSnapshot {
  path: string;
  ok: boolean;
  totalBytes: number;
  usedBytes: number;
  freeBytes: number;
  usedPct: number;
  error?: string;
}

export interface HostTelemetrySnapshot {
  collectedAt: string;
  hostname: string;
  platform: string;
  arch: string;
  nodeVersion: string;
  cpu: {
    cores: number;
    usagePct: number;
    sampleSource: "proc_stat_delta" | "loadavg_fallback";
    loadAvg: { m1: number; m5: number; m15: number };
  };
  memory: {
    totalBytes: number;
    usedBytes: number;
    availableBytes: number;
    cachedBytes: number;
    swapTotalBytes: number;
    swapUsedBytes: number;
    usedPct: number;
    source: "proc_meminfo" | "os_fallback";
  };
  disks: DiskUsageSnapshot[];
  process: {
    pid: number;
    uptimeSeconds: number;
    rssBytes: number;
    heapUsedBytes: number;
    heapTotalBytes: number;
    externalBytes: number;
  };
}

export interface DatabaseTelemetrySnapshot {
  ok: boolean;
  latencyMs: number;
  sizeBytes: number | null;
  error?: string;
}

export interface RedisTelemetrySnapshot {
  ok: boolean;
  latencyMs: number;
  usedMemoryBytes: number | null;
  usedMemoryPeakBytes: number | null;
  maxMemoryBytes: number | null;
  connectedClients: number | null;
  totalCommandsProcessed: number | null;
  keyspaceHits: number | null;
  keyspaceMisses: number | null;
  error?: string;
}

export interface SystemTelemetryResponse {
  host: HostTelemetrySnapshot;
  database: DatabaseTelemetrySnapshot;
  redis: RedisTelemetrySnapshot;
}

export interface ServiceProbeResult {
  name: string;
  configured: boolean;
  status: "healthy" | "degraded" | "unconfigured" | "unreachable";
  healthOk: boolean | null;
  readyOk: boolean | null;
  latencyMs: number | null;
  metrics: Record<string, number>;
  error?: string;
}

export interface ServicesTelemetryResponse {
  collectedAt: string;
  services: ServiceProbeResult[];
}

export interface AdminOverviewResponse {
  generatedAt: string;
  users: {
    total: number;
    active: number;
    disabled: number;
    byRole: Record<string, number>;
  };
  sandboxes: {
    total: number;
    byState: Record<string, number>;
  };
  workspaces: {
    total: number;
  };
  storage: {
    source: "strata" | "unavailable";
    billableBytes: number;
    homeBytes: number;
    systemDiffBytes: number;
    checkpointsUniqueBytes: number;
    sharedBaseBytes: number;
  };
  quotaAlerts: {
    activeTotal: number;
    byThreshold: Record<string, number>;
  };
  abuse: {
    openTotal: number;
    byStatus: Record<string, number>;
  };
  host: HostTelemetrySnapshot;
}

export interface AdminSandboxItem {
  id: string;
  strataSandboxId: string;
  name: string;
  username: string;
  image: string;
  state: string;
  keepAlive: boolean;
  lastActivityAt: string;
  createdAt: string;
  updatedAt: string;
  owner: {
    id: string;
    email: string;
    displayName: string;
    role: string;
    planSlug: string;
    quotaState: string;
  };
  counts: {
    abuseIncidents: number;
    portRoutes: number;
  };
  metrics: {
    memoryBytes: number;
    memoryLimitBytes: number;
    cpuPercent: number;
    diskBytes: number;
    homeBytes: number;
    systemDiffBytes: number;
    checkpointsUniqueBytes: number;
    sharedBaseBytes: number;
  };
}

export type AdminSandboxSortBy =
  | "updatedAt"
  | "createdAt"
  | "name"
  | "state"
  | "memoryBytes"
  | "cpuPercent"
  | "diskBytes";

export interface AdminSandboxesResponse {
  page: number;
  limit: number;
  total: number;
  totalPages: number;
  sandboxes: AdminSandboxItem[];
}

export interface AdminAuditEvent {
  id: string;
  action: string;
  outcome: string;
  userId: string | null;
  user: {
    id: string;
    email: string;
    displayName: string;
    role: string;
  } | null;
  workspaceId: string | null;
  requestId: string | null;
  metadata: unknown;
  createdAt: string;
}

export interface AdminAuditLogsResponse {
  page: number;
  limit: number;
  total: number;
  totalPages: number;
  events: AdminAuditEvent[];
}

export interface AdminForceActionResponse {
  id: string;
  state: string;
  previousState: string;
  reason: string;
}

export const adminApi = {
  getOverview: () => api<AdminOverviewResponse>("/api/v1/admin/overview"),

  getSystemTelemetry: () => api<SystemTelemetryResponse>("/api/v1/admin/telemetry/system"),

  getServicesTelemetry: () => api<ServicesTelemetryResponse>("/api/v1/admin/telemetry/services"),

  listSandboxes: (params: {
    page?: number;
    limit?: number;
    state?: string;
    ownerId?: string;
    search?: string;
    sortBy?: AdminSandboxSortBy;
    sortDir?: "asc" | "desc";
  } = {}) => {
    const sp = new URLSearchParams();
    if (params.page) sp.set("page", String(params.page));
    if (params.limit) sp.set("limit", String(params.limit));
    if (params.state && params.state !== "all") sp.set("state", params.state);
    if (params.ownerId) sp.set("ownerId", params.ownerId);
    if (params.search?.trim()) sp.set("search", params.search.trim());
    if (params.sortBy) sp.set("sortBy", params.sortBy);
    if (params.sortDir) sp.set("sortDir", params.sortDir);
    const qs = sp.toString();
    return api<AdminSandboxesResponse>(`/api/v1/admin/sandboxes${qs ? `?${qs}` : ""}`);
  },

  forceStop: (sandboxId: string, reason: string) =>
    api<AdminForceActionResponse>(
      `/api/v1/admin/sandboxes/${encodeURIComponent(sandboxId)}/force-stop`,
      { method: "POST", body: { reason } },
    ),

  forceEvict: (sandboxId: string, reason: string) =>
    api<AdminForceActionResponse>(
      `/api/v1/admin/sandboxes/${encodeURIComponent(sandboxId)}/force-evict`,
      { method: "POST", body: { reason } },
    ),

  listAuditLogs: (params: {
    page?: number;
    limit?: number;
    action?: string;
    outcome?: string;
    userId?: string;
  } = {}) => {
    const sp = new URLSearchParams();
    if (params.page) sp.set("page", String(params.page));
    if (params.limit) sp.set("limit", String(params.limit));
    if (params.action?.trim()) sp.set("action", params.action.trim());
    if (params.outcome && params.outcome !== "all") sp.set("outcome", params.outcome);
    if (params.userId) sp.set("userId", params.userId);
    const qs = sp.toString();
    return api<AdminAuditLogsResponse>(`/api/v1/admin/audit-logs${qs ? `?${qs}` : ""}`);
  },
};
