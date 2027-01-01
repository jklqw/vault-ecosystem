import type { FastifyInstance } from "fastify";
import type { SandboxRecord } from "@prisma/client";
import {
  CreateSandboxSchema,
  PLAN_BY_SLUG,
  UpdateSandboxSchema,
  canCreateSandbox,
  canStartSandbox,
  deriveSandboxUsername,
  planToStrataLimits,
  resolveEffectivePlan,
  type EffectiveEntitlement,
  type EntitlementOverrides,
  type PlanSlug,
  type PlanSpec,
  type QuotaState,
  type SandboxSummary,
} from "@ide/contracts";
import { AppError } from "../lib/errors.js";
import { audit } from "../services/audit.js";
import { RedisWakeLock, ensureSandboxRunning } from "../services/wake-orchestrator.js";

function toSandboxSummary(record: SandboxRecord): SandboxSummary {
  return {
    id: record.id,
    strataSandboxId: record.strataSandboxId,
    name: record.name,
    username: record.username,
    image: record.image,
    toolchains: Array.isArray(record.toolchainsJson)
      ? (record.toolchainsJson as unknown[]).filter((t): t is string => typeof t === "string")
      : [],
    state: record.state,
    keepAlive: record.keepAlive,
    driveFolderId: record.driveFolderId,
    lastActivityAt: record.lastActivityAt.toISOString(),
    createdAt: record.createdAt.toISOString(),
    updatedAt: record.updatedAt.toISOString(),
  };
}

function toPlanSpec(plan: {
  slug: string;
  name: string;
  maxRunning: number;
  maxStored: number;
  driveQuotaBytes: bigint;
  ramMb: number;
  cpuMillis: number;
  cpuBurstMillis: number;
  idleStopSeconds: number;
  allowAlwaysOn: boolean;
}): PlanSpec {
  const slug = (plan.slug in PLAN_BY_SLUG ? plan.slug : "start") as PlanSlug;
  return {
    slug,
    name: plan.name,
    maxRunning: plan.maxRunning,
    maxStored: plan.maxStored,
    driveQuotaBytes: plan.driveQuotaBytes,
    ramMb: plan.ramMb,
    cpuMillis: plan.cpuMillis,
    cpuBurstMillis: plan.cpuBurstMillis,
    idleStopSeconds: plan.idleStopSeconds,
    allowAlwaysOn: plan.allowAlwaysOn,
  };
}

export async function loadUserEntitlement(
  app: FastifyInstance,
  userId: string,
): Promise<EffectiveEntitlement> {
  const row = await app.prisma.userEntitlement.findUnique({
    where: { userId },
    include: { plan: true },
  });
  if (!row) {
    return { plan: PLAN_BY_SLUG.start, quotaState: "ok" };
  }
  const overrides =
    row.overrideJson && typeof row.overrideJson === "object"
      ? (row.overrideJson as EntitlementOverrides)
      : undefined;
  return {
    plan: toPlanSpec(row.plan),
    overrides,
    quotaState: row.quotaState as QuotaState,
  };
}

function requireStrata(app: FastifyInstance) {
  if (!app.strata) {
    throw new AppError(503, "strata_unconfigured", "Sandbox engine is not configured");
  }
  return app.strata;
}

async function getOwnedSandbox(
  app: FastifyInstance,
  id: string,
  ownerId: string,
): Promise<SandboxRecord> {
  const record = await app.prisma.sandboxRecord.findFirst({
    where: { id, ownerId, deletedAt: null },
  });
  if (!record) {
    throw AppError.notFound("SANDBOX_NOT_FOUND", "Sandbox not found");
  }
  return record;
}

