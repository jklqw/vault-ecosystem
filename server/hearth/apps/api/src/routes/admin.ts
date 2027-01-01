import type { FastifyInstance } from "fastify";
import type { Prisma } from "@prisma/client";
import { z } from "zod";
import { AppError } from "../lib/errors.js";
import { audit } from "../services/audit.js";
import { redactSensitiveString, redactSensitiveValue } from "../services/redaction.js";
import { collectHostTelemetry, parseStoragePathsEnv } from "../services/system-telemetry.js";

const ForceActionBodySchema = z.object({
  reason: z.string().trim().min(1, "A non-empty reason is required").max(500),
});

const ListSandboxesQuerySchema = z.object({
  page: z.coerce.number().int().min(1).default(1),
  limit: z.coerce.number().int().min(1).max(100).default(25),
  state: z.string().trim().min(1).max(40).optional(),
  ownerId: z.string().trim().min(1).max(100).optional(),
  search: z.string().trim().min(1).max(120).optional(),
  sortBy: z
    .enum(["updatedAt", "createdAt", "name", "state", "memoryBytes", "cpuPercent", "diskBytes"])
    .default("updatedAt"),
  sortDir: z.enum(["asc", "desc"]).default("desc"),
});

const ListAuditLogsQuerySchema = z.object({
  page: z.coerce.number().int().min(1).default(1),
  limit: z.coerce.number().int().min(1).max(100).default(25),
  action: z.string().trim().min(1).max(120).optional(),
  outcome: z.string().trim().min(1).max(40).optional(),
  userId: z.string().trim().min(1).max(100).optional(),
  since: z.string().datetime().optional(),
  until: z.string().datetime().optional(),
});

function setNoStore(reply: { header: (k: string, v: string) => unknown }): void {
  reply.header("Cache-Control", "no-store");
  reply.header("Pragma", "no-cache");
}

function asNumber(v: unknown): number {
  return typeof v === "number" && Number.isFinite(v) ? v : 0;
}

