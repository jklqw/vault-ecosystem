// Pure Hearth plan definitions, entitlement checks, quota ladder, and
// Strata limit mapping. Zero I/O — safe for API, workers, and tests.

export type PlanSlug = "start" | "plus" | "pro" | "max";

export type QuotaState = "ok" | "warn_80" | "warn_95" | "blocked_100";

export interface PlanSpec {
  slug: PlanSlug;
  name: string;
  maxRunning: number;
  maxStored: number;
  driveQuotaBytes: bigint;
  ramMb: number;
  cpuMillis: number;
  cpuBurstMillis: number;
  idleStopSeconds: number;
  allowAlwaysOn: boolean;
}

export interface EntitlementOverrides {
  maxRunning?: number | undefined;
  maxStored?: number | undefined;
  driveQuotaBytes?: bigint | number | undefined;
  ramMb?: number | undefined;
  cpuMillis?: number | undefined;
  cpuBurstMillis?: number | undefined;
  idleStopSeconds?: number | undefined;
  allowAlwaysOn?: boolean | undefined;
}

export interface EffectiveEntitlement {
  plan: PlanSpec;
  overrides?: EntitlementOverrides | null | undefined;
  quotaState?: QuotaState | undefined;
}

export type EntitlementDecision =
  | { allowed: true }
  | {
      allowed: false;
      code: "sandbox_limit_exceeded" | "running_limit_exceeded" | "quota_exceeded";
      planSlug: PlanSlug;
      current: number;
      limit: number;
      message: string;
    };

export interface QuotaLadderResult {
  state: QuotaState;
  pct: number;
  softBlocked: boolean;
}

export interface StorageUsageBreakdown {
  driveBytes: number | bigint;
  /** Encrypted Drive ZK / sandbox blob bytes (billable when provided). */
  driveBlobsBytes?: number | bigint | undefined;
  homeBytes: number | bigint;
  systemDiffBytes: number | bigint;
  checkpointsUniqueBytes: number | bigint;
  /** Informational only — NEVER included in billable total. */
  sharedBaseBytes?: number | bigint | undefined;
}

export interface StrataPlanPayload {
  limits: {
    memory_mb: number;
    cpu_millis: number;
    cpu_burst_millis: number;
    pids: number;
    disk_mb: number;
  };
  idle_policy: {
    stop_after_s: number;
    freeze_after_s: number;
    evict_after_s: number;
  };
}

const GIB = 1024n * 1024n * 1024n;
const DEFAULT_PIDS_LIMIT = 512;
const DEFAULT_FREEZE_GRACE_SECONDS = 300;
const DEFAULT_EVICT_AFTER_SECONDS = 86_400;

export const DEFAULT_PLAN_SLUG: PlanSlug = "start";

/**
 * Canonical plans matching AGENTS.hearth.md §4 (and H004 spec for Max cpuBurstMillis=8000).
 * All developer toolchains are unlocked on every plan; only quantities differ.
 */
export const PLAN_DEFINITIONS: readonly PlanSpec[] = [
  {
    slug: "start",
    name: "Start",
    maxRunning: 1,
    maxStored: 3,
    driveQuotaBytes: 2n * GIB,
    ramMb: 1024,
    cpuMillis: 500,
    cpuBurstMillis: 1000,
    idleStopSeconds: 1800,
    allowAlwaysOn: false,
  },
  {
    slug: "plus",
    name: "Plus",
    maxRunning: 2,
    maxStored: 6,
    driveQuotaBytes: 10n * GIB,
    ramMb: 2048,
    cpuMillis: 1000,
    cpuBurstMillis: 2000,
    idleStopSeconds: 7200,
    allowAlwaysOn: false,
  },
  {
    slug: "pro",
    name: "Pro",
    maxRunning: 4,
    maxStored: 15,
    driveQuotaBytes: 50n * GIB,
    ramMb: 4096,
    cpuMillis: 2000,
    cpuBurstMillis: 4000,
    idleStopSeconds: 28800,
    allowAlwaysOn: false,
  },
  {
    slug: "max",
    name: "Max",
    maxRunning: 10,
    maxStored: 50,
    driveQuotaBytes: 250n * GIB,
    ramMb: 8192,
    cpuMillis: 4000,
    cpuBurstMillis: 8000,
    idleStopSeconds: 0,
    allowAlwaysOn: true,
  },
] as const;

export const PLAN_BY_SLUG: Record<PlanSlug, PlanSpec> = {
  start: PLAN_DEFINITIONS[0]!,
  plus: PLAN_DEFINITIONS[1]!,
  pro: PLAN_DEFINITIONS[2]!,
  max: PLAN_DEFINITIONS[3]!,
};

function toNonNegativeBigInt(value: number | bigint, label: string): bigint {
  if (typeof value === "bigint") {
    if (value < 0n) {
      throw new RangeError(`${label} must be non-negative`);
    }
    return value;
  }
  if (!Number.isFinite(value) || value < 0) {
    throw new RangeError(`${label} must be a finite non-negative number`);
  }
  return BigInt(Math.floor(value));
}

