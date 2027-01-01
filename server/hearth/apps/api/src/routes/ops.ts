import { createHash, timingSafeEqual } from "node:crypto";
import type { FastifyInstance } from "fastify";
import { PROMETHEUS_CONTENT_TYPE } from "@ide/contracts";
import { checkStrataHealth } from "../services/strata-client.js";

function verifyOptionalBearer(authHeader: string | undefined, expectedToken: string): boolean {
  if (!authHeader || !authHeader.startsWith("Bearer ")) {
    return false;
  }
  const candidate = authHeader.slice("Bearer ".length).trim();
  if (!candidate) {
    return false;
  }
  const a = createHash("sha256").update(candidate, "utf8").digest();
  const b = createHash("sha256").update(expectedToken, "utf8").digest();
  return timingSafeEqual(a, b);
}

export async function opsRoutes(app: FastifyInstance): Promise<void> {
  app.get("/healthz", async () => ({
    status: "ok",
    service: "api",
    timestamp: new Date().toISOString(),
  }));

  app.get("/readyz", async (request, reply) => {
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
      strata = await checkStrataHealth(request.server.strata);
      checks.strata = strata.status;
    }

    return reply.status(ok ? 200 : 503).send({
      status: ok ? "ready" : "degraded",
      service: "api",
      checks,
      ...(strata ? { strata } : {}),
      timestamp: new Date().toISOString(),
    });
  });

  app.get("/metrics", async (request, reply) => {
    const requiredToken = app.env.METRICS_TOKEN;
    if (requiredToken && requiredToken.trim().length > 0) {
      const auth = request.headers.authorization;
      if (!verifyOptionalBearer(typeof auth === "string" ? auth : undefined, requiredToken)) {
        return reply.status(401).send({
          error: {
            code: "UNAUTHORIZED",
            message: "Metrics bearer token missing or invalid",
            requestId: request.id,
          },
        });
      }
    }

    reply.header("Content-Type", PROMETHEUS_CONTENT_TYPE);
    reply.header("Cache-Control", "no-store");
    return reply.status(200).send(app.metrics.render());
  });
}
