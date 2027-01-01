import type { FastifyInstance } from "fastify";
import { checkStrataHealth } from "../services/strata-client.js";

export async function healthRoutes(app: FastifyInstance): Promise<void> {
  app.get("/api/v1/health", async () => ({
    status: "ok",
    service: "api",
    timestamp: new Date().toISOString(),
  }));

  app.get("/api/v1/ready", async (request, reply) => {
    const checks: Record<string, string> = {};
    let ok = true;

    try {
      await request.server.prisma.$queryRaw`SELECT 1`;
      checks.postgres = "ok";
    } catch {
      checks.postgres = "error";
      ok = false;
    }

    try {
      const pong = await request.server.redis.ping();
      checks.redis = pong === "PONG" ? "ok" : "error";
      if (pong !== "PONG") ok = false;
    } catch {
      checks.redis = "error";
      ok = false;
    }

    let strata: Awaited<ReturnType<typeof checkStrataHealth>> | undefined;
    if (request.server.strata) {
      // Non-blocking: Strata status is reported without failing core API readiness.
      strata = await checkStrataHealth(request.server.strata);
      checks.strata = strata.status;
    }

    return reply.status(ok ? 200 : 503).send({
      status: ok ? "ready" : "degraded",
      checks,
      ...(strata ? { strata } : {}),
      timestamp: new Date().toISOString(),
    });
  });
}
