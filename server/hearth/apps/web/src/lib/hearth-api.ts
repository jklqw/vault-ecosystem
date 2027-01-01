"use client";

import { api } from "./api-client";

export type QuotaState = "ok" | "warn_80" | "warn_95" | "blocked_100";

export type ToolchainId = "go" | "node-lts" | "python-3.12" | "jdk-21" | "rust";

export const ALL_TOOLCHAINS: ReadonlyArray<{ id: ToolchainId; label: string }> = [
  { id: "go", label: "Go" },
  { id: "node-lts", label: "Node LTS" },
  { id: "python-3.12", label: "Python 3.12" },
  { id: "jdk-21", label: "JDK 21" },
  { id: "rust", label: "Rust" },
];

export interface SandboxSummary {
  id: string;
  strataSandboxId: string;
  name: string;
  username: string;
  image: string;
  toolchains: string[];
  state: string;
  keepAlive: boolean;
  driveFolderId: string | null;
  lastActivityAt: string;
  createdAt: string;
  updatedAt: string;
}

export interface UnifiedUsageReport {
  plan: {
    slug: string;
    name: string;
    maxRunning: number;
    maxStored: number;
    driveQuotaBytes: number;
    ramMb: number;
    cpuMillis: number;
    cpuBurstMillis: number;
    idleStopSeconds: number;
    allowAlwaysOn: boolean;
  };
  storage: {
    driveFilesBytes: number;
    driveBlobsBytes: number;
    driveBlobsCount: number;
    homeBytes: number;
    systemDiffBytes: number;
    checkpointsUniqueBytes: number;
    sharedBaseBytes: number;
    totalUsedBytes: number;
    quotaBytes: number;
  };
  quota: {
    state: QuotaState;
    pct: number;
    softBlocked: boolean;
  };
  degraded: boolean;
  unavailableSources: string[];
}

export interface SandboxStatsSample {
  timestamp: string;
  sandbox_id: string;
  owner_id: string;
  state: string;
  uptime_s: number;
  mem_current_bytes: number;
  mem_peak_bytes: number;
  mem_limit_bytes: number;
  cpu_percent: number;
  cpu_throttled_usec: number;
  io_read_bps: number;
  io_write_bps: number;
  pids_current: number;
  net_rx_bps: number;
  net_tx_bps: number;
  disk_home_bytes: number;
  disk_system_bytes: number;
  disk_limit_bytes: number;
}

export interface SandboxStatsResponse {
  sandbox_id: string;
  latest: SandboxStatsSample | null;
  history?: SandboxStatsSample[];
}

export interface SandboxUsageBreakdown {
  sandboxId: string;
  strataSandboxId: string;
  homeBytes: number;
  systemDiffBytes: number;
  checkpointsUniqueBytes: number;
  sharedBaseBytes: number;
  totalBillableBytes: number;
}

export interface OOMEvent {
  id: number;
  sandbox_id: string;
  owner_id: string;
  oom_count: number;
  oom_kill_count: number;
  mem_peak_bytes: number;
  mem_limit_bytes: number;
  pids_current: number;
  cpu_throttled_usec: number;
  scope_killed: boolean;
  action_taken: string;
  occurred_at: string;
}

export interface OOMHistoryResponse {
  sandbox_id: string;
  events: OOMEvent[];
}

export interface QuotaAlertItem {
  id: string;
  thresholdPct: number;
  usedBytes: number | string;
  quotaBytes: number | string;
  acknowledgedAt: string | null;
  createdAt: string;
}

export interface SandboxLifecycleAction {
  action: "wake" | "start" | "stop" | "restart" | "pause" | "resume" | "evict" | "hydrate";
}

export interface TerminalTicketResponse {
  terminalId: string;
  ticket: string;
  expiresInSeconds: number;
  sandboxState: string;
}

export interface HomeTreeEntry {
  path: string;
  type: "file" | "dir" | "symlink" | string;
  size?: number;
  etag?: string;
  mtime?: string;
}

export interface HomeFileResponse {
  path: string;
  content: string;
  etag: string | null;
  size: number;
}

export interface SandboxExecResult {
  sandboxId: string;
  stdout: string;
  stderr: string;
  exitCode: number | null;
  durationMs: number;
  truncated: boolean;
}

export interface CheckpointItem {
  id: string;
  sandbox_id: string;
  owner_id: string;
  scope: string;
  kind: string;
  label?: string;
  pinned?: boolean;
  seq: number;
  manifest_hash: string;
  total_bytes?: number;
  created_at: string;
}

export interface DiffResult {
  added?: string[];
  modified?: string[];
  deleted?: string[];
  [key: string]: unknown;
}

