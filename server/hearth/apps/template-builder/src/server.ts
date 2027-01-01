import { createHash, createHmac, timingSafeEqual } from "node:crypto";
import cookie from "@fastify/cookie";
import cors from "@fastify/cors";
import helmet from "@fastify/helmet";
import Fastify, { type FastifyInstance, type FastifyRequest } from "fastify";
import { ZodError } from "zod";
import {
  CreateTemplateSchema,
  PublishTemplateVersionSchema,
  SealBuildSessionSchema,
  StartBuildSessionSchema,
  createHearthMetrics,
  type HearthMetrics,
} from "@ide/contracts";
import type {
  CommitTemplateRequest,
  CommitTemplateResponse,
  CreateSandboxRequest,
  Sandbox,
  StrataImageCatalogEntry,
} from "@hearth/strata-client";
import type { PrismaClient, User } from "@prisma/client";
import type { TemplateBuilderConfig } from "./config.js";
import {
  canCreateTemplateWithVisibility,
  canManageTemplate,
  canPublishGlobalTemplate,
  canUseTemplateBuilder,
} from "./policy.js";

export const SESSION_COOKIE = "webide_session";
export const CSRF_COOKIE = "webide_csrf";
export const CSRF_HEADER = "x-csrf-token";

export interface StrataTemplateClient {
  listImages(): Promise<StrataImageCatalogEntry[]>;
  createSandbox(req: CreateSandboxRequest): Promise<Sandbox>;
  stopSandbox(id: string): Promise<Sandbox>;
  deleteSandbox(id: string, purge?: boolean): Promise<void>;
  commitTemplate(sandboxId: string, req: CommitTemplateRequest): Promise<CommitTemplateResponse>;
  deleteImage(idOrRef: string): Promise<unknown>;
  terminalURL(sandboxId: string): string;
}

export interface TemplateBuilderDeps {
  config: TemplateBuilderConfig;
  prisma: PrismaClient;
  strata: StrataTemplateClient;
  metrics?: HearthMetrics;
  nowFn?: () => number;
}

function hashToken(token: string): string {
  return createHash("sha256").update(token).digest("hex");
}

function verifyCsrf(secret: string, token: string): boolean {
  const dot = token.lastIndexOf(".");
  if (dot <= 0) return false;
  const nonce = token.slice(0, dot);
  const sig = token.slice(dot + 1);
  const expected = createHmac("sha256", secret).update(`csrf:${nonce}`).digest("base64url");
  const a = Buffer.from(sig);
  const b = Buffer.from(expected);
  return a.length === b.length && timingSafeEqual(a, b);
}

function constantTimeBearerEqual(provided: string, expected: string): boolean {
  const a = createHash("sha256").update(provided).digest();
  const b = createHash("sha256").update(expected).digest();
  return timingSafeEqual(a, b);
}

function serializeTemplate(row: {
  id: string;
  slug: string;
  name: string;
  description: string | null;
  baseOs: string;
  ownerId: string;
  visibility: string;
  status: string;
  createdAt: Date;
  updatedAt: Date;
  versions?: Array<{
    id: string;
    version: string;
    strataImageId: string;
    strataImageRef: string;
    digestSha256: string;
    sizeBytes: bigint;
    changelog: string | null;
    status: string;
    createdAt: Date;
  }>;
}) {
  return {
    id: row.id,
    slug: row.slug,
    name: row.name,
    description: row.description,
    baseOs: row.baseOs,
    ownerId: row.ownerId,
    visibility: row.visibility,
    status: row.status,
    createdAt: row.createdAt.toISOString(),
    updatedAt: row.updatedAt.toISOString(),
    ...(row.versions
      ? {
          versions: row.versions.map((v) => ({
            id: v.id,
            version: v.version,
            strataImageId: v.strataImageId,
            strataImageRef: v.strataImageRef,
            digestSha256: v.digestSha256,
            sizeBytes: Number(v.sizeBytes),
            changelog: v.changelog,
            status: v.status,
            createdAt: v.createdAt.toISOString(),
          })),
        }
      : {}),
  };
}

