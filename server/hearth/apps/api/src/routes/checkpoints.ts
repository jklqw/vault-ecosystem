import type { FastifyInstance } from "fastify";
import { CloneSandboxSchema, CreateCheckpointSchema, canCreateSandbox } from "@ide/contracts";
import { AppError } from "../lib/errors.js";
import { audit } from "../services/audit.js";
import { loadUserEntitlement } from "./sandboxes.js";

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

export async function checkpointRoutes(app: FastifyInstance): Promise<void> {
  app.post(
    "/api/v1/sandboxes/:id/checkpoints",
    { preHandler: [app.requireAuth] },
    async (request, reply) => {
      const user = request.user!;
      const strata = requireStrata(app);
      const { id } = request.params as { id: string };
      const input = CreateCheckpointSchema.parse(request.body ?? {});
      const record = await getOwnedSandbox(app, id, user.id);

      const entitlement = await loadUserEntitlement(app, user.id);
      if (entitlement.quotaState === "blocked_100") {
        throw new AppError(
          507,
          "quota_exceeded",
          "Storage quota reached (100%). New checkpoints are soft-blocked; existing data is preserved.",
        );
      }

      const job = await strata.createCheckpoint(record.strataSandboxId, {
        scope: input.scope,
        kind: input.kind,
        mode: input.mode,
        ...(input.label !== undefined ? { label: input.label } : {}),
      });

      await audit(app.prisma, {
        action: "checkpoint.create",
        outcome: "success",
        userId: user.id,
        requestId: request.id,
        metadata: { sandboxId: record.id, jobId: job.job_id, scope: input.scope },
      });

      return reply.status(202).send({ jobId: job.job_id });
    },
  );

  app.get(
    "/api/v1/sandboxes/:id/checkpoints",
    { preHandler: [app.requireAuth] },
    async (request) => {
      const user = request.user!;
      const strata = requireStrata(app);
      const { id } = request.params as { id: string };
      const record = await getOwnedSandbox(app, id, user.id);
      const checkpoints = await strata.listCheckpoints(record.strataSandboxId);
      return { checkpoints };
    },
  );

  app.post(
    "/api/v1/sandboxes/:id/checkpoints/:checkpointId/restore",
    { preHandler: [app.requireAuth] },
    async (request, reply) => {
      const user = request.user!;
      const strata = requireStrata(app);
      const { id, checkpointId } = request.params as { id: string; checkpointId: string };
      const record = await getOwnedSandbox(app, id, user.id);

      const job = await strata.restoreCheckpoint(record.strataSandboxId, checkpointId);
      await audit(app.prisma, {
        action: "checkpoint.restore",
        outcome: "success",
        userId: user.id,
        requestId: request.id,
        metadata: { sandboxId: record.id, checkpointId, jobId: job.job_id },
      });

      return reply.status(202).send({ jobId: job.job_id });
    },
  );

  app.delete(
    "/api/v1/sandboxes/:id/checkpoints/:checkpointId",
    { preHandler: [app.requireAuth] },
    async (request, reply) => {
      const user = request.user!;
      const strata = requireStrata(app);
      const { id, checkpointId } = request.params as { id: string; checkpointId: string };
      const record = await getOwnedSandbox(app, id, user.id);

      await strata.deleteCheckpoint(record.strataSandboxId, checkpointId);
      await audit(app.prisma, {
        action: "checkpoint.delete",
        outcome: "success",
        userId: user.id,
        requestId: request.id,
        metadata: { sandboxId: record.id, checkpointId },
      });

      return reply.status(204).send();
    },
  );

  app.post(
    "/api/v1/sandboxes/:id/clone",
    { preHandler: [app.requireAuth] },
    async (request, reply) => {
      const user = request.user!;
      const strata = requireStrata(app);
      const { id } = request.params as { id: string };
      const input = CloneSandboxSchema.parse(request.body);
      const source = await getOwnedSandbox(app, id, user.id);

      const entitlement = await loadUserEntitlement(app, user.id);
      const currentStored = await app.prisma.sandboxRecord.count({
        where: { ownerId: user.id, deletedAt: null },
      });
      const decision = canCreateSandbox(entitlement, currentStored);
      if (!decision.allowed) {
        if (decision.code === "quota_exceeded") {
          throw new AppError(507, "quota_exceeded", decision.message);
        }
        throw new AppError(403, "plan_limit_exceeded", decision.message, {
          planSlug: decision.planSlug,
          current: decision.current,
          limit: decision.limit,
          upgradeRequired: true,
        });
      }

      const clonedRemote = await strata.cloneSandbox(source.strataSandboxId, {
        owner_id: user.id,
        name: input.name,
        ...(input.checkpointId !== undefined ? { checkpoint_id: input.checkpointId } : {}),
      });

      const cloned = await app.prisma.sandboxRecord.create({
        data: {
          ownerId: user.id,
          strataSandboxId: clonedRemote.id,
          name: input.name,
          username: source.username,
          image: source.image,
          toolchainsJson: source.toolchainsJson ?? [],
          state: clonedRemote.state,
          keepAlive: false,
          lastActivityAt: new Date(),
        },
      });

      await audit(app.prisma, {
        action: "sandbox.clone",
        outcome: "success",
        userId: user.id,
        requestId: request.id,
        metadata: { sourceSandboxId: source.id, clonedSandboxId: cloned.id, name: cloned.name },
      });

      return reply.status(201).send({
        id: cloned.id,
        strataSandboxId: cloned.strataSandboxId,
        name: cloned.name,
        username: cloned.username,
        state: cloned.state,
      });
    },
  );

  app.get(
    "/api/v1/sandboxes/:id/diff",
    { preHandler: [app.requireAuth] },
    async (request) => {
      const user = request.user!;
      const strata = requireStrata(app);
      const { id } = request.params as { id: string };
      const { against } = request.query as { against?: string };
      const record = await getOwnedSandbox(app, id, user.id);
      return strata.diffSandbox(record.strataSandboxId, against);
    },
  );
}
