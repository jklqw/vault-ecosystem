import {
  computeTotalUsedBytes,
  evaluateQuotaLadder,
  type PlanSpec,
  type QuotaState,
} from "@ide/contracts";
import type { HearthStrataClient } from "./strata-client.js";

export interface DriveBlobUsage {
  bytes: number;
  count: number;
}

export interface DriveUsageFetcher {
  fetchBlobUsage(ownerId: string): Promise<DriveBlobUsage>;
}

export class HttpDriveUsageFetcher implements DriveUsageFetcher {
  private readonly baseUrl: string;
  private readonly token: string;
  private readonly fetchImpl: typeof globalThis.fetch;

  constructor(opts: {
    driveApiUrl: string;
    driveServiceToken: string;
    fetchImpl?: typeof globalThis.fetch | undefined;
  }) {
    this.baseUrl = opts.driveApiUrl.replace(/\/+$/, "");
    this.token = opts.driveServiceToken;
    this.fetchImpl = opts.fetchImpl ?? globalThis.fetch;
  }

  async fetchBlobUsage(ownerId: string): Promise<DriveBlobUsage> {
    const res = await this.fetchImpl(`${this.baseUrl}/v1/blobs:usage`, {
      method: "GET",
      headers: {
        Authorization: `Bearer ${this.token}`,
        "X-Strata-Owner": ownerId,
      },
      signal: AbortSignal.timeout(5_000),
    });
    if (!res.ok) {
      throw new Error(`Drive usage HTTP ${res.status}`);
    }
    const body = (await res.json()) as { bytes?: unknown; count?: unknown };
    return {
      bytes: typeof body.bytes === "number" ? body.bytes : 0,
      count: typeof body.count === "number" ? body.count : 0,
    };
  }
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
    /** Informational only — NEVER billed or counted toward quota. */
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

export async function aggregateUserUsage(deps: {
  userId: string;
  plan: PlanSpec;
  driveFilesBytes?: number | undefined;
  driveUsageFetcher?: DriveUsageFetcher | undefined;
  strata?: Pick<HearthStrataClient, "getOwnerUsage"> | undefined;
}): Promise<UnifiedUsageReport> {
  const unavailableSources: string[] = [];
  let driveBlobsBytes = 0;
  let driveBlobsCount = 0;
  let homeBytes = 0;
  let systemDiffBytes = 0;
  let checkpointsUniqueBytes = 0;
  let sharedBaseBytes = 0;

  const [driveResult, strataResult] = await Promise.allSettled([
    deps.driveUsageFetcher
      ? deps.driveUsageFetcher.fetchBlobUsage(deps.userId)
      : Promise.resolve({ bytes: 0, count: 0 }),
    deps.strata ? deps.strata.getOwnerUsage(deps.userId) : Promise.resolve(null),
  ]);

  if (driveResult.status === "fulfilled") {
    driveBlobsBytes = driveResult.value.bytes;
    driveBlobsCount = driveResult.value.count;
  } else {
    unavailableSources.push("drive");
  }

  if (strataResult.status === "fulfilled" && strataResult.value !== null) {
    homeBytes = strataResult.value.home_bytes;
    systemDiffBytes = strataResult.value.system_diff_bytes;
    checkpointsUniqueBytes = strataResult.value.checkpoints_unique_bytes;
    for (const sbx of strataResult.value.sandboxes ?? []) {
      sharedBaseBytes += sbx.shared_base_bytes ?? 0;
    }
  } else if (strataResult.status === "rejected") {
    unavailableSources.push("strata");
  }

  const driveFilesBytes = deps.driveFilesBytes ?? 0;
  const totalUsedBig = computeTotalUsedBytes({
    driveBytes: driveFilesBytes,
    driveBlobsBytes,
    homeBytes,
    systemDiffBytes,
    checkpointsUniqueBytes,
    sharedBaseBytes, // explicitly excluded from billable sum
  });
  const ladder = evaluateQuotaLadder(totalUsedBig, deps.plan.driveQuotaBytes);

  return {
    plan: {
      slug: deps.plan.slug,
      name: deps.plan.name,
      maxRunning: deps.plan.maxRunning,
      maxStored: deps.plan.maxStored,
      driveQuotaBytes: Number(deps.plan.driveQuotaBytes),
      ramMb: deps.plan.ramMb,
      cpuMillis: deps.plan.cpuMillis,
      cpuBurstMillis: deps.plan.cpuBurstMillis,
      idleStopSeconds: deps.plan.idleStopSeconds,
      allowAlwaysOn: deps.plan.allowAlwaysOn,
    },
    storage: {
      driveFilesBytes,
      driveBlobsBytes,
      driveBlobsCount,
      homeBytes,
      systemDiffBytes,
      checkpointsUniqueBytes,
      sharedBaseBytes,
      totalUsedBytes: Number(totalUsedBig),
      quotaBytes: Number(deps.plan.driveQuotaBytes),
    },
    quota: ladder,
    degraded: unavailableSources.length > 0,
    unavailableSources,
  };
}