export async function sandboxRoutes(app: FastifyInstance): Promise<void> {
  app.get("/api/v1/sandboxes", { preHandler: [app.requireAuth] }, async (request) => {
    const user = request.user!;
    const rows = await app.prisma.sandboxRecord.findMany({
      where: { ownerId: user.id, deletedAt: null },
      orderBy: { createdAt: "desc" },
    });
    return { sandboxes: rows.map(toSandboxSummary) };
  });

  app.post("/api/v1/sandboxes", { preHandler: [app.requireAuth] }, async (request, reply) => {
    const user = request.user!;
    const strata = requireStrata(app);
    const input = CreateSandboxSchema.parse(request.body);

    const entitlement = await loadUserEntitlement(app, user.id);
    const currentStored = await app.prisma.sandboxRecord.count({
      where: { ownerId: user.id, deletedAt: null },
    });

    const decision = canCreateSandbox(entitlement, currentStored);
    if (!decision.allowed) {
      if (decision.code === "quota_exceeded") {
        throw new AppError(507, "quota_exceeded", decision.message, {
          planSlug: decision.planSlug,
          current: decision.current,
          limit: decision.limit,
        });
      }
      throw new AppError(403, "plan_limit_exceeded", decision.message, {
        planSlug: decision.planSlug,
        current: decision.current,
        limit: decision.limit,
        upgradeRequired: true,
      });
    }

    const effectivePlan = resolveEffectivePlan(entitlement);
    const existingName = await app.prisma.sandboxRecord.findFirst({
      where: { ownerId: user.id, name: input.name, deletedAt: null },
    });
    if (existingName) {
      throw AppError.conflict("SANDBOX_NAME_EXISTS", `Sandbox '${input.name}' already exists`);
    }

    const username = deriveSandboxUsername(user.displayName || user.email);
    const strataSpec = planToStrataLimits(effectivePlan);
    const keepAlive = effectivePlan.allowAlwaysOn ? input.keepAlive : false;

    let resolvedImage = input.image;
    let templateVersionMeta:
      | { templateVersionId: string; templateSlug: string; templateVersion: string }
      | undefined;

    if (input.templateVersionId) {
      const version = await app.prisma.templateVersion.findUnique({
        where: { id: input.templateVersionId },
        include: { template: true },
      });
      const accessible =
        version !== null &&
        version.status === "PUBLISHED" &&
        version.template.status === "PUBLISHED" &&
        (version.template.visibility === "GLOBAL" || version.template.ownerId === user.id);

      if (!accessible) {
        throw AppError.notFound("TEMPLATE_VERSION_NOT_FOUND", "Template version not found");
      }
      resolvedImage = version.strataImageRef;
      templateVersionMeta = {
        templateVersionId: version.id,
        templateSlug: version.template.slug,
        templateVersion: version.version,
      };
    }

    const remote = await strata.createSandbox({
      owner_id: user.id,
      name: input.name,
      username,
      image: resolvedImage,
      toolchains: input.toolchains,
      limits: strataSpec.limits,
      idle_policy: strataSpec.idle_policy,
      keep_alive: keepAlive,
    });

    const created = await app.prisma.sandboxRecord.create({
      data: {
        ownerId: user.id,
        strataSandboxId: remote.id,
        name: input.name,
        username,
        image: resolvedImage,
        toolchainsJson: input.toolchains,
        state: remote.state,
        keepAlive,
        lastActivityAt: new Date(),
      },
    });

    await audit(app.prisma, {
      action: "sandbox.create",
      outcome: "success",
      userId: user.id,
      requestId: request.id,
      metadata: {
        sandboxId: created.id,
        strataSandboxId: created.strataSandboxId,
        name: created.name,
        planSlug: effectivePlan.slug,
        ...(templateVersionMeta ?? {}),
      },
    });

    return reply.status(201).send(toSandboxSummary(created));
  });

  app.get("/api/v1/sandboxes/:id", { preHandler: [app.requireAuth] }, async (request) => {
    const user = request.user!;
    const { id } = request.params as { id: string };
    const record = await getOwnedSandbox(app, id, user.id);
    return toSandboxSummary(record);
  });

  app.patch("/api/v1/sandboxes/:id", { preHandler: [app.requireAuth] }, async (request) => {
    const user = request.user!;
    const strata = requireStrata(app);
    const { id } = request.params as { id: string };
    const input = UpdateSandboxSchema.parse(request.body);
    const record = await getOwnedSandbox(app, id, user.id);

    const entitlement = await loadUserEntitlement(app, user.id);
    const effectivePlan = resolveEffectivePlan(entitlement);
    const baseSpec = planToStrataLimits(effectivePlan);

    if (input.name && input.name !== record.name) {
      const dup = await app.prisma.sandboxRecord.findFirst({
        where: { ownerId: user.id, name: input.name, deletedAt: null },
      });
      if (dup) {
        throw AppError.conflict("SANDBOX_NAME_EXISTS", `Sandbox '${input.name}' already exists`);
      }
    }

    if (input.keepAlive === true && !effectivePlan.allowAlwaysOn) {
      throw AppError.forbidden(
        "plan_limit_exceeded",
        `${effectivePlan.name} plan does not allow always-on sandboxes`,
      );
    }

    let idleStop = baseSpec.idle_policy.stop_after_s;
    if (input.idleStopSeconds !== undefined) {
      if (!effectivePlan.allowAlwaysOn) {
        if (input.idleStopSeconds === 0 || input.idleStopSeconds > effectivePlan.idleStopSeconds) {
          throw AppError.forbidden(
            "plan_limit_exceeded",
            `${effectivePlan.name} plan limits auto-stop to ${effectivePlan.idleStopSeconds}s`,
          );
        }
      }
      idleStop = input.idleStopSeconds;
    }

    const updatedRemote = await strata.updateSandbox(record.strataSandboxId, {
      ...(input.name !== undefined ? { name: input.name } : {}),
      ...(input.toolchains !== undefined ? { toolchains: input.toolchains } : {}),
      ...(input.keepAlive !== undefined ? { keep_alive: input.keepAlive } : {}),
      limits: baseSpec.limits,
      idle_policy: {
        ...baseSpec.idle_policy,
        stop_after_s: idleStop,
      },
    });

    const updated = await app.prisma.sandboxRecord.update({
      where: { id: record.id },
      data: {
        ...(input.name !== undefined ? { name: input.name } : {}),
        ...(input.toolchains !== undefined ? { toolchainsJson: input.toolchains } : {}),
        ...(input.keepAlive !== undefined ? { keepAlive: input.keepAlive } : {}),
        state: updatedRemote.state,
        lastActivityAt: new Date(),
      },
    });

    await audit(app.prisma, {
      action: "sandbox.update",
      outcome: "success",
      userId: user.id,
      requestId: request.id,
      metadata: { sandboxId: updated.id, name: updated.name },
    });

    return toSandboxSummary(updated);
  });

  app.delete("/api/v1/sandboxes/:id", { preHandler: [app.requireAuth] }, async (request, reply) => {
    const user = request.user!;
    const strata = requireStrata(app);
    const { id } = request.params as { id: string };
    const { purge } = request.query as { purge?: string };
    const record = await getOwnedSandbox(app, id, user.id);

    await strata.deleteSandbox(record.strataSandboxId, purge === "true");
    await app.prisma.sandboxRecord.update({
      where: { id: record.id },
      data: { deletedAt: new Date(), state: "deleted" },
    });

    await audit(app.prisma, {
      action: "sandbox.delete",
      outcome: "success",
      userId: user.id,
      requestId: request.id,
      metadata: { sandboxId: record.id, purge: purge === "true" },
    });

    return reply.status(204).send();
  });

  // ---- Lifecycle Actions (H020) ----

  type LifecycleAction =
    | "start"
    | "stop"
    | "restart"
    | "pause"
    | "resume"
    | "evict"
    | "hydrate";

  const ACTIVE_RUNNING_STATES = ["running", "starting"];

  async function runLifecycleAction(
    request: { user?: { id: string }; id: string; params: unknown },
    action: LifecycleAction,
    enforceRunningCap: boolean,
  ): Promise<SandboxSummary> {
    const user = request.user!;
    const strata = requireStrata(app);
    const { id } = request.params as { id: string };
    const record = await getOwnedSandbox(app, id, user.id);

    if (enforceRunningCap) {
      const entitlement = await loadUserEntitlement(app, user.id);
      const runningRows = await app.prisma.sandboxRecord.findMany({
        where: {
          ownerId: user.id,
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
    }

    const remote = await (() => {
      switch (action) {
        case "start":
          return strata.startSandbox(record.strataSandboxId);
        case "stop":
          return strata.stopSandbox(record.strataSandboxId);
        case "restart":
          return strata.restartSandbox(record.strataSandboxId);
        case "pause":
          return strata.pauseSandbox(record.strataSandboxId);
        case "resume":
          return strata.resumeSandbox(record.strataSandboxId);
        case "evict":
          return strata.evictSandbox(record.strataSandboxId);
        case "hydrate":
          return strata.hydrateSandbox(record.strataSandboxId);
      }
    })();

    const updated = await app.prisma.sandboxRecord.update({
      where: { id: record.id },
      data: {
        state: remote.state,
        lastActivityAt: new Date(),
      },
    });

    await audit(app.prisma, {
      action: `sandbox.${action}`,
      outcome: "success",
      userId: user.id,
      requestId: request.id,
      metadata: {
        sandboxId: updated.id,
        strataSandboxId: updated.strataSandboxId,
        previousState: record.state,
        state: updated.state,
      },
    });

    return toSandboxSummary(updated);
  }

  for (const action of [
    "start",
    "stop",
    "restart",
    "pause",
    "resume",
    "evict",
    "hydrate",
  ] as const) {
    app.post(
      `/api/v1/sandboxes/:id/${action}`,
      { preHandler: [app.requireAuth] },
      async (request) => runLifecycleAction(request, action, action === "start" || action === "resume"),
    );
  }

  // Wake-on-use orchestrator endpoint (H021): cold -> hydrate -> start -> ready.
  app.post("/api/v1/sandboxes/:id/wake", { preHandler: [app.requireAuth] }, async (request) => {
    const user = request.user!;
    const strata = requireStrata(app);
    const { id } = request.params as { id: string };
    const result = await ensureSandboxRunning(
      {
        prisma: app.prisma,
        strata,
        lock: new RedisWakeLock(app.redis),
        loadEntitlement: (userId) => loadUserEntitlement(app, userId),
        requestId: request.id,
        onWakeMetric: (outcome, durationSeconds) =>
          app.metrics.recordSandboxWake(outcome, durationSeconds),
      },
      { userId: user.id, sandboxId: id },
    );
    return { ...toSandboxSummary(result.record), wakeRole: result.role };
  });
}
