import type { FastifyInstance } from "fastify";
import {
  collectDatabaseTelemetry,
  collectHostTelemetry,
  collectRedisTelemetry,
  parseKeyPrometheusMetrics,
  parseStoragePathsEnv,
  probeHttpService,
  probeStrataService,
  type ServiceProbeResult,
} from "../services/system-telemetry.js";

export async function adminTelemetryRoutes(app: FastifyInstance): Promise<void> {
  app.get(
    "/api/v1/admin/telemetry/system",
    { preHandler: [app.requireAdmin] },
    async (_request, reply) => {
      reply.header("Cache-Control", "no-store");
      reply.header("Pragma", "no-cache");

      const storagePaths = parseStoragePathsEnv(app.env.TELEMETRY_STORAGE_PATHS);
      const [host, database, redis] = await Promise.all([
        collectHostTelemetry({ storagePaths }),
        collectDatabaseTelemetry(app.prisma),
        collectRedisTelemetry(app.redis),
      ]);

      return {
        host,
        database,
        redis,
      };
    },
  );

  app.get(
    "/api/v1/admin/telemetry/services",
    { preHandler: [app.requireAdmin] },
    async (_request, reply) => {
      reply.header("Cache-Control", "no-store");
      reply.header("Pragma", "no-cache");

      const apiSelf: ServiceProbeResult = {
        name: "api",
        configured: true,
        status: "healthy",
        healthOk: true,
        readyOk: true,
        latencyMs: 0,
        metrics: parseKeyPrometheusMetrics(app.metrics.render()),
      };

      const [syncWorker, sshGateway, portProxy, strata, drive] = await Promise.all([
        probeHttpService({
          name: "sync-worker",
          baseUrl: app.env.SYNC_WORKER_OPS_URL,
          metricsPath: "/metrics",
        }),
        probeHttpService({
          name: "ssh-gateway",
          baseUrl: app.env.SSH_GATEWAY_OPS_URL,
          metricsPath: "/metrics",
        }),
        probeHttpService({
          name: "port-proxy",
          baseUrl: app.env.PORT_PROXY_OPS_URL,
          metricsPath: "/metrics",
        }),
        probeStrataService(app.strata),
        probeHttpService({
          name: "drive",
          baseUrl: app.env.DRIVE_API_URL,
          healthPath: "/health",
          readyPath: "/health",
        }),
      ]);

      return {
        collectedAt: new Date().toISOString(),
        services: [apiSelf, syncWorker, sshGateway, portProxy, strata, drive],
      };
    },
  );
}
