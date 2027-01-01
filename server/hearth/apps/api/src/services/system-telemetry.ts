import { readFile, statfs } from "node:fs/promises";
import os from "node:os";
import path from "node:path";
import type { PrismaClient } from "@prisma/client";
import type { Redis } from "ioredis";
import { redactSensitiveString } from "./redaction.js";
import { checkStrataHealth, type HearthStrataClient } from "./strata-client.js";

export interface CpuSample {
  total: number;
  idle: number;
}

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

export interface ServiceProbeTarget {
  name: string;
  baseUrl?: string | undefined;
  healthPath?: string;
  readyPath?: string;
  metricsPath?: string;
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

const DEFAULT_PROBE_TIMEOUT_MS = 1_500;
const KEY_METRIC_PREFIXES = [
  "hearth_http_requests_total",
  "hearth_sandbox_wake_total",
  "hearth_sync_runs_total",
  "hearth_ssh_auth_total",
  "hearth_proxy_requests_total",
  "process_resident_memory_bytes",
  "nodejs_heap_size_used_bytes",
  "process_uptime_seconds",
];

let lastCpuSample: CpuSample | null = null;

export function parseProcStatCpuLine(content: string): CpuSample | null {
  const line = content.split("\n").find((l) => l.startsWith("cpu "));
  if (!line) return null;
  const parts = line.trim().split(/\s+/).slice(1).map((v) => Number(v));
  if (parts.length < 4 || parts.some((n) => !Number.isFinite(n) || n < 0)) {
    return null;
  }
  const idle = (parts[3] ?? 0) + (parts[4] ?? 0);
  const total = parts.reduce((sum, n) => sum + n, 0);
  if (total <= 0) return null;
  return { total, idle };
}

export function computeCpuDeltaPct(prev: CpuSample | null, curr: CpuSample): number | null {
  if (!prev) return null;
  const totalDiff = curr.total - prev.total;
  const idleDiff = curr.idle - prev.idle;
  if (totalDiff <= 0 || idleDiff < 0) return null;
  const busyPct = ((totalDiff - idleDiff) / totalDiff) * 100;
  return Math.max(0, Math.min(100, Math.round(busyPct * 100) / 100));
}

export function parseProcMeminfo(content: string): {
  totalBytes: number;
  usedBytes: number;
  availableBytes: number;
  cachedBytes: number;
  swapTotalBytes: number;
  swapUsedBytes: number;
  usedPct: number;
} | null {
  const kb = new Map<string, number>();
  for (const line of content.split("\n")) {
    const m = /^([A-Za-z0-9_()]+):\s+(\d+)\s*kB/i.exec(line.trim());
    if (m && m[1] && m[2]) {
      kb.set(m[1], Number(m[2]));
    }
  }
  const memTotalKb = kb.get("MemTotal");
  if (!memTotalKb || memTotalKb <= 0) return null;
  const memFreeKb = kb.get("MemFree") ?? 0;
  const buffersKb = kb.get("Buffers") ?? 0;
  const cachedKb = kb.get("Cached") ?? 0;
  const sReclaimableKb = kb.get("SReclaimable") ?? 0;
  const memAvailableKb = kb.get("MemAvailable") ?? Math.min(memTotalKb, memFreeKb + buffersKb + cachedKb + sReclaimableKb);
  const swapTotalKb = kb.get("SwapTotal") ?? 0;
  const swapFreeKb = kb.get("SwapFree") ?? 0;

  const totalBytes = memTotalKb * 1024;
  const availableBytes = Math.min(totalBytes, memAvailableKb * 1024);
  const usedBytes = Math.max(0, totalBytes - availableBytes);
  const cachedBytes = (cachedKb + buffersKb + sReclaimableKb) * 1024;
  const swapTotalBytes = swapTotalKb * 1024;
  const swapUsedBytes = Math.max(0, swapTotalKb - swapFreeKb) * 1024;
  const usedPct = Math.round((usedBytes / totalBytes) * 10000) / 100;

  return {
    totalBytes,
    usedBytes,
    availableBytes,
    cachedBytes,
    swapTotalBytes,
    swapUsedBytes,
    usedPct,
  };
}

export function parseRedisInfoNumeric(info: string): {
  usedMemoryBytes: number | null;
  usedMemoryPeakBytes: number | null;
  maxMemoryBytes: number | null;
  connectedClients: number | null;
  totalCommandsProcessed: number | null;
  keyspaceHits: number | null;
  keyspaceMisses: number | null;
} {
  const map = new Map<string, number>();
  for (const rawLine of info.split(/\r?\n/)) {
    const line = rawLine.trim();
    if (!line || line.startsWith("#")) continue;
    const colon = line.indexOf(":");
    if (colon <= 0) continue;
    const key = line.slice(0, colon);
    const val = line.slice(colon + 1);
    if (/^\d+$/.test(val)) {
      const parsed = Number(val);
      if (Number.isSafeInteger(parsed)) {
        map.set(key, parsed);
      }
    }
  }
  return {
    usedMemoryBytes: map.get("used_memory") ?? null,
    usedMemoryPeakBytes: map.get("used_memory_peak") ?? null,
    maxMemoryBytes: map.get("maxmemory") ?? null,
    connectedClients: map.get("connected_clients") ?? null,
    totalCommandsProcessed: map.get("total_commands_processed") ?? null,
    keyspaceHits: map.get("keyspace_hits") ?? null,
    keyspaceMisses: map.get("keyspace_misses") ?? null,
  };
}

export function parseKeyPrometheusMetrics(text: string): Record<string, number> {
  const totals: Record<string, number> = {};
  for (const rawLine of text.split("\n")) {
    const line = rawLine.trim();
    if (!line || line.startsWith("#")) continue;
    const spaceIdx = line.search(/\s+/);
    if (spaceIdx <= 0) continue;
    const metricPart = line.slice(0, spaceIdx);
    const valuePart = line.slice(spaceIdx).trim().split(/\s+/)[0] ?? "";
    const num = Number(valuePart);
    if (!Number.isFinite(num)) continue;

    const braceIdx = metricPart.indexOf("{");
    const metricName = braceIdx >= 0 ? metricPart.slice(0, braceIdx) : metricPart;
    if (!KEY_METRIC_PREFIXES.includes(metricName)) continue;
    totals[metricName] = (totals[metricName] ?? 0) + num;
  }
  return totals;
}

export function parseStoragePathsEnv(raw?: string): string[] {
  const base = ["/"];
  if (!raw) return base;
  const seen = new Set<string>(base);
  for (const part of raw.split(",")) {
    const trimmed = part.trim();
    if (!trimmed) continue;
    const resolved = path.resolve(trimmed);
    if (!seen.has(resolved)) {
      seen.add(resolved);
      base.push(resolved);
    }
  }
  return base.slice(0, 8);
}

async function readDiskUsage(targetPath: string): Promise<DiskUsageSnapshot> {
  try {
    const st = await statfs(targetPath);
    const bsize = Number(st.bsize);
    const totalBytes = Math.max(0, Number(st.blocks) * bsize);
    const freeBytes = Math.max(0, Number(st.bavail) * bsize);
    const usedBytes = Math.max(0, totalBytes - Math.max(0, Number(st.bfree) * bsize));
    const usedPct = totalBytes > 0 ? Math.round((usedBytes / totalBytes) * 10000) / 100 : 0;
    return {
      path: targetPath,
      ok: true,
      totalBytes,
      usedBytes,
      freeBytes,
      usedPct,
    };
  } catch (err) {
    return {
      path: targetPath,
      ok: false,
      totalBytes: 0,
      usedBytes: 0,
      freeBytes: 0,
      usedPct: 0,
      error: redactSensitiveString(err instanceof Error ? err.message : "statfs failed"),
    };
  }
}

export async function collectHostTelemetry(opts?: {
  storagePaths?: string[];
}): Promise<HostTelemetrySnapshot> {
  const cores = Math.max(1, os.cpus().length);
  const [m1, m5, m15] = os.loadavg();

  let cpuPct = Math.max(0, Math.min(100, Math.round(((m1 ?? 0) / cores) * 10000) / 100));
  let sampleSource: "proc_stat_delta" | "loadavg_fallback" = "loadavg_fallback";
  try {
    const procStat = await readFile("/proc/stat", "utf8");
    const curr = parseProcStatCpuLine(procStat);
    if (curr) {
      const deltaPct = computeCpuDeltaPct(lastCpuSample, curr);
      lastCpuSample = curr;
      if (deltaPct !== null) {
        cpuPct = deltaPct;
        sampleSource = "proc_stat_delta";
      }
    }
  } catch {
    // Fallback to load average estimate when /proc/stat is unavailable.
  }

  let memory: HostTelemetrySnapshot["memory"];
  try {
    const meminfo = await readFile("/proc/meminfo", "utf8");
    const parsed = parseProcMeminfo(meminfo);
    if (parsed) {
      memory = { ...parsed, source: "proc_meminfo" };
    } else {
      throw new Error("invalid meminfo");
    }
  } catch {
    const totalBytes = os.totalmem();
    const availableBytes = os.freemem();
    const usedBytes = Math.max(0, totalBytes - availableBytes);
    memory = {
      totalBytes,
      usedBytes,
      availableBytes,
      cachedBytes: 0,
      swapTotalBytes: 0,
      swapUsedBytes: 0,
      usedPct: totalBytes > 0 ? Math.round((usedBytes / totalBytes) * 10000) / 100 : 0,
      source: "os_fallback",
    };
  }

  const paths = opts?.storagePaths && opts.storagePaths.length > 0 ? opts.storagePaths : ["/"];
  const disks = await Promise.all(paths.map((p) => readDiskUsage(p)));
  const procMem = process.memoryUsage();

  return {
    collectedAt: new Date().toISOString(),
    hostname: os.hostname(),
    platform: os.platform(),
    arch: os.arch(),
    nodeVersion: process.version,
    cpu: {
      cores,
      usagePct: cpuPct,
      sampleSource,
      loadAvg: {
        m1: Math.round((m1 ?? 0) * 100) / 100,
        m5: Math.round((m5 ?? 0) * 100) / 100,
        m15: Math.round((m15 ?? 0) * 100) / 100,
      },
    },
    memory,
    disks,
    process: {
      pid: process.pid,
      uptimeSeconds: Math.round(process.uptime()),
      rssBytes: procMem.rss,
      heapUsedBytes: procMem.heapUsed,
      heapTotalBytes: procMem.heapTotal,
      externalBytes: procMem.external,
    },
  };
}

export async function collectDatabaseTelemetry(
  prisma: PrismaClient,
): Promise<DatabaseTelemetrySnapshot> {
  const start = performance.now();
  try {
    const rows = await prisma.$queryRaw<Array<{ size_bytes: string }>>`
      SELECT pg_database_size(current_database())::text AS size_bytes
    `;
    const sizeStr = rows[0]?.size_bytes ?? "0";
    const parsedSize = Number(sizeStr);
    return {
      ok: true,
      latencyMs: Math.round((performance.now() - start) * 100) / 100,
      sizeBytes: Number.isFinite(parsedSize) ? parsedSize : null,
    };
  } catch (err) {
    return {
      ok: false,
      latencyMs: Math.round((performance.now() - start) * 100) / 100,
      sizeBytes: null,
      error: redactSensitiveString(err instanceof Error ? err.message : "database probe failed"),
    };
  }
}

export async function collectRedisTelemetry(redis: Redis): Promise<RedisTelemetrySnapshot> {
  const start = performance.now();
  try {
    const pong = await redis.ping();
    const latencyMs = Math.round((performance.now() - start) * 100) / 100;
    const [memInfo, statsInfo, clientsInfo] = await Promise.all([
      redis.info("memory"),
      redis.info("stats"),
      redis.info("clients"),
    ]);
    const parsed = parseRedisInfoNumeric(`${memInfo}\n${statsInfo}\n${clientsInfo}`);
    return {
      ok: pong === "PONG",
      latencyMs,
      ...parsed,
    };
  } catch (err) {
    return {
      ok: false,
      latencyMs: Math.round((performance.now() - start) * 100) / 100,
      usedMemoryBytes: null,
      usedMemoryPeakBytes: null,
      maxMemoryBytes: null,
      connectedClients: null,
      totalCommandsProcessed: null,
      keyspaceHits: null,
      keyspaceMisses: null,
      error: redactSensitiveString(err instanceof Error ? err.message : "redis probe failed"),
    };
  }
}

async function boundedFetch(
  url: string,
  timeoutMs: number,
  fetchImpl: typeof globalThis.fetch,
): Promise<{ ok: boolean; status: number; text: string }> {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  timer.unref?.();
  try {
    const res = await fetchImpl(url, {
      method: "GET",
      signal: controller.signal,
      headers: { Accept: "text/plain, application/json" },
    });
    const text = await res.text();
    return { ok: res.ok, status: res.status, text };
  } finally {
    clearTimeout(timer);
  }
}

export async function probeHttpService(
  target: ServiceProbeTarget,
  opts?: { timeoutMs?: number; fetchImpl?: typeof globalThis.fetch },
): Promise<ServiceProbeResult> {
  if (!target.baseUrl) {
    return {
      name: target.name,
      configured: false,
      status: "unconfigured",
      healthOk: null,
      readyOk: null,
      latencyMs: null,
      metrics: {},
    };
  }

  const base = target.baseUrl.replace(/\/+$/, "");
  const timeoutMs = opts?.timeoutMs ?? DEFAULT_PROBE_TIMEOUT_MS;
  const fetchImpl = opts?.fetchImpl ?? globalThis.fetch;
  const healthPath = target.healthPath ?? "/healthz";
  const readyPath = target.readyPath ?? "/readyz";
  const metricsPath = target.metricsPath;

  const start = performance.now();
  try {
    const [healthRes, readyRes] = await Promise.all([
      boundedFetch(`${base}${healthPath}`, timeoutMs, fetchImpl),
      readyPath === healthPath
        ? Promise.resolve(null)
        : boundedFetch(`${base}${readyPath}`, timeoutMs, fetchImpl).catch(() => null),
    ]);
    const latencyMs = Math.round((performance.now() - start) * 100) / 100;
    const healthOk = healthRes.ok;
    const readyOk = readyRes ? readyRes.ok : healthRes.ok;

    let metrics: Record<string, number> = {};
    if (metricsPath) {
      const metricsRes = await boundedFetch(`${base}${metricsPath}`, timeoutMs, fetchImpl).catch(
        () => null,
      );
      if (metricsRes?.ok) {
        metrics = parseKeyPrometheusMetrics(metricsRes.text);
      }
    }

    return {
      name: target.name,
      configured: true,
      status: healthOk && readyOk ? "healthy" : healthOk || readyOk ? "degraded" : "unreachable",
      healthOk,
      readyOk,
      latencyMs,
      metrics,
    };
  } catch (err) {
    return {
      name: target.name,
      configured: true,
      status: "unreachable",
      healthOk: false,
      readyOk: false,
      latencyMs: Math.round((performance.now() - start) * 100) / 100,
      metrics: {},
      error: redactSensitiveString(err instanceof Error ? err.message : "probe failed"),
    };
  }
}

export async function probeStrataService(
  strata?: HearthStrataClient,
  timeoutMs = DEFAULT_PROBE_TIMEOUT_MS,
): Promise<ServiceProbeResult> {
  if (!strata) {
    return {
      name: "strata",
      configured: false,
      status: "unconfigured",
      healthOk: null,
      readyOk: null,
      latencyMs: null,
      metrics: {},
    };
  }
  const start = performance.now();
  try {
    const res = await checkStrataHealth(strata, timeoutMs);
    const latencyMs = Math.round((performance.now() - start) * 100) / 100;
    const healthOk = res.status === "ok" || res.healthz?.status === "ok";
    const readyOk = res.status === "ok" || res.readyz?.status === "ok" || res.readyz?.status === "ready";
    return {
      name: "strata",
      configured: true,
      status: healthOk && readyOk ? "healthy" : healthOk || readyOk ? "degraded" : "unreachable",
      healthOk,
      readyOk,
      latencyMs,
      metrics: {},
      ...(res.error ? { error: redactSensitiveString(res.error) } : {}),
    };
  } catch (err) {
    return {
      name: "strata",
      configured: true,
      status: "unreachable",
      healthOk: false,
      readyOk: false,
      latencyMs: Math.round((performance.now() - start) * 100) / 100,
      metrics: {},
      error: redactSensitiveString(err instanceof Error ? err.message : "strata probe failed"),
    };
  }
}