export interface PortItem {
  port: number;
  routeId: string | null;
  subdomain: string;
  previewUrl: string;
  isPublic: boolean;
  discovered: boolean;
  protocol: string | null;
  address: string | null;
  state: string | null;
  createdAt: string | null;
}

export interface SshKeyItem {
  id: string;
  name: string;
  algorithm: "ssh-ed25519" | "ssh-rsa";
  fingerprint: string;
  lastUsedAt: string | null;
  createdAt: string;
}

export interface PublishedTemplateVersion {
  id: string;
  version: string;
  strataImageId: string;
  strataImageRef: string;
  digestSha256: string;
  sizeBytes: number;
  changelog: string | null;
  status: string;
  createdAt: string;
}

export interface PublishedTemplateItem {
  id: string;
  slug: string;
  name: string;
  description: string | null;
  baseOs: string;
  ownerId: string;
  visibility: "PRIVATE" | "GLOBAL";
  status: string;
  createdAt: string;
  updatedAt: string;
  versions: PublishedTemplateVersion[];
}

export const hearthApi = {
  listSandboxes: () => api<{ sandboxes: SandboxSummary[] }>("/api/v1/sandboxes"),

  listPublishedTemplates: () =>
    api<{ templates: PublishedTemplateItem[] }>("/api/v1/templates"),

  getSandbox: (id: string) => api<{ sandbox: SandboxSummary }>(`/api/v1/sandboxes/${encodeURIComponent(id)}`),

  createSandbox: (payload: {
    name: string;
    image?: string;
    templateVersionId?: string;
    toolchains: ToolchainId[];
    keepAlive?: boolean;
  }) => api<{ sandbox: SandboxSummary }>("/api/v1/sandboxes", { method: "POST", body: payload }),

  deleteSandbox: (id: string, purge = false) =>
    api<void>(`/api/v1/sandboxes/${encodeURIComponent(id)}${purge ? "?purge=true" : ""}`, {
      method: "DELETE",
    }),

  lifecycle: (
    id: string,
    action: SandboxLifecycleAction["action"],
  ) =>
    api<{ sandbox: SandboxSummary }>(
      `/api/v1/sandboxes/${encodeURIComponent(id)}/${action}`,
      { method: "POST", body: {} },
    ),

  getUsage: () => api<UnifiedUsageReport>("/api/v1/usage"),

  getSandboxStats: (id: string, history = false) =>
    api<SandboxStatsResponse>(
      `/api/v1/sandboxes/${encodeURIComponent(id)}/stats${history ? "?history=true" : ""}`,
    ),

  getSandboxUsage: (id: string) =>
    api<SandboxUsageBreakdown>(`/api/v1/sandboxes/${encodeURIComponent(id)}/usage`),

  getSandboxOom: (id: string) =>
    api<OOMHistoryResponse>(`/api/v1/sandboxes/${encodeURIComponent(id)}/oom`),

  listQuotaAlerts: () => api<{ alerts: QuotaAlertItem[] }>("/api/v1/quota/alerts"),

  ackQuotaAlert: (id: string) =>
    api<QuotaAlertItem>(`/api/v1/quota/alerts/${encodeURIComponent(id)}/ack`, {
      method: "POST",
      body: {},
    }),

  createTerminalTicket: (id: string, cols = 120, rows = 30) =>
    api<TerminalTicketResponse>(`/api/v1/sandboxes/${encodeURIComponent(id)}/terminals`, {
      method: "POST",
      body: { cols, rows },
    }),

  listHomeTree: (id: string, prefix?: string) =>
    api<{ sandboxId: string; username: string; entries: HomeTreeEntry[] }>(
      `/api/v1/sandboxes/${encodeURIComponent(id)}/home/tree${prefix ? `?prefix=${encodeURIComponent(prefix)}` : ""}`,
    ),

  readHomeFile: (id: string, path: string) =>
    api<HomeFileResponse>(
      `/api/v1/sandboxes/${encodeURIComponent(id)}/home/files?path=${encodeURIComponent(path)}`,
    ),

  writeHomeFile: (id: string, path: string, content: string, expectedEtag?: string) =>
    api<{ path: string; etag: string | null; size: number }>(
      `/api/v1/sandboxes/${encodeURIComponent(id)}/home/files`,
      {
        method: "PUT",
        body: {
          path,
          content,
          ...(expectedEtag ? { expectedEtag } : {}),
        },
      },
    ),

  deleteHomeFile: (id: string, path: string) =>
    api<void>(
      `/api/v1/sandboxes/${encodeURIComponent(id)}/home/files?path=${encodeURIComponent(path)}`,
      { method: "DELETE" },
    ),

  execInSandbox: (id: string, cmd: string[], cwd?: string, timeoutS = 30) =>
    api<SandboxExecResult>(`/api/v1/sandboxes/${encodeURIComponent(id)}/exec`, {
      method: "POST",
      body: { cmd, ...(cwd ? { cwd } : {}), timeoutS },
    }),

  listCheckpoints: (id: string) =>
    api<{ checkpoints: CheckpointItem[] }>(
      `/api/v1/sandboxes/${encodeURIComponent(id)}/checkpoints`,
    ),

  createCheckpoint: (
    id: string,
    payload: { scope?: "both" | "home" | "system"; label?: string; kind?: "manual" | "auto" },
  ) =>
    api<{ jobId: string }>(`/api/v1/sandboxes/${encodeURIComponent(id)}/checkpoints`, {
      method: "POST",
      body: payload,
    }),

  restoreCheckpoint: (id: string, checkpointId: string) =>
    api<{ jobId: string }>(
      `/api/v1/sandboxes/${encodeURIComponent(id)}/checkpoints/${encodeURIComponent(checkpointId)}/restore`,
      { method: "POST", body: {} },
    ),

  deleteCheckpoint: (id: string, checkpointId: string) =>
    api<void>(
      `/api/v1/sandboxes/${encodeURIComponent(id)}/checkpoints/${encodeURIComponent(checkpointId)}`,
      { method: "DELETE" },
    ),

  cloneSandbox: (id: string, payload: { name: string; checkpointId?: string }) =>
    api<{ sandbox: SandboxSummary }>(`/api/v1/sandboxes/${encodeURIComponent(id)}/clone`, {
      method: "POST",
      body: payload,
    }),

  diffSandbox: (id: string, against?: string) =>
    api<DiffResult>(
      `/api/v1/sandboxes/${encodeURIComponent(id)}/diff${against ? `?against=${encodeURIComponent(against)}` : ""}`,
    ),

  listPorts: (id: string) =>
    api<{ sandboxId: string; previewDomain: string; ports: PortItem[] }>(
      `/api/v1/sandboxes/${encodeURIComponent(id)}/ports`,
    ),

  createPort: (id: string, port: number, isPublic = false) =>
    api<{ route: { id: string; port: number; subdomain: string; previewUrl: string; isPublic: boolean } }>(
      `/api/v1/sandboxes/${encodeURIComponent(id)}/ports`,
      { method: "POST", body: { port, isPublic } },
    ),

  togglePortVisibility: (id: string, port: number, isPublic: boolean) =>
    api<{ route: { id: string; port: number; subdomain: string; previewUrl: string; isPublic: boolean } }>(
      `/api/v1/sandboxes/${encodeURIComponent(id)}/ports/${port}`,
      { method: "PATCH", body: { isPublic } },
    ),

  deletePort: (id: string, port: number) =>
    api<void>(`/api/v1/sandboxes/${encodeURIComponent(id)}/ports/${port}`, {
      method: "DELETE",
    }),

  listSshKeys: () => api<{ keys: SshKeyItem[] }>("/api/v1/ssh-keys"),

  addSshKey: (payload: { name: string; publicKey: string }) =>
    api<{ key: SshKeyItem }>("/api/v1/ssh-keys", { method: "POST", body: payload }),

  deleteSshKey: (id: string) =>
    api<void>(`/api/v1/ssh-keys/${encodeURIComponent(id)}`, { method: "DELETE" }),
};

export function formatBytes(bytes: number): string {
  if (!Number.isFinite(bytes) || bytes <= 0) return "0 B";
  const units = ["B", "KB", "MB", "GB", "TB"];
  let idx = 0;
  let value = bytes;
  while (value >= 1024 && idx < units.length - 1) {
    value /= 1024;
    idx += 1;
  }
  const formatted = idx === 0 ? String(Math.round(value)) : value >= 10 ? value.toFixed(1) : value.toFixed(2);
  return `${formatted} ${units[idx]}`;
}

export function formatRelativeTime(iso: string): string {
  const ts = Date.parse(iso);
  if (!Number.isFinite(ts)) return "—";
  const diffSec = Math.max(0, Math.floor((Date.now() - ts) / 1000));
  if (diffSec < 60) return "just now";
  const min = Math.floor(diffSec / 60);
  if (min < 60) return `${min}m ago`;
  const hrs = Math.floor(min / 60);
  if (hrs < 24) return `${hrs}h ago`;
  const days = Math.floor(hrs / 24);
  return `${days}d ago`;
}
