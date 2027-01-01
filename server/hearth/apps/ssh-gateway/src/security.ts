import { createHash } from "node:crypto";

export const FORBIDDEN_AUTH_METHODS = new Set([
  "password",
  "keyboard-interactive",
  "none",
  "hostbased",
]);

export const FORBIDDEN_GLOBAL_REQUESTS = new Set([
  "tcpip-forward",
  "cancel-tcpip-forward",
]);

export const FORBIDDEN_SESSION_REQUESTS = new Set([
  "auth-agent-req@openssh.com",
  "x11-req",
  "subsystem",
]);

export type SshSecurityEventKind =
  | "auth_rejected"
  | "auth_rate_limited"
  | "forwarding_blocked"
  | "agent_blocked"
  | "x11_blocked"
  | "subsystem_blocked"
  | "exec_blocked";

export interface SshSecurityAuditEvent {
  event: SshSecurityEventKind;
  ip: string;
  fingerprint?: string | undefined;
  detail?: string | undefined;
  ts: string;
}

export interface SshRateLimitResult {
  blocked: boolean;
  count: number;
}

export interface SshAuthRateLimiter {
  isBlocked(ip: string, fingerprint?: string): Promise<boolean>;
  recordFailure(ip: string, fingerprint?: string): Promise<SshRateLimitResult>;
  recordSuccess(ip: string, fingerprint?: string): Promise<void>;
}

export interface SshRateLimitOptions {
  maxFailuresPerIp?: number | undefined;
  maxFailuresPerKey?: number | undefined;
  windowMs?: number | undefined;
  blockDurationMs?: number | undefined;
  now?: (() => number) | undefined;
}

interface CounterEntry {
  count: number;
  resetAt: number;
  blockedUntil: number;
}

function hashBucket(raw: string): string {
  return createHash("sha256").update(raw).digest("hex").slice(0, 24);
}

/**
 * In-memory sliding-window per-IP + per-key-fingerprint brute-force limiter.
 */
export class InMemorySshAuthRateLimiter implements SshAuthRateLimiter {
  private readonly maxPerIp: number;
  private readonly maxPerKey: number;
  private readonly windowMs: number;
  private readonly blockMs: number;
  private readonly nowFn: () => number;
  private readonly ipBuckets = new Map<string, CounterEntry>();
  private readonly keyBuckets = new Map<string, CounterEntry>();

  constructor(opts: SshRateLimitOptions = {}) {
    this.maxPerIp = opts.maxFailuresPerIp ?? 10;
    this.maxPerKey = opts.maxFailuresPerKey ?? 10;
    this.windowMs = opts.windowMs ?? 60_000;
    this.blockMs = opts.blockDurationMs ?? 5 * 60_000;
    this.nowFn = opts.now ?? Date.now;
  }

  private prune(map: Map<string, CounterEntry>, now: number): void {
    for (const [key, entry] of map.entries()) {
      if (entry.blockedUntil <= now && entry.resetAt <= now) {
        map.delete(key);
      }
    }
  }

  private checkMap(map: Map<string, CounterEntry>, id: string, now: number): boolean {
    const entry = map.get(id);
    if (!entry) return false;
    if (entry.blockedUntil > now) return true;
    if (entry.resetAt <= now) {
      map.delete(id);
    }
    return false;
  }

  private bumpMap(
    map: Map<string, CounterEntry>,
    id: string,
    limit: number,
    now: number,
  ): SshRateLimitResult {
    let entry = map.get(id);
    if (!entry || (entry.resetAt <= now && entry.blockedUntil <= now)) {
      entry = { count: 0, resetAt: now + this.windowMs, blockedUntil: 0 };
      map.set(id, entry);
    }
    entry.count += 1;
    if (entry.count >= limit) {
      entry.blockedUntil = now + this.blockMs;
      return { blocked: true, count: entry.count };
    }
    return { blocked: entry.blockedUntil > now, count: entry.count };
  }

  async isBlocked(ip: string, fingerprint?: string): Promise<boolean> {
    const now = this.nowFn();
    this.prune(this.ipBuckets, now);
    if (this.checkMap(this.ipBuckets, ip, now)) return true;
    if (fingerprint) {
      this.prune(this.keyBuckets, now);
      if (this.checkMap(this.keyBuckets, fingerprint, now)) return true;
    }
    return false;
  }

