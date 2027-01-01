import { describe, expect, it } from "vitest";
import {
  PLAN_BY_SLUG,
  PLAN_DEFINITIONS,
  canCreateSandbox,
  canStartSandbox,
  computeTotalUsedBytes,
  evaluateQuotaLadder,
  planToStrataLimits,
} from "./plans.js";

const GIB = 1024n * 1024n * 1024n;

describe("PLAN_DEFINITIONS", () => {
  it("defines Start, Plus, Pro, and Max plans with exact quotas and limits", () => {
    expect(PLAN_DEFINITIONS.map((p) => p.slug)).toEqual(["start", "plus", "pro", "max"]);

    expect(PLAN_BY_SLUG.start).toMatchObject({
      maxRunning: 1,
      maxStored: 3,
      driveQuotaBytes: 2n * GIB,
      ramMb: 1024,
      cpuMillis: 500,
      cpuBurstMillis: 1000,
      idleStopSeconds: 1800,
      allowAlwaysOn: false,
    });

    expect(PLAN_BY_SLUG.plus).toMatchObject({
      maxRunning: 2,
      maxStored: 6,
      driveQuotaBytes: 10n * GIB,
      ramMb: 2048,
      cpuMillis: 1000,
      cpuBurstMillis: 2000,
      idleStopSeconds: 7200,
      allowAlwaysOn: false,
    });

    expect(PLAN_BY_SLUG.pro).toMatchObject({
      maxRunning: 4,
      maxStored: 15,
      driveQuotaBytes: 50n * GIB,
      ramMb: 4096,
      cpuMillis: 2000,
      cpuBurstMillis: 4000,
      idleStopSeconds: 28800,
      allowAlwaysOn: false,
    });

    expect(PLAN_BY_SLUG.max).toMatchObject({
      maxRunning: 10,
      maxStored: 50,
      driveQuotaBytes: 250n * GIB,
      ramMb: 8192,
      cpuMillis: 4000,
      cpuBurstMillis: 8000,
      idleStopSeconds: 0,
      allowAlwaysOn: true,
    });
  });
});

describe("entitlement checks", () => {
  it("enforces maxStored in canCreateSandbox", () => {
    expect(canCreateSandbox({ plan: PLAN_BY_SLUG.start }, 0)).toEqual({ allowed: true });
    expect(canCreateSandbox({ plan: PLAN_BY_SLUG.start }, 2)).toEqual({ allowed: true });
    expect(canCreateSandbox({ plan: PLAN_BY_SLUG.start }, 3)).toMatchObject({
      allowed: false,
      code: "sandbox_limit_exceeded",
      planSlug: "start",
      current: 3,
      limit: 3,
    });
  });

  it("soft-blocks sandbox creation when quotaState is blocked_100", () => {
    expect(
      canCreateSandbox({ plan: PLAN_BY_SLUG.max, quotaState: "blocked_100" }, 0),
    ).toMatchObject({
      allowed: false,
      code: "quota_exceeded",
      planSlug: "max",
    });
  });

  it("enforces maxRunning in canStartSandbox", () => {
    expect(canStartSandbox({ plan: PLAN_BY_SLUG.plus }, 1)).toEqual({ allowed: true });
    expect(canStartSandbox({ plan: PLAN_BY_SLUG.plus }, 2)).toMatchObject({
      allowed: false,
      code: "running_limit_exceeded",
      planSlug: "plus",
      current: 2,
      limit: 2,
    });
  });

  it("respects plan overrides", () => {
    expect(
      canCreateSandbox({ plan: PLAN_BY_SLUG.start, overrides: { maxStored: 5 } }, 4),
    ).toEqual({ allowed: true });
    expect(
      canStartSandbox({ plan: PLAN_BY_SLUG.start, overrides: { maxRunning: 2 } }, 1),
    ).toEqual({ allowed: true });
  });
});

describe("evaluateQuotaLadder", () => {
  const quota = 1000n;

  it.each([
    [0n, "ok", 0, false],
    [799n, "ok", 79.9, false],
    [800n, "warn_80", 80, false],
    [949n, "warn_80", 94.9, false],
    [950n, "warn_95", 95, false],
    [999n, "warn_95", 99.9, false],
    [1000n, "blocked_100", 100, true],
    [1050n, "blocked_100", 105, true],
  ] as const)("classifies %s/%s as %s (%s%%, softBlocked=%s)", (used, state, pct, softBlocked) => {
    expect(evaluateQuotaLadder(used, quota)).toEqual({ state, pct, softBlocked });
  });

  it("handles 250 GiB Max plan quotas without precision loss", () => {
    const maxQuota = PLAN_BY_SLUG.max.driveQuotaBytes;
    const eightyPct = (maxQuota * 80n) / 100n;
    expect(evaluateQuotaLadder(eightyPct - 1n, maxQuota).state).toBe("ok");
    expect(evaluateQuotaLadder(eightyPct, maxQuota).state).toBe("warn_80");
    expect(evaluateQuotaLadder(maxQuota - 1n, maxQuota).state).toBe("warn_95");
    expect(evaluateQuotaLadder(maxQuota, maxQuota).state).toBe("blocked_100");
  });

  it("fails closed on zero quota and rejects negative inputs", () => {
    expect(evaluateQuotaLadder(0n, 0n)).toEqual({
      state: "blocked_100",
      pct: 100,
      softBlocked: true,
    });
    expect(() => evaluateQuotaLadder(-1n, 100n)).toThrow(RangeError);
    expect(() => evaluateQuotaLadder(10n, -1n)).toThrow(RangeError);
  });
});

describe("computeTotalUsedBytes", () => {
  it("sums billable buckets including driveBlobsBytes and explicitly excludes sharedBaseBytes", () => {
    const total = computeTotalUsedBytes({
      driveBytes: 100n,
      driveBlobsBytes: 25n,
      homeBytes: 250n,
      systemDiffBytes: 50n,
      checkpointsUniqueBytes: 75n,
      sharedBaseBytes: 9_000_000_000n,
    });
    expect(total).toBe(500n);
  });
});

describe("planToStrataLimits", () => {
  it("maps Start plan to Strata numeric limits and idle policy", () => {
    expect(planToStrataLimits(PLAN_BY_SLUG.start)).toEqual({
      limits: {
        memory_mb: 1024,
        cpu_millis: 500,
        cpu_burst_millis: 1000,
        pids: 512,
        disk_mb: 2048,
      },
      idle_policy: {
        stop_after_s: 1800,
        freeze_after_s: 2100,
        evict_after_s: 86400,
      },
    });
  });

  it("maps Max plan always-on policy cleanly", () => {
    expect(planToStrataLimits(PLAN_BY_SLUG.max)).toEqual({
      limits: {
        memory_mb: 8192,
        cpu_millis: 4000,
        cpu_burst_millis: 8000,
        pids: 512,
        disk_mb: 256000,
      },
      idle_policy: {
        stop_after_s: 0,
        freeze_after_s: 0,
        evict_after_s: 0,
      },
    });
  });
});