export function resolveEffectivePlan(entitlement: EffectiveEntitlement): PlanSpec {
  const o = entitlement.overrides;
  if (!o) {
    return entitlement.plan;
  }
  return {
    ...entitlement.plan,
    maxRunning: o.maxRunning ?? entitlement.plan.maxRunning,
    maxStored: o.maxStored ?? entitlement.plan.maxStored,
    driveQuotaBytes:
      o.driveQuotaBytes !== undefined
        ? toNonNegativeBigInt(o.driveQuotaBytes, "override.driveQuotaBytes")
        : entitlement.plan.driveQuotaBytes,
    ramMb: o.ramMb ?? entitlement.plan.ramMb,
    cpuMillis: o.cpuMillis ?? entitlement.plan.cpuMillis,
    cpuBurstMillis: o.cpuBurstMillis ?? entitlement.plan.cpuBurstMillis,
    idleStopSeconds: o.idleStopSeconds ?? entitlement.plan.idleStopSeconds,
    allowAlwaysOn: o.allowAlwaysOn ?? entitlement.plan.allowAlwaysOn,
  };
}

export function canCreateSandbox(
  entitlement: EffectiveEntitlement,
  currentStored: number,
): EntitlementDecision {
  if (entitlement.quotaState === "blocked_100") {
    return {
      allowed: false,
      code: "quota_exceeded",
      planSlug: entitlement.plan.slug,
      current: currentStored,
      limit: resolveEffectivePlan(entitlement).maxStored,
      message:
        "Storage quota reached (100%). New sandboxes are soft-blocked; existing data is preserved.",
    };
  }
  const effective = resolveEffectivePlan(entitlement);
  if (currentStored >= effective.maxStored) {
    return {
      allowed: false,
      code: "sandbox_limit_exceeded",
      planSlug: effective.slug,
      current: currentStored,
      limit: effective.maxStored,
      message: `${effective.name} plan allows up to ${effective.maxStored} stored sandboxes (currently ${currentStored}).`,
    };
  }
  return { allowed: true };
}

export function canStartSandbox(
  entitlement: EffectiveEntitlement,
  currentRunning: number,
): EntitlementDecision {
  const effective = resolveEffectivePlan(entitlement);
  if (currentRunning >= effective.maxRunning) {
    return {
      allowed: false,
      code: "running_limit_exceeded",
      planSlug: effective.slug,
      current: currentRunning,
      limit: effective.maxRunning,
      message: `${effective.name} plan allows up to ${effective.maxRunning} running sandboxes (currently ${currentRunning}).`,
    };
  }
  return { allowed: true };
}

/**
 * Zero-data-loss quota ladder:
 *   < 80%  -> ok
 *   >= 80% -> warn_80 (UI/event warning)
 *   >= 95% -> warn_95 (notification)
 *   >= 100% -> blocked_100 (soft-block new writes; NEVER auto-delete user data)
 *
 * Uses BigInt cross-multiplication for threshold comparisons to eliminate
 * floating-point boundary drift.
 */
export function evaluateQuotaLadder(
  usedBytes: number | bigint,
  quotaBytes: number | bigint,
): QuotaLadderResult {
  const used = toNonNegativeBigInt(usedBytes, "usedBytes");
  const quota = toNonNegativeBigInt(quotaBytes, "quotaBytes");

  if (quota === 0n) {
    return { state: "blocked_100", pct: 100, softBlocked: true };
  }

  // Exact percentage rounded to 2 decimal places for display.
  const pct = Number((used * 10_000n) / quota) / 100;

  if (used * 100n >= quota * 100n) {
    return { state: "blocked_100", pct, softBlocked: true };
  }
  if (used * 100n >= quota * 95n) {
    return { state: "warn_95", pct, softBlocked: false };
  }
  if (used * 100n >= quota * 80n) {
    return { state: "warn_80", pct, softBlocked: false };
  }
  return { state: "ok", pct, softBlocked: false };
}

/**
 * Total Used = Drive files + Drive blobs + sandbox_home + system_diff + checkpoints_unique.
 * `sharedBaseBytes` is informational only and NEVER billed.
 */
export function computeTotalUsedBytes(usage: StorageUsageBreakdown): bigint {
  return (
    toNonNegativeBigInt(usage.driveBytes, "driveBytes") +
    toNonNegativeBigInt(usage.driveBlobsBytes ?? 0n, "driveBlobsBytes") +
    toNonNegativeBigInt(usage.homeBytes, "homeBytes") +
    toNonNegativeBigInt(usage.systemDiffBytes, "systemDiffBytes") +
    toNonNegativeBigInt(usage.checkpointsUniqueBytes, "checkpointsUniqueBytes")
  );
}

/**
 * Converts a Hearth PlanSpec into Strata API numeric `limits` and `idle_policy`.
 */
export function planToStrataLimits(plan: PlanSpec): StrataPlanPayload {
  const diskMb = Number(plan.driveQuotaBytes / (1024n * 1024n));
  const stopAfterS = plan.allowAlwaysOn ? plan.idleStopSeconds : Math.max(plan.idleStopSeconds, 60);
  return {
    limits: {
      memory_mb: plan.ramMb,
      cpu_millis: plan.cpuMillis,
      cpu_burst_millis: plan.cpuBurstMillis,
      pids: DEFAULT_PIDS_LIMIT,
      disk_mb: diskMb,
    },
    idle_policy: {
      stop_after_s: stopAfterS,
      freeze_after_s: stopAfterS === 0 ? 0 : stopAfterS + DEFAULT_FREEZE_GRACE_SECONDS,
      evict_after_s: stopAfterS === 0 ? 0 : Math.max(DEFAULT_EVICT_AFTER_SECONDS, stopAfterS * 2),
    },
  };
}