  async recordFailure(ip: string, fingerprint?: string): Promise<SshRateLimitResult> {
    const now = this.nowFn();
    const ipRes = this.bumpMap(this.ipBuckets, ip, this.maxPerIp, now);
    let keyRes: SshRateLimitResult = { blocked: false, count: 0 };
    if (fingerprint) {
      keyRes = this.bumpMap(this.keyBuckets, fingerprint, this.maxPerKey, now);
    }
    return {
      blocked: ipRes.blocked || keyRes.blocked,
      count: Math.max(ipRes.count, keyRes.count),
    };
  }

  async recordSuccess(ip: string, fingerprint?: string): Promise<void> {
    this.ipBuckets.delete(ip);
    if (fingerprint) {
      this.keyBuckets.delete(fingerprint);
    }
  }
}

export interface RedisRateLimitClient {
  get(key: string): Promise<string | null>;
  incr(key: string): Promise<number>;
  pexpire(key: string, milliseconds: number): Promise<number>;
  set(key: string, value: string, pxMode: "PX", milliseconds: number): Promise<unknown>;
  del(...keys: string[]): Promise<number>;
}

/**
 * Redis-backed brute-force rate limiter with automatic fallback to an
 * in-memory limiter if Redis is temporarily unreachable.
 */
export class RedisSshAuthRateLimiter implements SshAuthRateLimiter {
  private readonly redis: RedisRateLimitClient;
  private readonly fallback: InMemorySshAuthRateLimiter;
  private readonly maxPerIp: number;
  private readonly maxPerKey: number;
  private readonly windowMs: number;
  private readonly blockMs: number;

  constructor(redis: RedisRateLimitClient, opts: SshRateLimitOptions = {}) {
    this.redis = redis;
    this.fallback = new InMemorySshAuthRateLimiter(opts);
    this.maxPerIp = opts.maxFailuresPerIp ?? 10;
    this.maxPerKey = opts.maxFailuresPerKey ?? 10;
    this.windowMs = opts.windowMs ?? 60_000;
    this.blockMs = opts.blockDurationMs ?? 5 * 60_000;
  }

  private keys(scope: "ip" | "fp", value: string) {
    const h = hashBucket(value);
    return {
      countKey: `hearth:ssh-rl:${scope}:${h}`,
      blockKey: `hearth:ssh-rl:blk:${scope}:${h}`,
    };
  }

  async isBlocked(ip: string, fingerprint?: string): Promise<boolean> {
    try {
      const ipBlk = await this.redis.get(this.keys("ip", ip).blockKey);
      if (ipBlk) return true;
      if (fingerprint) {
        const fpBlk = await this.redis.get(this.keys("fp", fingerprint).blockKey);
        if (fpBlk) return true;
      }
      return false;
    } catch {
      return this.fallback.isBlocked(ip, fingerprint);
    }
  }

  async recordFailure(ip: string, fingerprint?: string): Promise<SshRateLimitResult> {
    try {
      let blocked = false;
      let maxCount = 0;

      const ipK = this.keys("ip", ip);
      const ipCount = await this.redis.incr(ipK.countKey);
      if (ipCount === 1) await this.redis.pexpire(ipK.countKey, this.windowMs);
      maxCount = Math.max(maxCount, ipCount);
      if (ipCount >= this.maxPerIp) {
        await this.redis.set(ipK.blockKey, "1", "PX", this.blockMs);
        blocked = true;
      }

      if (fingerprint) {
        const fpK = this.keys("fp", fingerprint);
        const fpCount = await this.redis.incr(fpK.countKey);
        if (fpCount === 1) await this.redis.pexpire(fpK.countKey, this.windowMs);
        maxCount = Math.max(maxCount, fpCount);
        if (fpCount >= this.maxPerKey) {
          await this.redis.set(fpK.blockKey, "1", "PX", this.blockMs);
          blocked = true;
        }
      }

      return { blocked, count: maxCount };
    } catch {
      return this.fallback.recordFailure(ip, fingerprint);
    }
  }

  async recordSuccess(ip: string, fingerprint?: string): Promise<void> {
    try {
      const toDelete = [this.keys("ip", ip).countKey];
      if (fingerprint) {
        toDelete.push(this.keys("fp", fingerprint).countKey);
      }
      await this.redis.del(...toDelete);
    } catch {
      await this.fallback.recordSuccess(ip, fingerprint);
    }
  }
}
