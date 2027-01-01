import Fastify, { type FastifyInstance } from "fastify";
import cookie from "@fastify/cookie";
import cors from "@fastify/cors";
import helmet from "@fastify/helmet";
import rateLimit from "@fastify/rate-limit";
import websocket from "@fastify/websocket";
import multipart from "@fastify/multipart";
import { randomUUID } from "node:crypto";
import { ZodError } from "zod";
import type { AppEnv } from "./config/env.js";
import { AppError } from "./lib/errors.js";
import { healthRoutes } from "./routes/health.js";
import { opsRoutes } from "./routes/ops.js";
import { authRoutes } from "./routes/auth.js";
import { workspaceRoutes } from "./routes/workspaces.js";
import { fileRoutes } from "./routes/files.js";
import { executionRoutes } from "./routes/executions.js";
import { terminalApiRoutes } from "./routes/terminals.js";
import { strataBlobsRoutes } from "./routes/strata-blobs.js";
import { strataKeysRoutes } from "./routes/strata-keys.js";
import { strataHooksRoutes, type StrataHookHandler } from "./routes/strata-hooks.js";
import { internalUsersRoutes } from "./routes/internal-users.js";
import { sandboxRoutes } from "./routes/sandboxes.js";
import { sandboxTerminalRoutes } from "./routes/sandbox-terminals.js";
import { checkpointRoutes } from "./routes/checkpoints.js";
import { usageRoutes } from "./routes/usage.js";
import { quotaRoutes } from "./routes/quota.js";
import { abuseRoutes } from "./routes/abuse.js";
import { adminTelemetryRoutes } from "./routes/admin-telemetry.js";
import { adminRoutes } from "./routes/admin.js";
import { sshKeyRoutes } from "./routes/ssh-keys.js";
import { portRoutes } from "./routes/ports.js";
import { templateRoutes } from "./routes/templates.js";
import { sandboxHomeFileRoutes } from "./routes/sandbox-home-files.js";
import { sandboxExecRoutes } from "./routes/sandbox-exec.js";
import type { DriveUsageFetcher } from "./services/usage-aggregator.js";
import type { AbusePolicyHandler } from "./services/abuse-policy.js";
import type { StrataEventConsumer } from "./services/strata-events.js";
import { authPlugin } from "./plugins/auth.js";
import { adminAuthPlugin } from "./plugins/admin-auth.js";
import { csrfGuard, csrfPlugin } from "./plugins/csrf.js";
import {
  createHearthMutationRateLimitHook,
  type HearthRateLimitOptions,
} from "./plugins/hearth-rate-limit.js";
import type { PrismaClient } from "@prisma/client";
import { Redis } from "ioredis";
import { createHearthMetrics, type HearthMetrics } from "@ide/contracts";
import { createStrataClientFromEnv, type HearthStrataClient } from "./services/strata-client.js";
import type { KeyDerivationProvider } from "./services/key-provider.js";
import { createPinoRedactConfig } from "./services/redaction.js";

export interface AppDeps {
  env: AppEnv;
  prisma?: PrismaClient;
  redis?: Redis;
  strata?: HearthStrataClient;
  keyProvider?: KeyDerivationProvider;
  strataHookHandler?: StrataHookHandler;
  driveUsageFetcher?: DriveUsageFetcher;
  strataEventConsumer?: StrataEventConsumer;
  abusePolicy?: AbusePolicyHandler;
  isAbuseAdmin?: (userId: string) => boolean;
  hearthMutationRateLimit?: HearthRateLimitOptions;
  metrics?: HearthMetrics;
}

declare module "fastify" {
  interface FastifyInstance {
    env: AppEnv;
    prisma: PrismaClient;
    redis: Redis;
    strata?: HearthStrataClient;
    keyProvider?: KeyDerivationProvider;
    strataHookHandler?: StrataHookHandler;
    driveUsageFetcher?: DriveUsageFetcher;
    strataEventConsumer?: StrataEventConsumer;
    abusePolicy?: AbusePolicyHandler;
    isAbuseAdmin?: (userId: string) => boolean;
    metrics: HearthMetrics;
  }
}

