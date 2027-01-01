import { randomUUID } from "node:crypto";
import type { PrismaClient, SandboxRecord } from "@prisma/client";
import type { Redis } from "ioredis";
import { canStartSandbox, type EffectiveEntitlement } from "@ide/contracts";
import { AppError } from "../lib/errors.js";
import { audit } from "./audit.js";
import type { HearthStrataClient } from "./strata-client.js";

const RELEASE_LOCK_LUA = `
if redis.call("get", KEYS[1]) == ARGV[1] then
  return redis.call("del", KEYS[1])
else
  return 0
end
`;

export interface WakeLock {
  acquire(key: string, ttlMs: number): Promise<string | null>;
  release(key: string, token: string): Promise<void>;
  publishReady(channel: string, message: string): Promise<void>;
}

export class RedisWakeLock implements WakeLock {
  private readonly redis: Redis;

  constructor(redis: Redis) {
    this.redis = redis;
  }

  async acquire(key: string, ttlMs: number): Promise<string | null> {
    const token = randomUUID();
    const ok = await this.redis.set(key, token, "PX", ttlMs, "NX");
    return ok === "OK" ? token : null;
  }

  async release(key: string, token: string): Promise<void> {
    await this.redis.eval(RELEASE_LOCK_LUA, 1, key, token);
  }

  async publishReady(channel: string, message: string): Promise<void> {
    await this.redis.publish(channel, message);
  }
}

export interface WakeOrchestratorDeps {
  prisma: PrismaClient;
  strata: HearthStrataClient;
  lock: WakeLock;
  loadEntitlement: (userId: string) => Promise<EffectiveEntitlement>;
  lockTtlMs?: number | undefined;
  pollIntervalMs?: number | undefined;
  maxWaitMs?: number | undefined;
  requestId?: string | undefined;
  onWakeMetric?: ((outcome: string, durationSeconds: number) => void) | undefined;
}

export interface WakeResult {
  record: SandboxRecord;
  role: "already_running" | "resumed" | "leader" | "follower";
}

function sleep(ms: number): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

const ACTIVE_RUNNING_STATES = ["running", "starting"];

async function pollRemoteUntil(
  strata: HearthStrataClient,
  strataSandboxId: string,
  predicate: (state: string) => boolean,
  pollIntervalMs: number,
  deadline: number,
): Promise<string> {
  while (Date.now() < deadline) {
    const remote = await strata.getSandbox(strataSandboxId);
    if (predicate(remote.state)) {
      return remote.state;
    }
    await sleep(pollIntervalMs);
  }
  throw new AppError(504, "wake_timeout", "Timed out waiting for sandbox to become ready");
}

/**
 * Idempotent single-flight wake-on-use orchestrator (`cold -> hydrate -> start -> ready`).
 * Guarantees concurrent callers for the same sandbox trigger at most ONE hydrate/start sequence.
 */
