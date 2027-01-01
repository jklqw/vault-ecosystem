// Public TypeScript types matching Strata OpenAPI v1.0.0 (api/openapi.yaml).
// Mirrored from @strata/client v0.1.0 (../strata/clients/ts/src/types.ts).
// Optional properties explicitly allow `undefined` for exactOptionalPropertyTypes compatibility.

export interface ErrorEnvelope {
  code: string;
  message: string;
  details?: unknown;
  request_id?: string | undefined;
}

export interface HealthResponse {
  status: string;
  version?: string | undefined;
}

export interface HostCheck {
  name: string;
  status: "pass" | "warn" | "fail";
  message: string;
  remediation?: string | undefined;
}

export interface HostInfo {
  hostname: string;
  kernel: string;
  arch: string;
  driver: string;
  quota_mode: string;
  data_dir: string;
  cpu_cores: number;
  memory_total_mb: number;
  disk_total_mb: number;
  disk_free_mb: number;
  checks_passed: boolean;
  checks?: HostCheck[] | undefined;
  labels?: Record<string, string> | undefined;
}

export interface SandboxLimits {
  memory_mb: number;
  cpu_millis: number;
  cpu_burst_millis?: number | undefined;
  pids: number;
  disk_mb: number;
  swap_mb?: number | undefined;
  net_egress_kbps?: number | undefined;
}

export interface SandboxIdlePolicy {
  stop_after_s: number;
  freeze_after_s: number;
  evict_after_s: number;
}

export interface SandboxCheckpointPolicy {
  keep_last_auto: number;
  keep_daily?: number | undefined;
  keep_weekly?: number | undefined;
}

export interface SandboxHooks {
  pre_start?: string | undefined;
  post_stop?: string | undefined;
  secret_ref?: string | undefined;
}

export interface Sandbox {
  id: string;
  owner_id: string;
  name: string;
  username: string;
  uid: number;
  image: string;
  toolchains?: string[] | undefined;
  limits: SandboxLimits;
  idle_policy: SandboxIdlePolicy;
  checkpoint_policy: SandboxCheckpointPolicy;
  env?: Record<string, string> | undefined;
  hooks?: SandboxHooks | undefined;
  state: string;
  keep_alive: boolean;
  last_checkpoint_id?: string | undefined;
  last_activity_at?: string | null | undefined;
  created_at: string;
  updated_at: string;
  deleted_at?: string | null | undefined;
}

export interface CreateSandboxRequest {
  owner_id: string;
  name: string;
  username: string;
  uid?: number | undefined;
  image: string;
  toolchains?: string[] | undefined;
  limits?: Partial<SandboxLimits> | undefined;
  idle_policy?: Partial<SandboxIdlePolicy> | undefined;
  checkpoint_policy?: Partial<SandboxCheckpointPolicy> | undefined;
  env?: Record<string, string> | undefined;
  hooks?: SandboxHooks | undefined;
  keep_alive?: boolean | undefined;
}

export interface UpdateSandboxRequest {
  name?: string | undefined;
  toolchains?: string[] | undefined;
  limits?: SandboxLimits | undefined;
  idle_policy?: SandboxIdlePolicy | undefined;
  checkpoint_policy?: SandboxCheckpointPolicy | undefined;
  env?: Record<string, string> | undefined;
  hooks?: SandboxHooks | undefined;
  keep_alive?: boolean | undefined;
}

export interface ExecRequest {
  cmd: string[];
  cwd?: string | undefined;
  env?: Record<string, string> | undefined;
  timeout_s?: number | undefined;
  user?: string | undefined;
}

export interface JobResponse {
  job_id: string;
}

export interface Job {
  id: string;
  type: string;
  status: string;
  progress?: number | undefined;
  error?: string | undefined;
  result?: unknown;
  created_at: string;
  updated_at: string;
}

export interface Checkpoint {
  id: string;
  sandbox_id: string;
  owner_id: string;
  scope: string;
  kind: string;
  label?: string | undefined;
  pinned?: boolean | undefined;
  seq: number;
  manifest_hash: string;
  total_bytes?: number | undefined;
  created_at: string;
}

export interface CreateCheckpointRequest {
  scope?: "system" | "home" | "both" | undefined;
  kind?: "manual" | "auto" | undefined;
  label?: string | undefined;
  mode?: "consistent" | "fast" | undefined;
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
  history?: SandboxStatsSample[] | undefined;
}

export interface OwnerStatsResponse {
  owner: string;
  sandboxes: SandboxStatsSample[];
}

export interface SandboxUsage {
  sandbox_id: string;
  owner_id: string;
  state?: string | undefined;
  home_bytes: number;
  system_diff_bytes: number;
  checkpoints_unique_bytes: number;
  shared_base_bytes?: number | undefined;
  disk_limit_bytes?: number | undefined;
  disk_usage_pct?: number | undefined;
  drift_detected?: boolean | undefined;
  last_measured_at?: string | undefined;
}

export interface OwnerUsage {
  owner_id: string;
  home_bytes: number;
  system_diff_bytes: number;
  checkpoints_unique_bytes: number;
  total_bytes: number;
  sandboxes?: SandboxUsage[] | undefined;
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
  memory_stat?: Record<string, number> | undefined;
  action_taken: string;
  occurred_at: string;
}

export interface OOMHistoryResponse {
  sandbox_id: string;
  events: OOMEvent[];
}

export interface StrataEvent {
  id?: string | undefined;
  type: string;
  owner_id?: string | undefined;
  sandbox_id?: string | undefined;
  payload?: unknown;
  ts?: string | undefined;
}

export interface ListeningPort {
  port: number;
  protocol: "tcp" | "tcp6" | string;
  address: string;
  state: string;
  inode?: number | undefined;
  uid?: number | undefined;
}

export interface PortsListResponse {
  sandbox_id: string;
  ports: ListeningPort[];
}

export interface StrataClientOptions {
  baseUrl: string;
  token?: string | undefined;
  fetch?: typeof globalThis.fetch | undefined;
  headers?: Record<string, string> | undefined;
}

export interface StrataImageCatalogEntry {
  id: string;
  name: string;
  version: string;
  tag: string;
  digest: string;
  sizeBytes: number;
  baseOs: string;
  createdAt: string;
  immutable: boolean;
  isBuiltin: boolean;
  base_digest?: string | undefined;
  layers?: string[] | undefined;
  labels?: Record<string, string> | undefined;
}

export interface StrataImageListResponse {
  images: StrataImageCatalogEntry[];
}

export interface CommitTemplateRequest {
  templateSlug: string;
  versionTag: string;
  description?: string | undefined;
  scrubPaths?: string[] | undefined;
}

export interface CommitTemplateResponse {
  id: string;
  name: string;
  tag: string;
  imageRef: string;
  canonicalRef: string;
  digest: string;
  sizeBytes: number;
  baseOs: string;
  immutable: boolean;
  sourceSandbox: string;
  scrub?: {
    removed_entries: number;
    paths: string[];
  } | undefined;
}