export async function buildApp(deps: AppDeps): Promise<FastifyInstance> {
  const { env } = deps;

  const app = Fastify({
    logger: {
      level: env.LOG_LEVEL,
      redact: createPinoRedactConfig(),
      genReqId: () => randomUUID(),
    },
    trustProxy: false,
    bodyLimit: 5 * 1024 * 1024,
    requestIdHeader: "x-request-id",
  });

  const metrics = deps.metrics ?? createHearthMetrics();
  app.decorate("metrics", metrics);
  app.addHook("onResponse", async (request, reply) => {
    metrics.recordHttpRequest("api", request.method, reply.statusCode);
  });

  app.decorate("env", env);
  if (deps.prisma) app.decorate("prisma", deps.prisma);
  if (deps.redis) app.decorate("redis", deps.redis);
  const strata = deps.strata ?? createStrataClientFromEnv(env, app.log);
  if (strata) app.decorate("strata", strata);
  if (deps.keyProvider) app.decorate("keyProvider", deps.keyProvider);
  if (deps.strataHookHandler) app.decorate("strataHookHandler", deps.strataHookHandler);
  if (deps.driveUsageFetcher) app.decorate("driveUsageFetcher", deps.driveUsageFetcher);
  if (deps.abusePolicy) app.decorate("abusePolicy", deps.abusePolicy);
  if (deps.isAbuseAdmin) app.decorate("isAbuseAdmin", deps.isAbuseAdmin);
  if (deps.strataEventConsumer) {
    app.decorate("strataEventConsumer", deps.strataEventConsumer);
    app.addHook("onClose", async () => {
      await deps.strataEventConsumer?.stop();
    });
  }

  await app.register(helmet, {
    contentSecurityPolicy: {
      directives: {
        defaultSrc: ["'none'"],
        baseUri: ["'none'"],
        formAction: ["'none'"],
        frameAncestors: ["'none'"],
      },
    },
    frameguard: { action: "deny" },
    noSniff: true,
    referrerPolicy: { policy: "strict-origin-when-cross-origin" },
    crossOriginResourcePolicy: { policy: "same-site" },
  });
  app.addHook("onSend", async (_request, reply, payload) => {
    if (!reply.hasHeader("permissions-policy")) {
      reply.header("Permissions-Policy", "camera=(), microphone=(), geolocation=()");
    }
    return payload;
  });
  await app.register(cors, {
    origin: env.WEB_ORIGIN.split(",").map((s) => s.trim()),
    credentials: true,
    methods: ["GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"],
  });
  await app.register(cookie);
  await app.register(rateLimit, {
    max: 300,
    timeWindow: "1 minute",
    keyGenerator: (req) => req.ip,
  });
  await app.register(websocket);
  await app.register(multipart, {
    limits: { fileSize: 10 * 1024 * 1024, files: 1, fields: 4 },
  });

  app.setErrorHandler((error, request, reply) => {
    const requestId = request.id;

    if (error instanceof AppError) {
      return reply.status(error.statusCode).send({
        error: {
          code: error.code,
          message: error.message,
          requestId,
          ...(error.details !== undefined ? { details: error.details } : {}),
        },
      });
    }

    if (error instanceof ZodError) {
      return reply.status(400).send({
        error: {
          code: "VALIDATION_ERROR",
          message: "Request validation failed",
          requestId,
          details: error.issues.map((i) => ({
            path: i.path.join("."),
            message: i.message,
          })),
        },
      });
    }

    // Fastify/framework errors with statusCode (e.g. body too large)
    const statusCode =
      typeof (error as { statusCode?: number }).statusCode === "number"
        ? (error as { statusCode: number }).statusCode
        : 500;

    if (statusCode >= 500) {
      request.log.error({ err: error }, "unhandled error");
    }

    return reply.status(statusCode).send({
      error: {
        code: statusCode >= 500 ? "INTERNAL" : "REQUEST_ERROR",
        message:
          statusCode >= 500
            ? "Internal server error"
            : (error as Error).message || "Request error",
        requestId,
      },
    });
  });

  app.setNotFoundHandler((request, reply) => {
    return reply.status(404).send({
      error: {
        code: "NOT_FOUND",
        message: `Route ${request.method} ${request.url} not found`,
        requestId: request.id,
      },
    });
  });

  // Decorate the root instance directly (not via register) so route
  // plugins see app.requireAuth / app.prisma / app.redis.
  await authPlugin(app);
  await adminAuthPlugin(app);
  await csrfPlugin(app);
  app.addHook("preHandler", csrfGuard);
  app.addHook(
    "preHandler",
    createHearthMutationRateLimitHook(
      deps.hearthMutationRateLimit ?? {
        max: env.HEARTH_MUTATION_RATE_LIMIT_MAX,
        windowMs: env.HEARTH_MUTATION_RATE_LIMIT_WINDOW_MS,
        adminMax: env.ADMIN_MUTATION_RATE_LIMIT_MAX,
        adminWindowMs: env.ADMIN_MUTATION_RATE_LIMIT_WINDOW_MS,
      },
    ),
  );

  await app.register(healthRoutes);
  await app.register(opsRoutes);
  await app.register(authRoutes);
  await app.register(workspaceRoutes);
  await app.register(fileRoutes);
  await app.register(executionRoutes);
  await app.register(terminalApiRoutes);
  await app.register(strataBlobsRoutes);
  await app.register(strataKeysRoutes);
  await app.register(strataHooksRoutes);
  await app.register(internalUsersRoutes);
  await app.register(sandboxRoutes);
  await app.register(sandboxTerminalRoutes);
  await app.register(checkpointRoutes);
  await app.register(usageRoutes);
  await app.register(quotaRoutes);
  await app.register(abuseRoutes);
  await app.register(adminTelemetryRoutes);
  await app.register(adminRoutes);
  await app.register(sshKeyRoutes);
  await app.register(portRoutes);
  await app.register(templateRoutes);
  await app.register(sandboxHomeFileRoutes);
  await app.register(sandboxExecRoutes);

  return app;
}
