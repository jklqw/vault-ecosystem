import { createHash, createHmac } from "node:crypto";
import { describe, expect, it, vi } from "vitest";
import { CreateSandboxSchema } from "@ide/contracts";
import type { PrismaClient, User } from "@prisma/client";
import { loadTemplateBuilderConfig } from "./config.js";
import {
  CSRF_COOKIE,
  CSRF_HEADER,
  SESSION_COOKIE,
  buildTemplateBuilderApp,
  cleanupExpiredBuildSessions,
  type StrataTemplateClient,
} from "./server.js";

const TEST_SECRET = "security-test-secret-0123456789abcdef-long";

function hashToken(tok: string): string {
  return createHash("sha256").update(tok).digest("hex");
}

function makeCsrf(secret = TEST_SECRET): string {
  const nonce = "nonce-h067-sec";
  const sig = createHmac("sha256", secret).update(`csrf:${nonce}`).digest("base64url");
  return `${nonce}.${sig}`;
}

function makeUser(id: string, role: User["role"]): User {
  const now = new Date();
  return {
    id,
    email: `${id}@example.test`,
    emailNorm: `${id}@example.test`,
    passwordHash: "!locked",
    displayName: id,
    status: "ACTIVE",
    role,
    createdAt: now,
    updatedAt: now,
  };
}

interface StoredTemplate {
  id: string;
  slug: string;
  name: string;
  description: string | null;
  baseOs: string;
  ownerId: string;
  visibility: "PRIVATE" | "GLOBAL";
  status: "DRAFT" | "PUBLISHED" | "ARCHIVED";
  createdAt: Date;
  updatedAt: Date;
}

interface StoredVersion {
  id: string;
  templateId: string;
  version: string;
  strataImageId: string;
  strataImageRef: string;
  digestSha256: string;
  sizeBytes: bigint;
  changelog: string | null;
  status: "BUILDING" | "PUBLISHED" | "DEPRECATED";
  createdById: string | null;
  createdAt: Date;
}

interface StoredSession {
  id: string;
  templateId: string;
  targetVersion: string;
  baseImageRef: string;
  sandboxId: string | null;
  actorId: string;
  status: "PENDING" | "RUNNING" | "SEALING" | "COMPLETED" | "FAILED" | "EXPIRED";
  expiresAt: Date;
  errorMessage: string | null;
  createdAt: Date;
  updatedAt: Date;
}

