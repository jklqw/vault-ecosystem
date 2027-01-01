import type { FastifyInstance } from "fastify";
import { AppError } from "../lib/errors.js";

function serializeAlert(a: {
  id: string;
  thresholdPct: number;
  usedBytes: bigint;
  quotaBytes: bigint;
  acknowledgedAt: Date | null;
  createdAt: Date;
}) {
  return {
    id: a.id,
    thresholdPct: a.thresholdPct,
    usedBytes: Number(a.usedBytes),
    quotaBytes: Number(a.quotaBytes),
    acknowledgedAt: a.acknowledgedAt ? a.acknowledgedAt.toISOString() : null,
    createdAt: a.createdAt.toISOString(),
  };
}

export async function quotaRoutes(app: FastifyInstance): Promise<void> {
  app.get("/api/v1/quota/alerts", { preHandler: [app.requireAuth] }, async (request) => {
    const user = request.user!;
    const rows = await app.prisma.quotaAlert.findMany({
      where: { userId: user.id },
      orderBy: { createdAt: "desc" },
      take: 50,
    });
    return { alerts: rows.map(serializeAlert) };
  });

  app.post("/api/v1/quota/alerts/:id/ack", { preHandler: [app.requireAuth] }, async (request) => {
    const user = request.user!;
    const { id } = request.params as { id: string };
    const existing = await app.prisma.quotaAlert.findFirst({
      where: { id, userId: user.id },
    });
    if (!existing) {
      throw AppError.notFound("ALERT_NOT_FOUND", "Quota alert not found");
    }
    const updated = await app.prisma.quotaAlert.update({
      where: { id: existing.id },
      data: { acknowledgedAt: existing.acknowledgedAt ?? new Date() },
    });
    return serializeAlert(updated);
  });
}