export async function adminRoutes(app: FastifyInstance): Promise<void> {
  app.get(
    "/api/v1/admin/overview",
    { preHandler: [app.requireAdmin] },
    async (_request, reply) => {
      setNoStore(reply);

      const [
        totalUsers,
        activeUsers,
        disabledUsers,
        roleGroups,
        sandboxStateGroups,
        workspaceCount,
        quotaAlertGroups,
        abuseGroups,
        distinctOwners,
        host,
      ] = await Promise.all([
        app.prisma.user.count(),
        app.prisma.user.count({ where: { status: "ACTIVE" } }),
        app.prisma.user.count({ where: { status: "DISABLED" } }),
        app.prisma.user.groupBy({ by: ["role"], _count: { _all: true } }),
        app.prisma.sandboxRecord.groupBy({
          by: ["state"],
          where: { deletedAt: null },
          _count: { _all: true },
        }),
        app.prisma.workspace.count({ where: { deletedAt: null } }),
        app.prisma.quotaAlert.groupBy({
          by: ["thresholdPct"],
          where: { acknowledgedAt: null },
          _count: { _all: true },
        }),
        app.prisma.abuseIncident.groupBy({
          by: ["status"],
          _count: { _all: true },
        }),
        app.prisma.sandboxRecord.findMany({
          where: { deletedAt: null },
          select: { ownerId: true },
          distinct: ["ownerId"],
        }),
        collectHostTelemetry({
          storagePaths: parseStoragePathsEnv(app.env.TELEMETRY_STORAGE_PATHS),
        }),
      ]);

      const usersByRole: Record<string, number> = { USER: 0, ADMIN: 0, OWNER: 0 };
      for (const g of roleGroups) {
        usersByRole[g.role] = g._count._all;
      }

      const sandboxesByState: Record<string, number> = {};
      let totalSandboxes = 0;
      for (const g of sandboxStateGroups) {
        sandboxesByState[g.state] = g._count._all;
        totalSandboxes += g._count._all;
      }

      const quotaAlerts: Record<string, number> = { "80": 0, "95": 0, "100": 0 };
      let totalActiveQuotaAlerts = 0;
      for (const g of quotaAlertGroups) {
        quotaAlerts[String(g.thresholdPct)] = g._count._all;
        totalActiveQuotaAlerts += g._count._all;
      }

      const abuseByStatus: Record<string, number> = {
        open: 0,
        warned: 0,
        suspended: 0,
        resolved: 0,
      };
      for (const g of abuseGroups) {
        abuseByStatus[g.status] = g._count._all;
      }

      // Best-effort aggregate storage from Strata owner usage (billable vs shared base).
      let billableBytes = 0;
      let homeBytes = 0;
      let systemDiffBytes = 0;
      let checkpointsUniqueBytes = 0;
      let sharedBaseBytes = 0;
      let storageSource: "strata" | "unavailable" = "unavailable";

      if (app.strata) {
        storageSource = "strata";
        const ownerIds = distinctOwners.map((o) => o.ownerId).slice(0, 100);
        const results = await Promise.allSettled(
          ownerIds.map((oid) => app.strata!.getOwnerUsage(oid)),
        );
        for (const r of results) {
          if (r.status !== "fulfilled") continue;
          const u = r.value as unknown as Record<string, unknown>;
          const h = asNumber(u.home_bytes);
          const s = asNumber(u.system_diff_bytes);
          const c = asNumber(u.checkpoints_unique_bytes);
          const b = asNumber(u.shared_base_bytes);
          homeBytes += h;
          systemDiffBytes += s;
          checkpointsUniqueBytes += c;
          billableBytes += h + s + c;
          sharedBaseBytes += b;
        }
      }

      return {
        generatedAt: new Date().toISOString(),
        users: {
          total: totalUsers,
          active: activeUsers,
          disabled: disabledUsers,
          byRole: usersByRole,
        },
        sandboxes: {
          total: totalSandboxes,
          byState: sandboxesByState,
        },
        workspaces: {
          total: workspaceCount,
        },
        storage: {
          source: storageSource,
          billableBytes,
          homeBytes,
          systemDiffBytes,
          checkpointsUniqueBytes,
          sharedBaseBytes,
        },
        quotaAlerts: {
          activeTotal: totalActiveQuotaAlerts,
          byThreshold: quotaAlerts,
        },
        abuse: {
          openTotal: (abuseByStatus.open ?? 0) + (abuseByStatus.warned ?? 0) + (abuseByStatus.suspended ?? 0),
          byStatus: abuseByStatus,
        },
        host,
      };
    },
  );

  app.get(
    "/api/v1/admin/sandboxes",
    { preHandler: [app.requireAdmin] },
    async (request, reply) => {
      setNoStore(reply);
      const q = ListSandboxesQuerySchema.parse(request.query ?? {});

      const where: Prisma.SandboxRecordWhereInput = { deletedAt: null };
      if (q.state) where.state = q.state;
      if (q.ownerId) where.ownerId = q.ownerId;
      if (q.search) {
        where.OR = [
          { name: { contains: q.search, mode: "insensitive" } },
          { username: { contains: q.search, mode: "insensitive" } },
          { strataSandboxId: { contains: q.search, mode: "insensitive" } },
          { owner: { emailNorm: { contains: q.search.toLowerCase() } } },
        ];
      }

      const isMetricSort =
        q.sortBy === "memoryBytes" || q.sortBy === "cpuPercent" || q.sortBy === "diskBytes";

      const dbOrderBy: Prisma.SandboxRecordOrderByWithRelationInput = isMetricSort
        ? { updatedAt: "desc" }
        : { [q.sortBy]: q.sortDir };

      const [total, rows] = await Promise.all([
        app.prisma.sandboxRecord.count({ where }),
        app.prisma.sandboxRecord.findMany({
          where,
          include: {
            owner: {
              select: {
                id: true,
                email: true,
                displayName: true,
                role: true,
                entitlement: {
                  select: {
                    quotaState: true,
                    plan: { select: { slug: true, name: true } },
                  },
                },
              },
            },
            _count: {
              select: {
                abuseIncidents: true,
                portRoutes: true,
              },
            },
          },
          orderBy: dbOrderBy,
          skip: isMetricSort ? 0 : (q.page - 1) * q.limit,
          take: isMetricSort ? 200 : q.limit,
        }),
      ]);

      const enriched = await Promise.all(
        rows.map(async (row) => {
          let memoryBytes = 0;
          let memoryLimitBytes = 0;
          let cpuPercent = 0;
          let diskBytes = 0;
          let homeBytes = 0;
          let systemDiffBytes = 0;
          let checkpointsUniqueBytes = 0;
          let sharedBaseBytes = 0;

          if (app.strata) {
            const [statsRes, usageRes] = await Promise.allSettled([
              row.state === "running"
                ? app.strata.getSandboxStats(row.strataSandboxId, false)
                : Promise.resolve(null),
              app.strata.getSandboxUsage(row.strataSandboxId),
            ]);
            if (statsRes.status === "fulfilled" && statsRes.value) {
              const rawStats = statsRes.value as unknown as {
                latest?: Record<string, unknown> | null;
              };
              const latest = rawStats.latest ?? null;
              if (latest) {
                memoryBytes = asNumber(latest.mem_current_bytes);
                memoryLimitBytes = asNumber(latest.mem_limit_bytes);
                cpuPercent = asNumber(latest.cpu_percent);
              }
            }
            if (usageRes.status === "fulfilled") {
              const u = usageRes.value as unknown as Record<string, unknown>;
              homeBytes = asNumber(u.home_bytes);
              systemDiffBytes = asNumber(u.system_diff_bytes);
              checkpointsUniqueBytes = asNumber(u.checkpoints_unique_bytes);
              sharedBaseBytes = asNumber(u.shared_base_bytes);
              diskBytes = homeBytes + systemDiffBytes + checkpointsUniqueBytes;
            }
          }

          return {
            id: row.id,
            strataSandboxId: row.strataSandboxId,
            name: row.name,
            username: row.username,
            image: row.image,
            state: row.state,
            keepAlive: row.keepAlive,
            lastActivityAt: row.lastActivityAt.toISOString(),
            createdAt: row.createdAt.toISOString(),
            updatedAt: row.updatedAt.toISOString(),
            owner: {
              id: row.owner.id,
              email: row.owner.email,
              displayName: row.owner.displayName,
              role: row.owner.role,
              planSlug: row.owner.entitlement?.plan.slug ?? "start",
              quotaState: row.owner.entitlement?.quotaState ?? "ok",
            },
            counts: {
              abuseIncidents: row._count.abuseIncidents,
              portRoutes: row._count.portRoutes,
            },
            metrics: {
              memoryBytes,
              memoryLimitBytes,
              cpuPercent,
              diskBytes,
              homeBytes,
              systemDiffBytes,
              checkpointsUniqueBytes,
              sharedBaseBytes,
            },
          };
        }),
      );

      let pageItems = enriched;
      if (isMetricSort) {
        const key = q.sortBy as "memoryBytes" | "cpuPercent" | "diskBytes";
        const factor = q.sortDir === "asc" ? 1 : -1;
        enriched.sort((a, b) => (a.metrics[key] - b.metrics[key]) * factor);
        const start = (q.page - 1) * q.limit;
        pageItems = enriched.slice(start, start + q.limit);
      }

      return {
        page: q.page,
        limit: q.limit,
        total,
        totalPages: Math.max(1, Math.ceil(total / q.limit)),
        sandboxes: pageItems,
      };
    },
  );

  app.post(
    "/api/v1/admin/sandboxes/:id/force-stop",
    { preHandler: [app.requireAdmin] },
    async (request, reply) => {
      setNoStore(reply);
      const actor = request.user!;
      const { id } = request.params as { id: string };
      const body = ForceActionBodySchema.parse(request.body ?? {});
      const redactedReason = redactSensitiveString(body.reason);

      const record = await app.prisma.sandboxRecord.findFirst({
        where: { id, deletedAt: null },
      });
      if (!record) {
        throw AppError.notFound("SANDBOX_NOT_FOUND", "Sandbox not found");
      }

      const previousState = record.state;
      let nextState = "stopped";
      if (app.strata) {
        const res = await app.strata.stopSandbox(record.strataSandboxId);
        nextState = res.state || "stopped";
      }

      const updated = await app.prisma.sandboxRecord.update({
        where: { id: record.id },
        data: { state: nextState },
      });

      await audit(app.prisma, {
        action: "admin.sandbox.force_stop",
        outcome: "success",
        userId: actor.id,
        requestId: request.id,
        metadata: {
          actorId: actor.id,
          targetSandboxId: record.id,
          strataSandboxId: record.strataSandboxId,
          ownerId: record.ownerId,
          previousState,
          newState: updated.state,
          reason: redactedReason,
        },
      });

      return {
        id: updated.id,
        state: updated.state,
        previousState,
        reason: redactedReason,
      };
    },
  );

  app.post(
    "/api/v1/admin/sandboxes/:id/force-evict",
    { preHandler: [app.requireAdmin] },
    async (request, reply) => {
      setNoStore(reply);
      const actor = request.user!;
      const { id } = request.params as { id: string };
      const body = ForceActionBodySchema.parse(request.body ?? {});
      const redactedReason = redactSensitiveString(body.reason);

      const record = await app.prisma.sandboxRecord.findFirst({
        where: { id, deletedAt: null },
      });
      if (!record) {
        throw AppError.notFound("SANDBOX_NOT_FOUND", "Sandbox not found");
      }

      const previousState = record.state;
      let nextState = "cold";
      if (app.strata) {
        const res = await app.strata.evictSandbox(record.strataSandboxId);
        nextState = res.state || "cold";
      }

      const updated = await app.prisma.sandboxRecord.update({
        where: { id: record.id },
        data: { state: nextState },
      });

      await audit(app.prisma, {
        action: "admin.sandbox.force_evict",
        outcome: "success",
        userId: actor.id,
        requestId: request.id,
        metadata: {
          actorId: actor.id,
          targetSandboxId: record.id,
          strataSandboxId: record.strataSandboxId,
          ownerId: record.ownerId,
          previousState,
          newState: updated.state,
          reason: redactedReason,
        },
      });

      return {
        id: updated.id,
        state: updated.state,
        previousState,
        reason: redactedReason,
      };
    },
  );

  app.get(
    "/api/v1/admin/audit-logs",
    { preHandler: [app.requireAdmin] },
    async (request, reply) => {
      setNoStore(reply);
      const q = ListAuditLogsQuerySchema.parse(request.query ?? {});

      const where: Prisma.AuditEventWhereInput = {};
      if (q.action) where.action = { contains: q.action, mode: "insensitive" };
      if (q.outcome) where.outcome = q.outcome;
      if (q.userId) where.userId = q.userId;
      if (q.since || q.until) {
        where.createdAt = {
          ...(q.since ? { gte: new Date(q.since) } : {}),
          ...(q.until ? { lte: new Date(q.until) } : {}),
        };
      }

      const [total, rows] = await Promise.all([
        app.prisma.auditEvent.count({ where }),
        app.prisma.auditEvent.findMany({
          where,
          include: {
            user: {
              select: { id: true, email: true, displayName: true, role: true },
            },
          },
          orderBy: { createdAt: "desc" },
          skip: (q.page - 1) * q.limit,
          take: q.limit,
        }),
      ]);

      return {
        page: q.page,
        limit: q.limit,
        total,
        totalPages: Math.max(1, Math.ceil(total / q.limit)),
        events: rows.map((row) => ({
          id: row.id,
          action: row.action,
          outcome: row.outcome,
          userId: row.userId,
          user: row.user
            ? {
                id: row.user.id,
                email: row.user.email,
                displayName: row.user.displayName,
                role: row.user.role,
              }
            : null,
          workspaceId: row.workspaceId,
          requestId: row.requestId,
          metadata: row.metadataJson ? redactSensitiveValue(row.metadataJson) : null,
          createdAt: row.createdAt.toISOString(),
        })),
      };
    },
  );
}