function makeHarness(opts: {
  accessMode: "owner_only" | "admin_only" | "users_private";
  enabled?: boolean;
  maxPerUser?: number;
  maxGlobal?: number;
  nowFn?: () => number;
  commitError?: Error;
}) {
  const users = new Map<string, User>([
    ["owner1", makeUser("owner1", "OWNER")],
    ["admin1", makeUser("admin1", "ADMIN")],
    ["user1", makeUser("user1", "USER")],
    ["user2", makeUser("user2", "USER")],
    ["user3", makeUser("user3", "USER")],
  ]);
  const sessionsByHash = new Map<string, { user: User; expiresAt: Date; revokedAt: Date | null }>();
  const templates = new Map<string, StoredTemplate>();
  const versions = new Map<string, StoredVersion>();
  const buildSessions = new Map<string, StoredSession>();
  const audits: Array<Record<string, unknown>> = [];

  let tSeq = 0;
  let vSeq = 0;
  let sSeq = 0;

  function authHeaders(userId: string, withCsrf = true) {
    const user = users.get(userId)!;
    const raw = `tok_${userId}_${Math.random().toString(36).slice(2)}`;
    sessionsByHash.set(hashToken(raw), {
      user,
      expiresAt: new Date(Date.now() + 3_600_000),
      revokedAt: null,
    });
    if (!withCsrf) {
      return { cookie: `${SESSION_COOKIE}=${raw}` };
    }
    const csrf = makeCsrf();
    return {
      cookie: `${SESSION_COOKIE}=${raw}; ${CSRF_COOKIE}=${csrf}`,
      [CSRF_HEADER]: csrf,
    };
  }

  const prisma = {
    $queryRaw: vi.fn(async () => [{ "?column?": 1 }]),
    session: {
      findUnique: vi.fn(async ({ where }: { where: { tokenHash: string } }) => {
        const s = sessionsByHash.get(where.tokenHash);
        return s ? { ...s, id: "s1", userId: s.user.id } : null;
      }),
    },
    template: {
      findMany: vi.fn(async () =>
        [...templates.values()].map((t) => ({
          ...t,
          versions: [...versions.values()].filter((v) => v.templateId === t.id),
        })),
      ),
      findUnique: vi.fn(async ({ where }: { where: { id?: string; slug?: string } }) => {
        if (where.id) return templates.get(where.id) ?? null;
        if (where.slug) return [...templates.values()].find((t) => t.slug === where.slug) ?? null;
        return null;
      }),
      create: vi.fn(async ({ data }: { data: Omit<StoredTemplate, "id" | "createdAt" | "updatedAt"> }) => {
        tSeq += 1;
        const now = new Date();
        const row: StoredTemplate = { id: `tpl_${tSeq}`, ...data, createdAt: now, updatedAt: now };
        templates.set(row.id, row);
        return { ...row, versions: [] };
      }),
      update: vi.fn(async ({ where, data }: { where: { id: string }; data: Partial<StoredTemplate> }) => {
        const prev = templates.get(where.id)!;
        const next: StoredTemplate = { ...prev, ...data, updatedAt: new Date() };
        templates.set(where.id, next);
        return next;
      }),
    },
    templateVersion: {
      findUnique: vi.fn(async () => null),
      findFirst: vi.fn(async ({ where }: { where: { id: string; templateId: string } }) => {
        const v = versions.get(where.id);
        return v && v.templateId === where.templateId ? v : null;
      }),
      create: vi.fn(async ({ data }: { data: Omit<StoredVersion, "id" | "createdAt"> }) => {
        vSeq += 1;
        const row: StoredVersion = { id: `ver_${vSeq}`, ...data, createdAt: new Date() };
        versions.set(row.id, row);
        return row;
      }),
      update: vi.fn(async ({ where, data }: { where: { id: string }; data: Partial<StoredVersion> }) => {
        const prev = versions.get(where.id)!;
        const next: StoredVersion = { ...prev, ...data };
        versions.set(where.id, next);
        return next;
      }),
    },
    templateBuildSession: {
      findMany: vi.fn(async ({ where }: { where: { status?: { in: string[] }; expiresAt?: { lte: Date } } }) =>
        [...buildSessions.values()].filter((s) => {
          if (where.status?.in && !where.status.in.includes(s.status)) return false;
          if (where.expiresAt?.lte && s.expiresAt.getTime() > where.expiresAt.lte.getTime()) return false;
          return true;
        }),
      ),
      findUnique: vi.fn(async ({ where }: { where: { id: string } }) => {
        const s = buildSessions.get(where.id);
        return s ? { ...s, template: templates.get(s.templateId)! } : null;
      }),
      count: vi.fn(async ({ where }: { where: { actorId?: string; status?: { in: string[] } } }) =>
        [...buildSessions.values()].filter((s) => {
          if (where.actorId && s.actorId !== where.actorId) return false;
          if (where.status?.in && !where.status.in.includes(s.status)) return false;
          return true;
        }).length,
      ),
      create: vi.fn(
        async ({
          data,
        }: {
          data: Omit<StoredSession, "id" | "createdAt" | "updatedAt" | "errorMessage">;
        }) => {
          sSeq += 1;
          const now = new Date();
          const row: StoredSession = {
            id: `bs_${sSeq}`,
            ...data,
            errorMessage: null,
            createdAt: now,
            updatedAt: now,
          };
          buildSessions.set(row.id, row);
          return row;
        },
      ),
      update: vi.fn(async ({ where, data }: { where: { id: string }; data: Partial<StoredSession> }) => {
        const prev = buildSessions.get(where.id)!;
        const next: StoredSession = { ...prev, ...data, updatedAt: new Date() };
        buildSessions.set(where.id, next);
        return next;
      }),
    },
    auditEvent: {
      create: vi.fn(async ({ data }: { data: Record<string, unknown> }) => {
        audits.push(data);
        return data;
      }),
    },
    $transaction: vi.fn(async (ops: Promise<unknown>[]) => Promise.all(ops)),
  } as unknown as PrismaClient;

  const strata: StrataTemplateClient = {
    listImages: vi.fn(async () => []),
    createSandbox: vi.fn(async (req) => ({
      id: `sbx_${req.name}`,
      owner_id: req.owner_id,
      name: req.name,
      state: "running",
      image: req.image,
    })) as unknown as StrataTemplateClient["createSandbox"],
    stopSandbox: vi.fn(async (id) => ({ id, state: "stopped" })) as unknown as StrataTemplateClient["stopSandbox"],
    deleteSandbox: vi.fn(async () => undefined),
    commitTemplate: vi.fn(async (sandboxId, req) => {
      if (opts.commitError) throw opts.commitError;
      return {
        id: `img_${req.templateSlug}_${req.versionTag}`,
        name: req.templateSlug,
        tag: req.versionTag,
        imageRef: `${req.templateSlug}:${req.versionTag}`,
        canonicalRef: `${req.templateSlug}@${req.versionTag}`,
        digest: "sha256:abcdef",
        sizeBytes: 1000,
        baseOs: "ubuntu-24.04",
        immutable: true,
        sourceSandbox: sandboxId,
      };
    }),
    deleteImage: vi.fn(async () => ({ deleted: true })),
    terminalURL: vi.fn((id) => `ws://127.0.0.1:4100/v1/sandboxes/${id}/pty`),
  };

  const config = loadTemplateBuilderConfig({
    DATABASE_URL: "postgresql://test:test@127.0.0.1:5432/test",
    SESSION_SECRET: TEST_SECRET,
    TEMPLATE_BUILDER_ENABLED: opts.enabled === false ? "false" : "true",
    TEMPLATE_BUILDER_ACCESS: opts.accessMode,
    MAX_CONCURRENT_BUILDS_PER_USER: String(opts.maxPerUser ?? 1),
    MAX_CONCURRENT_BUILDS_GLOBAL: String(opts.maxGlobal ?? 2),
  });

  return { config, prisma, strata, audits, buildSessions, templates, authHeaders };
}