function serializeSession(row: {
  id: string;
  templateId: string;
  targetVersion: string;
  baseImageRef: string;
  sandboxId: string | null;
  actorId: string;
  status: string;
  expiresAt: Date;
  errorMessage: string | null;
  createdAt: Date;
  updatedAt: Date;
}) {
  return {
    id: row.id,
    templateId: row.templateId,
    targetVersion: row.targetVersion,
    baseImageRef: row.baseImageRef,
    sandboxId: row.sandboxId,
    actorId: row.actorId,
    status: row.status,
    expiresAt: row.expiresAt.toISOString(),
    errorMessage: row.errorMessage,
    createdAt: row.createdAt.toISOString(),
    updatedAt: row.updatedAt.toISOString(),
  };
}

function redactInlineSecrets(input: string): string {
  return input
    .replace(/\bBearer\s+[A-Za-z0-9._~+/=-]{6,}/gi, "Bearer [REDACTED]")
    .replace(/-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----[\s\S]*?-----END [A-Z0-9 ]*PRIVATE KEY-----/g, "[REDACTED]")
    .replace(/\b(webide_session|webide_csrf)=([^;\s]+)/gi, (_m, n: string) => `${n}=[REDACTED]`);
}

function sanitizeMetadata(value: unknown): unknown {
  if (typeof value === "string") return redactInlineSecrets(value);
  if (value === null || typeof value !== "object") return value;
  if (Array.isArray(value)) return value.map(sanitizeMetadata);
  const out: Record<string, unknown> = {};
  for (const [k, v] of Object.entries(value as Record<string, unknown>)) {
    if (/^(authorization|cookie|password|token|secret|privatekey|key)$/i.test(k)) {
      out[k] = "[REDACTED]";
    } else {
      out[k] = sanitizeMetadata(v);
    }
  }
  return out;
}

async function writeAudit(
  prisma: PrismaClient,
  entry: {
    action: string;
    outcome: "success" | "failure" | "denied";
    userId?: string | null;
    requestId?: string | null;
    metadata?: Record<string, unknown>;
  },
): Promise<void> {
  await prisma.auditEvent
    .create({
      data: {
        action: entry.action,
        outcome: entry.outcome,
        userId: entry.userId ?? null,
        requestId: entry.requestId ?? null,
        ...(entry.metadata
          ? { metadataJson: sanitizeMetadata(entry.metadata) as object }
          : {}),
      },
    })
    .catch(() => {});
}

export async function cleanupExpiredBuildSessions(
  prisma: PrismaClient,
  strata: StrataTemplateClient,
  now = new Date(),
): Promise<number> {
  const expired = await prisma.templateBuildSession.findMany({
    where: {
      status: { in: ["RUNNING", "SEALING"] },
      expiresAt: { lte: now },
    },
    take: 50,
  });

  let cleaned = 0;
  for (const sess of expired) {
    if (sess.sandboxId) {
      await strata.stopSandbox(sess.sandboxId).catch(() => {});
      await strata.deleteSandbox(sess.sandboxId, true).catch(() => {});
    }
    await prisma.templateBuildSession.update({
      where: { id: sess.id },
      data: {
        status: "EXPIRED",
        errorMessage: "Build session expired and ephemeral sandbox was cleaned up",
      },
    });
    cleaned++;
  }
  return cleaned;
}

declare module "fastify" {
  interface FastifyRequest {
    tbUser?: User;
  }
}

