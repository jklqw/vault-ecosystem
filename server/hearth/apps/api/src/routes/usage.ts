import type { FastifyInstance } from "fastify";
import { computeTotalUsedBytes, resolveEffectivePlan } from "@ide/contracts";
import { AppError } from "../lib/errors.js";
import {
  HttpDriveUsageFetcher,
  aggregateUserUsage,
  type DriveUsageFetcher,
} from "../services/usage-aggregator.js";
import { loadUserEntitlement } from "./sandboxes.js";

export interface UsageRouteOptions {
  driveUsageFetcher?: DriveUsageFetcher | undefined;
}

function requireStrata(app: FastifyInstance) {
  if (!app.strata) {
    throw new AppError(503, "strata_unconfigured", "Sandbox engine is not configured");
  }
  return app.strata;
}

async function getOwnedSandbox(app: FastifyInstance, id: string, ownerId: string) {
  const record = await app.prisma.sandboxRecord.findFirst({
    where: { id, ownerId, deletedAt: null },
  });
  if (!record) {
    throw AppError.notFound("SANDBOX_NOT_FOUND", "Sandbox not found");
  }
  return record;
}

export async function usageRoutes(
  app: FastifyInstance,
  opts: UsageRouteOptions = {},
): Promise<void> {
  function resolveDriveFetcher(): DriveUsageFetcher | undefined {
    if (opts.driveUsageFetcher) return opts.driveUsageFetcher;
    if (app.driveUsageFetcher) return app.driveUsageFetcher;
    if (app.env.DRIVE_API_URL && app.env.DRIVE_SERVICE_TOKEN) {
      return new HttpDriveUsageFetcher({
        driveApiUrl: app.env.DRIVE_API_URL,
        driveServiceToken: app.env.DRIVE_SERVICE_TOKEN,
      });
    }
    return undefined;
  }

  app.get("/api/v1/usage", { preHandler: [app.requireAuth] }, async (request) => {
    const user = request.user!;
    const entitlement = await loadUserEntitlement(app, user.id);
    const effectivePlan = resolveEffectivePlan(entitlement);

    return aggregateUserUsage({
      userId: user.id,
      plan: effectivePlan,
      driveUsageFetcher: resolveDriveFetcher(),
      strata: app.strata,
    });
  });

  app.get(
    "/api/v1/sandboxes/:id/stats",
    { preHandler: [app.requireAuth] },
    async (request) => {
      const user = request.user!;
      const strata = requireStrata(app);
      const { id } = request.params as { id: string };
      const { history } = request.query as { history?: string };
      const record = await getOwnedSandbox(app, id, user.id);
      return strata.getSandboxStats(record.strataSandboxId, history === "true");
    },
  );

  app.get(
    "/api/v1/sandboxes/:id/usage",
    { preHandler: [app.requireAuth] },
    async (request) => {
      const user = request.user!;
      const strata = requireStrata(app);
      const { id } = request.params as { id: string };
      const record = await getOwnedSandbox(app, id, user.id);
      const usage = await strata.getSandboxUsage(record.strataSandboxId);
      const billable = computeTotalUsedBytes({
        driveBytes: 0,
        homeBytes: usage.home_bytes,
        systemDiffBytes: usage.system_diff_bytes,
        checkpointsUniqueBytes: usage.checkpoints_unique_bytes,
        sharedBaseBytes: usage.shared_base_bytes,
      });
      return {
        sandboxId: record.id,
        strataSandboxId: record.strataSandboxId,
        homeBytes: usage.home_bytes,
        systemDiffBytes: usage.system_diff_bytes,
        checkpointsUniqueBytes: usage.checkpoints_unique_bytes,
        sharedBaseBytes: usage.shared_base_bytes ?? 0,
        totalBillableBytes: Number(billable),
      };
    },
  );

  app.get(
    "/api/v1/sandboxes/:id/oom",
    { preHandler: [app.requireAuth] },
    async (request) => {
      const user = request.user!;
      const strata = requireStrata(app);
      const { id } = request.params as { id: string };
      const record = await getOwnedSandbox(app, id, user.id);
      return strata.listOOMEvents(record.strataSandboxId);
    },
  );
}
