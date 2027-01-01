import { randomUUID } from "node:crypto";
import type { Redis } from "ioredis";

const RELEASE_LOCK_LUA = `
if redis.call("get", KEYS[1]) == ARGV[1] then
  return redis.call("del", KEYS[1])
else
  return 0
end
`;

export interface LockAcquireOptions {
  ttlMs?: number | undefined;
  waitMs?: number | undefined;
  retryIntervalMs?: number | undefined;
}

export interface SandboxSyncLock {
  acquire(sandboxId: string, ttlMs?: number): Promise<string | null>;
  release(sandboxId: string, token: string): Promise<boolean>;
  withLock<T>(
    sandboxId: string,
    fn: () => Promise<T>,
    opts?: LockAcquireOptions,
  ): Promise<T>;
}

export class SyncLockBusyError extends Error {
  public readonly sandboxId: string;

  constructor(sandboxId: string) {
    super(`Sync lock busy for sandbox ${sandboxId}`);
    this.name = "SyncLockBusyError";
    this.sandboxId = sandboxId;
  }
}

function sleep(ms: number): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

async function runWithRetry<T>(
  lock: SandboxSyncLock,
  sandboxId: string,
  fn: () => Promise<T>,
  opts?: LockAcquireOptions,
): Promise<T> {
  const ttlMs = opts?.ttlMs ?? 60_000;
  const waitMs = opts?.waitMs ?? 5_000;
  const retryIntervalMs = opts?.retryIntervalMs ?? 25;
  const deadline = Date.now() + waitMs;

  let token = await lock.acquire(sandboxId, ttlMs);
  while (token === null && Date.now() < deadline) {
    await sleep(retryIntervalMs);
    token = await lock.acquire(sandboxId, ttlMs);
  }
  if (token === null) {
    throw new SyncLockBusyError(sandboxId);
  }

  try {
    return await fn();
  } finally {
    await lock.release(sandboxId, token);
  }
}

/**
 * Per-sandbox distributed mutex in Redis (`SET hearth:sync:<id> <tok> NX PX <ttl>`).
 * Release uses a Lua script verifying token equality so expired holders never
 * delete a newer holder's lock.
 */
export class RedisSandboxSyncLock implements SandboxSyncLock {
  private readonly redis: Redis;

  constructor(redis: Redis) {
    this.redis = redis;
  }

  private key(sandboxId: string): string {
    return `hearth:sync:${sandboxId}`;
  }

  async acquire(sandboxId: string, ttlMs = 60_000): Promise<string | null> {
    const token = randomUUID();
    const res = await this.redis.set(this.key(sandboxId), token, "PX", ttlMs, "NX");
    return res === "OK" ? token : null;
  }

  async release(sandboxId: string, token: string): Promise<boolean> {
    const deleted = await this.redis.eval(RELEASE_LOCK_LUA, 1, this.key(sandboxId), token);
    return Number(deleted) === 1;
  }

  withLock<T>(
    sandboxId: string,
    fn: () => Promise<T>,
    opts?: LockAcquireOptions,
  ): Promise<T> {
    return runWithRetry(this, sandboxId, fn, opts);
  }
}

/** In-memory lock for fast deterministic unit tests. */
export class InMemorySandboxSyncLock implements SandboxSyncLock {
  private readonly holders = new Map<string, { token: string; expiresAt: number }>();

  async acquire(sandboxId: string, ttlMs = 60_000): Promise<string | null> {
    const now = Date.now();
    const cur = this.holders.get(sandboxId);
    if (cur && cur.expiresAt > now) {
      return null;
    }
    const token = randomUUID();
    this.holders.set(sandboxId, { token, expiresAt: now + ttlMs });
    return token;
  }

  async release(sandboxId: string, token: string): Promise<boolean> {
    const cur = this.holders.get(sandboxId);
    if (!cur || cur.token !== token) {
      return false;
    }
    this.holders.delete(sandboxId);
    return true;
  }

  withLock<T>(
    sandboxId: string,
    fn: () => Promise<T>,
    opts?: LockAcquireOptions,
  ): Promise<T> {
    return runWithRetry(this, sandboxId, fn, opts);
  }
}