export async function ensureSandboxRunning(
  deps: WakeOrchestratorDeps,
  params: { userId: string; sandboxId: string },
): Promise<WakeResult> {
  const startedAt = Date.now();
  const recordMetric = (outcome: string) => {
    deps.onWakeMetric?.(outcome, Math.max(0, (Date.now() - startedAt) / 1000));
  };
  const lockTtlMs = deps.lockTtlMs ?? 60_000;
  const pollIntervalMs = deps.pollIntervalMs ?? 50;
  const maxWaitMs = deps.maxWaitMs ?? 30_000;
  const deadline = Date.now() + maxWaitMs;

  const record = await deps.prisma.sandboxRecord.findFirst({
    where: { id: params.sandboxId, ownerId: params.userId, deletedAt: null },
  });
  if (!record) {
    throw AppError.notFound("SANDBOX_NOT_FOUND", "Sandbox not found");
  }

  if (record.state === "running") {
    recordMetric("already_running");
    return { record, role: "already_running" };
  }

  // Enforce plan maxRunning entitlement before initiating resume/hydrate/start.
  const entitlement = await deps.loadEntitlement(params.userId);
  const runningRows = await deps.prisma.sandboxRecord.findMany({
    where: {
      ownerId: params.userId,
      deletedAt: null,
      id: { not: record.id },
      state: { in: ACTIVE_RUNNING_STATES },
    },
    orderBy: { lastActivityAt: "asc" },
  });
  const decision = canStartSandbox(entitlement, runningRows.length);
  if (!decision.allowed) {
    throw new AppError(403, "plan_limit_exceeded", decision.message, {
      planSlug: decision.planSlug,
      current: decision.current,
      limit: decision.limit,
      runningSandboxes: runningRows.map((r) => ({
        id: r.id,
        name: r.name,
        state: r.state,
        lastActivityAt: r.lastActivityAt.toISOString(),
      })),
    });
  }

  const lockKey = `hearth:wake:${record.id}`;
  const token = await deps.lock.acquire(lockKey, lockTtlMs);

  if (token === null) {
    // Follower: wait cleanly for leader to finish without issuing duplicate hydrate/start.
    while (Date.now() < deadline) {
      await sleep(pollIntervalMs);
      const refreshed = await deps.prisma.sandboxRecord.findFirst({
        where: { id: record.id, ownerId: params.userId, deletedAt: null },
      });
      if (!refreshed) {
        throw AppError.notFound("SANDBOX_NOT_FOUND", "Sandbox not found");
      }
      if (refreshed.state === "running") {
        recordMetric("follower");
        return { record: refreshed, role: "follower" };
      }
      // Probe if the lock vanished while sandbox is still not running (leader failed).
      const probe = await deps.lock.acquire(lockKey, 1_000);
      if (probe !== null) {
        await deps.lock.release(lockKey, probe);
        throw new AppError(503, "wake_failed", "Concurrent sandbox wake did not succeed");
      }
    }
    throw new AppError(504, "wake_timeout", "Timed out waiting for sandbox wake");
  }

  try {
    // Re-read inside lock in case another leader finished right before we acquired it.
    const latest = await deps.prisma.sandboxRecord.findFirst({
      where: { id: record.id, ownerId: params.userId, deletedAt: null },
    });
    if (!latest) {
      throw AppError.notFound("SANDBOX_NOT_FOUND", "Sandbox not found");
    }
    if (latest.state === "running") {
      return { record: latest, role: "already_running" };
    }

    let role: WakeResult["role"] = "leader";
    let state = latest.state;

    if (state === "paused") {
      role = "resumed";
      const resumed = await deps.strata.resumeSandbox(latest.strataSandboxId);
      state = resumed.state;
    } else {
      if (state === "cold" || state === "evicting") {
        const hydrated = await deps.strata.hydrateSandbox(latest.strataSandboxId);
        state = hydrated.state;
      }

      if (state === "hydrating") {
        state = await pollRemoteUntil(
          deps.strata,
          latest.strataSandboxId,
          (s) => s !== "hydrating",
          pollIntervalMs,
          deadline,
        );
      }

      if (state === "paused") {
        const resumed = await deps.strata.resumeSandbox(latest.strataSandboxId);
        state = resumed.state;
      } else if (state !== "running") {
        const started = await deps.strata.startSandbox(latest.strataSandboxId);
        state = started.state;
      }
    }

    if (state !== "running") {
      state = await pollRemoteUntil(
        deps.strata,
        latest.strataSandboxId,
        (s) => s === "running",
        pollIntervalMs,
        deadline,
      );
    }

    const updated = await deps.prisma.sandboxRecord.update({
      where: { id: latest.id },
      data: {
        state: "running",
        lastActivityAt: new Date(),
      },
    });

    await deps.lock.publishReady(
      `sandbox:${updated.strataSandboxId}`,
      JSON.stringify({
        type: "sandbox.state_changed",
        sandbox_id: updated.strataSandboxId,
        payload: { state: "running", source: "wake" },
      }),
    );

    await audit(deps.prisma, {
      action: "sandbox.wake",
      outcome: "success",
      userId: params.userId,
      requestId: deps.requestId ?? null,
      metadata: {
        sandboxId: updated.id,
        strataSandboxId: updated.strataSandboxId,
        previousState: latest.state,
        role,
      },
    });

    recordMetric(role);
    return { record: updated, role };
  } catch (err) {
    recordMetric("error");
    throw err;
  } finally {
    await deps.lock.release(lockKey, token);
  }
}
