import type { FastifyInstance } from "fastify";
import { AppError } from "../lib/errors.js";
import { isAdminUserId } from "../services/abuse-policy.js";
import { audit } from "../services/audit.js";

function serializeIncident(row: {
  id: string;
  userId: string;
  sandboxId: string | null;
  signal: string;
  evidenceJson: unknown;
  throttled: boolean;
  status: string;
  createdAt: Date;
  resolvedAt: Date | null;
}) {
  return {
    id: row.id,
    sandboxId: row.sandboxId,
    signal: row.signal,
    evidence: row.evidenceJson,
    throttled: row.throttled,
    status: row.status,
    createdAt: row.createdAt.toISOString(),
    resolvedAt: row.resolvedAt ? row.resolvedAt.toISOString() : null,
  };
}

export async function abuseRoutes(app: FastifyInstance): Promise<void> {
  app.get("/api/v1/abuse/incidents", { preHandler: [app.requireAuth] }, async (request) => {
    const user = request.user!;
    const rows = await app.prisma.abuseIncident.findMany({
      where: { userId: user.id },
      orderBy: { createdAt: "desc" },
      take: 100,
    });
    return { incidents: rows.map(serializeIncident) };
  });

  app.post(
    "/api/v1/abuse/incidents/:id/resolve",
    { preHandler: [app.requireAuth] },
    async (request) => {
      const user = request.user!;
      const { id } = request.params as { id: string };
      const admin = app.isAbuseAdmin
        ? app.isAbuseAdmin(user.id)
        : isAdminUserId(user.id, app.env.ADMIN_USER_IDS);

      const existing = await app.prisma.abuseIncident.findUnique({
        where: { id },
      });
      if (!existing || (!admin && existing.userId !== user.id)) {
        throw AppError.notFound("INCIDENT_NOT_FOUND", "Abuse incident not found");
      }

      if (existing.status === "suspended" && !admin) {
        await audit(app.prisma, {
          action: "abuse.incident.resolved",
          outcome: "denied",
          userId: user.id,
          requestId: request.id,
          metadata: {
            incidentId: existing.id,
            reason: "admin_review_required",
          },
        });
        throw AppError.forbidden(
          "ADMIN_REVIEW_REQUIRED",
          "Suspended abuse incidents require administrator review to resolve",
        );
      }

      const resolvedAt = existing.resolvedAt ?? new Date();
      const updated = await app.prisma.abuseIncident.update({
        where: { id: existing.id },
        data: {
          status: "resolved",
          resolvedAt,
        },
      });

      await audit(app.prisma, {
        action: "abuse.incident.resolved",
        outcome: "success",
        userId: user.id,
        requestId: request.id,
        metadata: {
          incidentId: updated.id,
          incidentOwnerId: updated.userId,
          previousStatus: existing.status,
          resolvedByAdmin: admin,
        },
      });

      return serializeIncident(updated);
    },
  );
}