export async function buildTemplateBuilderApp(deps: TemplateBuilderDeps): Promise<FastifyInstance> {
  const { config, prisma, strata } = deps;
  const metrics = deps.metrics ?? createHearthMetrics();
  const nowFn = deps.nowFn ?? Date.now;

  const app = Fastify({
    logger: {
      level: config.LOG_LEVEL,
      redact: {
        paths: [
          "req.headers.authorization",
          "req.headers.cookie",
          'req.headers["x-csrf-token"]',
          "*.password",
          "*.token",
          "*.secret",
          "*.privateKey",
          "*.key",
        ],
        censor: "[REDACTED]",
      },
    },
    bodyLimit: 512 * 1024,
  });

  await app.register(helmet, {
    contentSecurityPolicy: {
      directives: { defaultSrc: ["'none'"], frameAncestors: ["'none'"] },
    },
    frameguard: { action: "deny" },
    noSniff: true,
  });
  await app.register(cors, {
    origin: config.WEB_ORIGIN.split(",").map((s) => s.trim()),
    credentials: true,
    methods: ["GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"],
  });
  await app.register(cookie);

  app.addHook("onResponse", async (request, reply) => {
    metrics.recordHttpRequest("template-builder", request.method, reply.statusCode);
  });

  // Always enforce no-store on all builder API routes including errors.
  app.addHook("onSend", async (request, reply, payload) => {
    if (request.url.startsWith("/api/v1/template-builder")) {
      reply.header("Cache-Control", "no-store");
      reply.header("Pragma", "no-cache");
    }
    return payload;
  });

  app.setErrorHandler((err, request, reply) => {
    if (err instanceof ZodError) {
      return reply.status(400).send({
        error: {
          code: "VALIDATION_ERROR",
          message: "Request validation failed",
          requestId: request.id,
          details: err.issues.map((i) => ({ path: i.path.join("."), message: i.message })),
        },
      });
    }
    const rawStatus =
      typeof (err as { statusCode?: number }).statusCode === "number"
        ? (err as { statusCode: number }).statusCode
        : typeof (err as { status?: number }).status === "number"
          ? (err as { status: number }).status
          : 500;
    const statusCode = rawStatus >= 400 && rawStatus <= 599 ? rawStatus : 500;
    const code = (err as { code?: string }).code ?? (statusCode >= 500 ? "INTERNAL" : "ERROR");
    return reply.status(statusCode).send({
      error: {
        code,
        message:
          statusCode >= 500
            ? "Internal server error"
            : redactInlineSecrets(err instanceof Error ? err.message : String(err)),
        requestId: request.id,
      },
    });
  });

  // Ops probes (independent of TEMPLATE_BUILDER_ENABLED).
  app.get("/healthz", async () => ({ status: "ok", service: "template-builder" }));
  app.get("/readyz", async (_req, reply) => {
    try {
      await prisma.$queryRaw`SELECT 1`;
      return { status: "ready", enabled: config.TEMPLATE_BUILDER_ENABLED, accessMode: config.accessMode };
    } catch {
      return reply.status(503).send({ status: "not_ready" });
    }
  });
  app.get("/metrics", async (request, reply) => {
    if (config.METRICS_TOKEN) {
      const auth = request.headers.authorization ?? "";
      const token = auth.startsWith("Bearer ") ? auth.slice(7).trim() : "";
      if (!token || !constantTimeBearerEqual(token, config.METRICS_TOKEN)) {
        return reply.status(401).send({ error: { code: "UNAUTHORIZED", message: "Invalid metrics token" } });
      }
    }
    reply.header("Content-Type", "text/plain; version=0.0.4; charset=utf-8");
    return reply.send(metrics.render());
  });

  // Simple bounded sliding-window rate limiter on builder mutations.
  const rateBuckets = new Map<string, number[]>();
  const isMutation = (m: string) => m === "POST" || m === "PUT" || m === "PATCH" || m === "DELETE";

  const requireBuilderAccess = async (request: FastifyRequest, reply: import("fastify").FastifyReply) => {
    if (!config.TEMPLATE_BUILDER_ENABLED) {
      return reply.status(503).send({
        error: {
          code: "template_builder_disabled",
          message: "Template Builder service is disabled",
          requestId: request.id,
        },
      });
    }

    // Enforce CSRF on cookie-authenticated mutations.
    const sessionToken = request.cookies[SESSION_COOKIE];
    if (isMutation(request.method) && sessionToken) {
      const cookieCsrf = request.cookies[CSRF_COOKIE];
      const headerCsrf = request.headers[CSRF_HEADER];
      const header = Array.isArray(headerCsrf) ? headerCsrf[0] : headerCsrf;
      if (!cookieCsrf || !header || cookieCsrf !== header || !verifyCsrf(config.SESSION_SECRET, header)) {
        return reply.status(403).send({
          error: { code: "CSRF_INVALID", message: "CSRF token missing or invalid", requestId: request.id },
        });
      }
    }

    if (!sessionToken || sessionToken.length > 128) {
      return reply.status(401).send({
        error: { code: "UNAUTHENTICATED", message: "Authentication required", requestId: request.id },
      });
    }
    const session = await prisma.session.findUnique({
      where: { tokenHash: hashToken(sessionToken) },
      include: { user: true },
    });
    if (!session || session.revokedAt || session.expiresAt.getTime() <= nowFn() || session.user.status !== "ACTIVE") {
      return reply.status(401).send({
        error: { code: "SESSION_INVALID", message: "Session is invalid or expired", requestId: request.id },
      });
    }

    if (!canUseTemplateBuilder(session.user.role, config.accessMode)) {
      await writeAudit(prisma, {
        action: "template.access.denied",
        outcome: "denied",
        userId: session.user.id,
        requestId: request.id,
        metadata: {
          role: session.user.role,
          accessMode: config.accessMode,
          path: request.url.split("?")[0],
        },
      });
      return reply.status(403).send({
        error: {
          code: "TEMPLATE_BUILDER_FORBIDDEN",
          message: "You do not have permission to use Template Builder",
          requestId: request.id,
        },
      });
    }

    if (isMutation(request.method)) {
      const now = nowFn();
      const cutoff = now - config.TEMPLATE_BUILDER_RATE_LIMIT_WINDOW_MS;
      const key = `tb:${session.user.id}`;
      const recent = (rateBuckets.get(key) ?? []).filter((t) => t > cutoff);
      if (recent.length >= config.TEMPLATE_BUILDER_RATE_LIMIT_MAX) {
        return reply.status(429).send({
          error: { code: "RATE_LIMITED", message: "Too many Template Builder requests", requestId: request.id },
        });
      }
      recent.push(now);
      rateBuckets.set(key, recent);
    }

    request.tbUser = session.user;
  };

  app.get(
    "/api/v1/template-builder/base-images",
    { preHandler: [requireBuilderAccess] },
    async (request) => {
      const user = request.tbUser!;
      const [strataImages, publishedTemplates] = await Promise.all([
        strata.listImages(),
        prisma.template.findMany({
          where: {
            status: "PUBLISHED",
            OR: [{ visibility: "GLOBAL" }, { ownerId: user.id }],
          },
          include: {
            versions: {
              where: { status: "PUBLISHED" },
              orderBy: { createdAt: "desc" },
            },
          },
          orderBy: { updatedAt: "desc" },
        }),
      ]);

      return {
        images: strataImages,
        templates: publishedTemplates.map(serializeTemplate),
      };
    },
  );

  app.get(
    "/api/v1/template-builder/templates",
    { preHandler: [requireBuilderAccess] },
    async (request) => {
      const user = request.tbUser!;
      const isPrivileged = user.role === "OWNER" || (config.accessMode === "admin_only" && user.role === "ADMIN");
      const rows = await prisma.template.findMany({
        where: isPrivileged ? {} : { OR: [{ visibility: "GLOBAL" }, { ownerId: user.id }] },
        include: {
          versions: { orderBy: { createdAt: "desc" } },
        },
        orderBy: { updatedAt: "desc" },
      });
      return { templates: rows.map(serializeTemplate) };
    },
  );

  app.post(
    "/api/v1/template-builder/templates",
    { preHandler: [requireBuilderAccess] },
    async (request, reply) => {
      const user = request.tbUser!;
      const input = CreateTemplateSchema.parse(request.body ?? {});

      if (!canCreateTemplateWithVisibility(user.role, input.visibility, config.accessMode)) {
        await writeAudit(prisma, {
          action: "template.access.denied",
          outcome: "denied",
          userId: user.id,
          requestId: request.id,
          metadata: { role: user.role, requestedVisibility: input.visibility, accessMode: config.accessMode },
        });
        return reply.status(403).send({
          error: {
            code: "GLOBAL_PUBLISH_FORBIDDEN",
            message: "Only privileged operators can create GLOBAL templates",
            requestId: request.id,
          },
        });
      }

      const existing = await prisma.template.findUnique({ where: { slug: input.slug } });
      if (existing) {
        return reply.status(409).send({
          error: {
            code: "TEMPLATE_SLUG_EXISTS",
            message: `Template slug '${input.slug}' already exists`,
            requestId: request.id,
          },
        });
      }

      const created = await prisma.template.create({
        data: {
          slug: input.slug,
          name: input.name,
          description: input.description ?? null,
          baseOs: input.baseOs,
          ownerId: user.id,
          visibility: input.visibility,
          status: "DRAFT",
        },
        include: { versions: true },
      });

      await writeAudit(prisma, {
        action: "template.created",
        outcome: "success",
        userId: user.id,
        requestId: request.id,
        metadata: { templateId: created.id, slug: created.slug, visibility: created.visibility },
      });

      return reply.status(201).send(serializeTemplate(created));
    },
  );

  app.post(
    "/api/v1/template-builder/sessions",
    { preHandler: [requireBuilderAccess] },
    async (request, reply) => {
      const user = request.tbUser!;
      const input = StartBuildSessionSchema.parse(request.body ?? {});

      await cleanupExpiredBuildSessions(prisma, strata, new Date(nowFn()));

      const template = await prisma.template.findUnique({ where: { id: input.templateId } });
      if (!template || !canManageTemplate(user, template, config.accessMode)) {
        return reply.status(template ? 403 : 404).send({
          error: {
            code: template ? "TEMPLATE_FORBIDDEN" : "TEMPLATE_NOT_FOUND",
            message: template ? "Not permitted to build versions for this template" : "Template not found",
            requestId: request.id,
          },
        });
      }

      const existingVersion = await prisma.templateVersion.findUnique({
        where: {
          templateId_version: {
            templateId: template.id,
            version: input.targetVersion,
          },
        },
      });
      if (existingVersion) {
        return reply.status(409).send({
          error: {
            code: "TEMPLATE_VERSION_EXISTS",
            message: `Version '${input.targetVersion}' already exists for template '${template.slug}'`,
            requestId: request.id,
          },
        });
      }

      const [userActive, globalActive] = await Promise.all([
        prisma.templateBuildSession.count({
          where: { actorId: user.id, status: { in: ["RUNNING", "SEALING"] } },
        }),
        prisma.templateBuildSession.count({
          where: { status: { in: ["RUNNING", "SEALING"] } },
        }),
      ]);
      if (userActive >= config.MAX_CONCURRENT_BUILDS_PER_USER) {
        return reply.status(429).send({
          error: {
            code: "BUILD_SESSION_LIMIT_USER",
            message: `Maximum concurrent build sessions per user (${config.MAX_CONCURRENT_BUILDS_PER_USER}) reached`,
            requestId: request.id,
          },
        });
      }
      if (globalActive >= config.MAX_CONCURRENT_BUILDS_GLOBAL) {
        return reply.status(429).send({
          error: {
            code: "BUILD_SESSION_LIMIT_GLOBAL",
            message: `Maximum concurrent build sessions globally (${config.MAX_CONCURRENT_BUILDS_GLOBAL}) reached`,
            requestId: request.id,
          },
        });
      }

      const ttlMinutes = Math.min(input.ttlMinutes, 180);
      const expiresAt = new Date(nowFn() + ttlMinutes * 60_000);
      const builderSandboxName = `tplbuild-${template.slug.slice(0, 20)}-${Date.now().toString(36)}`;

      const sb = await strata.createSandbox({
        owner_id: `tplbuilder:${user.id}`,
        name: builderSandboxName,
        username: "builder",
        image: input.baseImageRef,
        keep_alive: false,
      });

      const session = await prisma.templateBuildSession.create({
        data: {
          templateId: template.id,
          targetVersion: input.targetVersion,
          baseImageRef: input.baseImageRef,
          sandboxId: sb.id,
          actorId: user.id,
          status: "RUNNING",
          expiresAt,
        },
      });

      await writeAudit(prisma, {
        action: "template.build.start",
        outcome: "success",
        userId: user.id,
        requestId: request.id,
        metadata: {
          sessionId: session.id,
          templateId: template.id,
          targetVersion: input.targetVersion,
          baseImageRef: input.baseImageRef,
          sandboxId: sb.id,
          expiresAt: expiresAt.toISOString(),
        },
      });

      return reply.status(201).send({
        session: serializeSession(session),
        sandbox: {
          id: sb.id,
          name: sb.name,
          state: sb.state,
          terminalUrl: strata.terminalURL(sb.id),
        },
      });
    },
  );

  app.post(
    "/api/v1/template-builder/sessions/:id/seal",
    { preHandler: [requireBuilderAccess] },
    async (request, reply) => {
      const user = request.tbUser!;
      const { id } = request.params as { id: string };
      const input = SealBuildSessionSchema.parse(request.body ?? {});

      const session = await prisma.templateBuildSession.findUnique({
        where: { id },
        include: { template: true },
      });
      if (!session || !canManageTemplate(user, session.template, config.accessMode)) {
        return reply.status(session ? 403 : 404).send({
          error: {
            code: session ? "TEMPLATE_FORBIDDEN" : "BUILD_SESSION_NOT_FOUND",
            message: session ? "Not permitted to seal this build session" : "Build session not found",
            requestId: request.id,
          },
        });
      }
      if (session.status !== "RUNNING" || !session.sandboxId) {
        return reply.status(409).send({
          error: {
            code: "BUILD_SESSION_INVALID_STATE",
            message: `Cannot seal session in state ${session.status}`,
            requestId: request.id,
          },
        });
      }

      await prisma.templateBuildSession.update({
        where: { id: session.id },
        data: { status: "SEALING" },
      });

      try {
        await strata.stopSandbox(session.sandboxId).catch(() => {});
        const committed = await strata.commitTemplate(session.sandboxId, {
          templateSlug: session.template.slug,
          versionTag: session.targetVersion,
          ...(session.template.description ? { description: session.template.description } : {}),
          ...(input.scrubPaths ? { scrubPaths: input.scrubPaths } : {}),
        });

        const version = await prisma.templateVersion.create({
          data: {
            templateId: session.template.id,
            version: session.targetVersion,
            strataImageId: committed.id,
            strataImageRef: committed.imageRef,
            digestSha256: committed.digest,
            sizeBytes: BigInt(committed.sizeBytes),
            changelog: input.changelog ?? null,
            status: "BUILDING",
            createdById: user.id,
          },
        });

        await strata.deleteSandbox(session.sandboxId, true).catch(() => {});
        await prisma.templateBuildSession.update({
          where: { id: session.id },
          data: { status: "COMPLETED" },
        });

        await writeAudit(prisma, {
          action: "template.version.seal",
          outcome: "success",
          userId: user.id,
          requestId: request.id,
          metadata: {
            sessionId: session.id,
            templateId: session.template.id,
            versionId: version.id,
            version: version.version,
            strataImageRef: version.strataImageRef,
            digestSha256: version.digestSha256,
          },
        });

        return reply.status(201).send({
          version: {
            id: version.id,
            templateId: version.templateId,
            version: version.version,
            strataImageId: version.strataImageId,
            strataImageRef: version.strataImageRef,
            digestSha256: version.digestSha256,
            sizeBytes: Number(version.sizeBytes),
            changelog: version.changelog,
            status: version.status,
            createdAt: version.createdAt.toISOString(),
          },
          scrub: committed.scrub ?? null,
        });
      } catch (err) {
        const msg = redactInlineSecrets(err instanceof Error ? err.message : "seal failed");
        await prisma.templateBuildSession.update({
          where: { id: session.id },
          data: { status: "FAILED", errorMessage: msg },
        });
        await writeAudit(prisma, {
          action: "template.version.seal",
          outcome: "failure",
          userId: user.id,
          requestId: request.id,
          metadata: { sessionId: session.id, templateId: session.template.id, error: msg },
        });
        return reply.status(502).send({
          error: { code: "TEMPLATE_SEAL_FAILED", message: msg, requestId: request.id },
        });
      }
    },
  );

  app.delete(
    "/api/v1/template-builder/sessions/:id",
    { preHandler: [requireBuilderAccess] },
    async (request, reply) => {
      const user = request.tbUser!;
      const { id } = request.params as { id: string };
      const session = await prisma.templateBuildSession.findUnique({
        where: { id },
        include: { template: true },
      });
      if (!session || !canManageTemplate(user, session.template, config.accessMode)) {
        return reply.status(session ? 403 : 404).send({
          error: {
            code: session ? "TEMPLATE_FORBIDDEN" : "BUILD_SESSION_NOT_FOUND",
            message: session ? "Not permitted to cancel this build session" : "Build session not found",
            requestId: request.id,
          },
        });
      }
      if (session.sandboxId && (session.status === "RUNNING" || session.status === "SEALING")) {
        await strata.stopSandbox(session.sandboxId).catch(() => {});
        await strata.deleteSandbox(session.sandboxId, true).catch(() => {});
      }
      await prisma.templateBuildSession.update({
        where: { id: session.id },
        data: { status: "EXPIRED", errorMessage: "Cancelled by operator" },
      });
      await writeAudit(prisma, {
        action: "template.build.cancelled",
        outcome: "success",
        userId: user.id,
        requestId: request.id,
        metadata: { sessionId: session.id, templateId: session.templateId },
      });
      return reply.status(204).send();
    },
  );

  app.post(
    "/api/v1/template-builder/templates/:id/versions/:versionId/publish",
    { preHandler: [requireBuilderAccess] },
    async (request, reply) => {
      const user = request.tbUser!;
      const { id, versionId } = request.params as { id: string; versionId: string };
      const body = PublishTemplateVersionSchema.parse(request.body ?? {});

      const template = await prisma.template.findUnique({ where: { id } });
      if (!template || !canManageTemplate(user, template, config.accessMode)) {
        return reply.status(template ? 403 : 404).send({
          error: {
            code: template ? "TEMPLATE_FORBIDDEN" : "TEMPLATE_NOT_FOUND",
            message: template ? "Not permitted to publish this template" : "Template not found",
            requestId: request.id,
          },
        });
      }

      const targetVisibility = body.visibility ?? template.visibility;
      if (targetVisibility === "GLOBAL" && !canPublishGlobalTemplate(user.role, config.accessMode)) {
        await writeAudit(prisma, {
          action: "template.access.denied",
          outcome: "denied",
          userId: user.id,
          requestId: request.id,
          metadata: { role: user.role, templateId: template.id, action: "publish_global" },
        });
        return reply.status(403).send({
          error: {
            code: "GLOBAL_PUBLISH_FORBIDDEN",
            message: "Only privileged operators can publish GLOBAL templates",
            requestId: request.id,
          },
        });
      }

      const version = await prisma.templateVersion.findFirst({
        where: { id: versionId, templateId: template.id },
      });
      if (!version) {
        return reply.status(404).send({
          error: { code: "TEMPLATE_VERSION_NOT_FOUND", message: "Template version not found", requestId: request.id },
        });
      }

      const [updatedVersion, updatedTemplate] = await prisma.$transaction([
        prisma.templateVersion.update({
          where: { id: version.id },
          data: { status: "PUBLISHED" },
        }),
        prisma.template.update({
          where: { id: template.id },
          data: { status: "PUBLISHED", visibility: targetVisibility },
        }),
      ]);

      await writeAudit(prisma, {
        action: "template.version.publish",
        outcome: "success",
        userId: user.id,
        requestId: request.id,
        metadata: {
          templateId: updatedTemplate.id,
          versionId: updatedVersion.id,
          version: updatedVersion.version,
          visibility: updatedTemplate.visibility,
        },
      });

      return {
        templateId: updatedTemplate.id,
        versionId: updatedVersion.id,
        status: updatedVersion.status,
        visibility: updatedTemplate.visibility,
      };
    },
  );

  app.post(
    "/api/v1/template-builder/templates/:id/versions/:versionId/archive",
    { preHandler: [requireBuilderAccess] },
    async (request, reply) => {
      const user = request.tbUser!;
      const { id, versionId } = request.params as { id: string; versionId: string };
      const template = await prisma.template.findUnique({ where: { id } });
      if (!template || !canManageTemplate(user, template, config.accessMode)) {
        return reply.status(template ? 403 : 404).send({
          error: {
            code: template ? "TEMPLATE_FORBIDDEN" : "TEMPLATE_NOT_FOUND",
            message: template ? "Not permitted to archive this template" : "Template not found",
            requestId: request.id,
          },
        });
      }

      const version = await prisma.templateVersion.findFirst({
        where: { id: versionId, templateId: template.id },
      });
      if (!version) {
        return reply.status(404).send({
          error: { code: "TEMPLATE_VERSION_NOT_FOUND", message: "Template version not found", requestId: request.id },
        });
      }

      const updated = await prisma.templateVersion.update({
        where: { id: version.id },
        data: { status: "DEPRECATED" },
      });
      await writeAudit(prisma, {
        action: "template.version.archive",
        outcome: "success",
        userId: user.id,
        requestId: request.id,
        metadata: { templateId: template.id, versionId: version.id, version: version.version },
      });
      return {
        templateId: template.id,
        versionId: updated.id,
        status: updated.status,
      };
    },
  );

  return app;
}