describe("template-builder security boundaries (H067)", () => {
  it("owner_only blocks both regular USER and ADMIN with 403 and no-store", async () => {
    const h = makeHarness({ accessMode: "owner_only" });
    const app = await buildTemplateBuilderApp({ config: h.config, prisma: h.prisma, strata: h.strata });

    for (const actor of ["user1", "admin1"]) {
      const res = await app.inject({
        method: "GET",
        url: "/api/v1/template-builder/base-images",
        headers: h.authHeaders(actor),
      });
      expect(res.statusCode).toBe(403);
      expect(res.json().error.code).toBe("TEMPLATE_BUILDER_FORBIDDEN");
      expect(res.headers["cache-control"]).toBe("no-store");
    }

    expect(h.audits.filter((a) => a.action === "template.access.denied")).toHaveLength(2);
    await app.close();
  });

  it("users_private allows private templates but blocks GLOBAL creation/publish and cross-tenant access", async () => {
    const h = makeHarness({ accessMode: "users_private" });
    const app = await buildTemplateBuilderApp({ config: h.config, prisma: h.prisma, strata: h.strata });
    const u1 = h.authHeaders("user1");
    const u2 = h.authHeaders("user2");

    // USER cannot create GLOBAL template
    const badGlobal = await app.inject({
      method: "POST",
      url: "/api/v1/template-builder/templates",
      headers: u1,
      payload: { slug: "u1-global", name: "Global Attempt", visibility: "GLOBAL" },
    });
    expect(badGlobal.statusCode).toBe(403);
    expect(badGlobal.json().error.code).toBe("GLOBAL_PUBLISH_FORBIDDEN");

    // USER1 creates PRIVATE template
    const created = await app.inject({
      method: "POST",
      url: "/api/v1/template-builder/templates",
      headers: u1,
      payload: { slug: "u1-priv", name: "U1 Private", visibility: "PRIVATE" },
    });
    expect(created.statusCode).toBe(201);
    const tplId = created.json().id;

    // USER1 starts a session
    const started = await app.inject({
      method: "POST",
      url: "/api/v1/template-builder/sessions",
      headers: u1,
      payload: { templateId: tplId, targetVersion: "1.0.0", baseImageRef: "ubuntu-24.04@1.0.1" },
    });
    expect(started.statusCode).toBe(201);
    const sessId = started.json().session.id;

    // USER2 cannot start, seal, or cancel USER1's private template/session
    const stealStart = await app.inject({
      method: "POST",
      url: "/api/v1/template-builder/sessions",
      headers: u2,
      payload: { templateId: tplId, targetVersion: "2.0.0", baseImageRef: "ubuntu-24.04@1.0.1" },
    });
    expect(stealStart.statusCode).toBe(403);

    const stealSeal = await app.inject({
      method: "POST",
      url: `/api/v1/template-builder/sessions/${sessId}/seal`,
      headers: u2,
      payload: {},
    });
    expect(stealSeal.statusCode).toBe(403);

    const stealDel = await app.inject({
      method: "DELETE",
      url: `/api/v1/template-builder/sessions/${sessId}`,
      headers: u2,
    });
    expect(stealDel.statusCode).toBe(403);

    // USER1 seals then tries to promote PRIVATE -> GLOBAL
    const sealed = await app.inject({
      method: "POST",
      url: `/api/v1/template-builder/sessions/${sessId}/seal`,
      headers: u1,
      payload: {},
    });
    expect(sealed.statusCode).toBe(201);

    const promote = await app.inject({
      method: "POST",
      url: `/api/v1/template-builder/templates/${tplId}/versions/${sealed.json().version.id}/publish`,
      headers: u1,
      payload: { visibility: "GLOBAL" },
    });
    expect(promote.statusCode).toBe(403);
    expect(promote.json().error.code).toBe("GLOBAL_PUBLISH_FORBIDDEN");

    await app.close();
  });

  it("returns 503 template_builder_disabled when kill switch is off", async () => {
    const h = makeHarness({ accessMode: "owner_only", enabled: false });
    const app = await buildTemplateBuilderApp({ config: h.config, prisma: h.prisma, strata: h.strata });

    const res = await app.inject({
      method: "GET",
      url: "/api/v1/template-builder/base-images",
      headers: h.authHeaders("owner1"),
    });
    expect(res.statusCode).toBe(503);
    expect(res.json().error.code).toBe("template_builder_disabled");
    expect(res.headers["cache-control"]).toBe("no-store");

    await app.close();
  });

  it("enforces per-user and global concurrent build caps and expires abandoned sandboxes", async () => {
    let nowMs = 1_700_000_000_000;
    const h = makeHarness({
      accessMode: "users_private",
      maxPerUser: 1,
      maxGlobal: 2,
      nowFn: () => nowMs,
    });
    const app = await buildTemplateBuilderApp({
      config: h.config,
      prisma: h.prisma,
      strata: h.strata,
      nowFn: () => nowMs,
    });

    const u1 = h.authHeaders("user1");
    const u2 = h.authHeaders("user2");
    const u3 = h.authHeaders("user3");

    const t1 = (
      await app.inject({
        method: "POST",
        url: "/api/v1/template-builder/templates",
        headers: u1,
        payload: { slug: "cap-t1", name: "Cap T1" },
      })
    ).json().id;
    const t2 = (
      await app.inject({
        method: "POST",
        url: "/api/v1/template-builder/templates",
        headers: u2,
        payload: { slug: "cap-t2", name: "Cap T2" },
      })
    ).json().id;
    const t3 = (
      await app.inject({
        method: "POST",
        url: "/api/v1/template-builder/templates",
        headers: u3,
        payload: { slug: "cap-t3", name: "Cap T3" },
      })
    ).json().id;

    const s1 = await app.inject({
      method: "POST",
      url: "/api/v1/template-builder/sessions",
      headers: u1,
      payload: { templateId: t1, targetVersion: "1.0.0", baseImageRef: "ubuntu-24.04@1.0.1", ttlMinutes: 10 },
    });
    expect(s1.statusCode).toBe(201);

    // Same user hits per-user cap (429)
    const s1Dup = await app.inject({
      method: "POST",
      url: "/api/v1/template-builder/sessions",
      headers: u1,
      payload: { templateId: t1, targetVersion: "1.0.1", baseImageRef: "ubuntu-24.04@1.0.1" },
    });
    expect(s1Dup.statusCode).toBe(429);
    expect(s1Dup.json().error.code).toBe("BUILD_SESSION_LIMIT_USER");

    // Second user fills global cap (2/2)
    const s2 = await app.inject({
      method: "POST",
      url: "/api/v1/template-builder/sessions",
      headers: u2,
      payload: { templateId: t2, targetVersion: "1.0.0", baseImageRef: "ubuntu-24.04@1.0.1", ttlMinutes: 10 },
    });
    expect(s2.statusCode).toBe(201);

    // Third user hits global cap (429)
    const s3 = await app.inject({
      method: "POST",
      url: "/api/v1/template-builder/sessions",
      headers: u3,
      payload: { templateId: t3, targetVersion: "1.0.0", baseImageRef: "ubuntu-24.04@1.0.1" },
    });
    expect(s3.statusCode).toBe(429);
    expect(s3.json().error.code).toBe("BUILD_SESSION_LIMIT_GLOBAL");

    // Advance past TTL and run cleanup -> purges ephemeral sandboxes
    nowMs += 11 * 60_000;
    const cleaned = await cleanupExpiredBuildSessions(h.prisma, h.strata, new Date(nowMs));
    expect(cleaned).toBe(2);
    expect(h.strata.stopSandbox).toHaveBeenCalledTimes(2);
    expect(h.strata.deleteSandbox).toHaveBeenCalledTimes(2);
    expect([...h.buildSessions.values()].every((s) => s.status === "EXPIRED")).toBe(true);

    await app.close();
  });

  it("rejects missing CSRF, slug/version/scrubPath traversal, and unsafe sandbox image refs", async () => {
    const h = makeHarness({ accessMode: "owner_only" });
    const app = await buildTemplateBuilderApp({ config: h.config, prisma: h.prisma, strata: h.strata });

    // Missing CSRF on cookie mutation -> 403
    const noCsrf = await app.inject({
      method: "POST",
      url: "/api/v1/template-builder/templates",
      headers: h.authHeaders("owner1", false),
      payload: { slug: "good-slug", name: "Good" },
    });
    expect(noCsrf.statusCode).toBe(403);
    expect(noCsrf.json().error.code).toBe("CSRF_INVALID");

    const owner = h.authHeaders("owner1");

    // Slug injection / traversal -> 400
    const badSlug = await app.inject({
      method: "POST",
      url: "/api/v1/template-builder/templates",
      headers: owner,
      payload: { slug: "../etc/passwd", name: "Evil" },
    });
    expect(badSlug.statusCode).toBe(400);
    expect(badSlug.json().error.code).toBe("VALIDATION_ERROR");

    // Valid template for session checks
    const tplId = (
      await app.inject({
        method: "POST",
        url: "/api/v1/template-builder/templates",
        headers: owner,
        payload: { slug: "safe-tpl", name: "Safe" },
      })
    ).json().id;

    // Bad version / baseImageRef -> 400
    const badVer = await app.inject({
      method: "POST",
      url: "/api/v1/template-builder/sessions",
      headers: owner,
      payload: { templateId: tplId, targetVersion: "1.0..0", baseImageRef: "ubuntu-24.04@1.0.1" },
    });
    expect(badVer.statusCode).toBe(400);

    const badRef = await app.inject({
      method: "POST",
      url: "/api/v1/template-builder/sessions",
      headers: owner,
      payload: { templateId: tplId, targetVersion: "1.0.0", baseImageRef: "ubuntu;rm -rf /" },
    });
    expect(badRef.statusCode).toBe(400);

    // Start valid session then test bad scrubPaths -> 400
    const sessId = (
      await app.inject({
        method: "POST",
        url: "/api/v1/template-builder/sessions",
        headers: owner,
        payload: { templateId: tplId, targetVersion: "1.0.0", baseImageRef: "ubuntu-24.04@1.0.1" },
      })
    ).json().session.id;

    const badScrub = await app.inject({
      method: "POST",
      url: `/api/v1/template-builder/sessions/${sessId}/seal`,
      headers: owner,
      payload: { scrubPaths: ["../../etc/shadow"] },
    });
    expect(badScrub.statusCode).toBe(400);

    // CreateSandboxSchema rejects traversal/shell metacharacters in image
    expect(CreateSandboxSchema.safeParse({ name: "ok-box", image: "ubuntu-24.04@1.0.1" }).success).toBe(true);
    expect(CreateSandboxSchema.safeParse({ name: "ok-box", image: "custom-dev:1.0.0" }).success).toBe(true);
    expect(CreateSandboxSchema.safeParse({ name: "ok-box", image: "../evil:1" }).success).toBe(false);
    expect(CreateSandboxSchema.safeParse({ name: "ok-box", image: "ubuntu;id" }).success).toBe(false);

    await app.close();
  });

  it("redacts inline bearer tokens and session cookies from seal error messages and audit logs", async () => {
    const h = makeHarness({
      accessMode: "owner_only",
      commitError: new Error("upstream failed with Bearer synthetic-marker-12345 and webide_session=sess_marker_99"),
    });
    const app = await buildTemplateBuilderApp({ config: h.config, prisma: h.prisma, strata: h.strata });
    const owner = h.authHeaders("owner1");

    const tplId = (
      await app.inject({
        method: "POST",
        url: "/api/v1/template-builder/templates",
        headers: owner,
        payload: { slug: "redact-tpl", name: "Redact" },
      })
    ).json().id;
    const sessId = (
      await app.inject({
        method: "POST",
        url: "/api/v1/template-builder/sessions",
        headers: owner,
        payload: { templateId: tplId, targetVersion: "1.0.0", baseImageRef: "ubuntu-24.04@1.0.1" },
      })
    ).json().session.id;

    const sealFail = await app.inject({
      method: "POST",
      url: `/api/v1/template-builder/sessions/${sessId}/seal`,
      headers: owner,
      payload: {},
    });
    expect(sealFail.statusCode).toBe(502);
    expect(sealFail.body).not.toContain("synthetic-marker-12345");
    expect(sealFail.body).not.toContain("sess_marker_99");
    expect(sealFail.body).toContain("Bearer [REDACTED]");
    expect(sealFail.body).toContain("webide_session=[REDACTED]");

    const failAudit = h.audits.find((a) => a.action === "template.version.seal" && a.outcome === "failure");
    expect(JSON.stringify(failAudit)).not.toContain("synthetic-marker-12345");
    expect(JSON.stringify(failAudit)).not.toContain("sess_marker_99");

    await app.close();
  });
});
