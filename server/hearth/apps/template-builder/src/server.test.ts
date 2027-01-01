import { createHash, createHmac } from "node:crypto";
import { describe, expect, it, vi } from "vitest";
import type { PrismaClient, User } from "@prisma/client";
import { loadTemplateBuilderConfig } from "./config.js";
import {
  CSRF_COOKIE,
  CSRF_HEADER,
  SESSION_COOKIE,
  buildTemplateBuilderApp,
  type StrataTemplateClient,
} from "./server.js";

const TEST_SECRET = "test-session-secret-0123456789abcdef-long";

function hashToken(tok: string): string {
  return createHash("sha256").update(tok).digest("hex");
}

function makeCsrf(secret = TEST_SECRET): string {
  const nonce = "nonce-h066-test";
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

function createInMemoryHarness(opts?: {
  accessMode?: "owner_only" | "admin_only" | "users_private";
  enabled?: boolean;
  users?: User[];
}) {
  const users = new Map<string, User>((opts?.users ?? [makeUser("owner1", "OWNER")]).map((u) => [u.id, u]));
  const sessionsByHash = new Map<string, { user: User; expiresAt: Date; revokedAt: Date | null }>();
  const templates = new Map<string, StoredTemplate>();
  const versions = new Map<string, StoredVersion>();
  const buildSessions = new Map<string, StoredSession>();
  const audits: Array<Record<string, unknown>> = [];

  let tSeq = 0;
  let vSeq = 0;
  let sSeq = 0;

  function issueAuthHeaders(userId: string) {
    const user = users.get(userId)!;
    const raw = `sess_${userId}_${Math.random().toString(36).slice(2)}`;
    sessionsByHash.set(hashToken(raw), {
      user,
      expiresAt: new Date(Date.now() + 3_600_000),
      revokedAt: null,
    });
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
      findMany: vi.fn(async ({ where }: { where?: { status?: string; OR?: Array<{ visibility?: string; ownerId?: string }> } }) => {
        return [...templates.values()]
          .filter((t) => {
            if (where?.status && t.status !== where.status) return false;
            if (where?.OR) {
              return where.OR.some(
                (cond) =>
                  (cond.visibility && t.visibility === cond.visibility) ||
                  (cond.ownerId && t.ownerId === cond.ownerId),
              );
            }
            return true;
          })
          .map((t) => ({
            ...t,
            versions: [...versions.values()].filter((v) => v.templateId === t.id),
          }));
      }),
      findUnique: vi.fn(async ({ where }: { where: { id?: string; slug?: string } }) => {
        if (where.id) return templates.get(where.id) ?? null;
        if (where.slug) return [...templates.values()].find((t) => t.slug === where.slug) ?? null;
        return null;
      }),
      create: vi.fn(async ({ data }: { data: Omit<StoredTemplate, "id" | "createdAt" | "updatedAt"> }) => {
        tSeq += 1;
        const now = new Date();
        const row: StoredTemplate = {
          id: `tpl_${tSeq}`,
          ...data,
          createdAt: now,
          updatedAt: now,
        };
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
      findUnique: vi.fn(
        async ({ where }: { where: { templateId_version?: { templateId: string; version: string } } }) => {
          if (where.templateId_version) {
            return (
              [...versions.values()].find(
                (v) =>
                  v.templateId === where.templateId_version!.templateId &&
                  v.version === where.templateId_version!.version,
              ) ?? null
            );
          }
          return null;
        },
      ),
      findFirst: vi.fn(async ({ where }: { where: { id: string; templateId: string } }) => {
        const v = versions.get(where.id);
        return v && v.templateId === where.templateId ? v : null;
      }),
      create: vi.fn(async ({ data }: { data: Omit<StoredVersion, "id" | "createdAt"> }) => {
        vSeq += 1;
        const row: StoredVersion = {
          id: `ver_${vSeq}`,
          ...data,
          createdAt: new Date(),
        };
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
      findMany: vi.fn(async ({ where }: { where: { status?: { in: string[] }; expiresAt?: { lte: Date } } }) => {
        return [...buildSessions.values()].filter((s) => {
          if (where.status?.in && !where.status.in.includes(s.status)) return false;
          if (where.expiresAt?.lte && s.expiresAt.getTime() > where.expiresAt.lte.getTime()) return false;
          return true;
        });
      }),
      findUnique: vi.fn(async ({ where }: { where: { id: string } }) => {
        const s = buildSessions.get(where.id);
        if (!s) return null;
        return { ...s, template: templates.get(s.templateId)! };
      }),
      count: vi.fn(async ({ where }: { where: { actorId?: string; status?: { in: string[] } } }) => {
        return [...buildSessions.values()].filter((s) => {
          if (where.actorId && s.actorId !== where.actorId) return false;
          if (where.status?.in && !where.status.in.includes(s.status)) return false;
          return true;
        }).length;
      }),
      create: vi.fn(async ({ data }: { data: Omit<StoredSession, "id" | "createdAt" | "updatedAt" | "errorMessage"> }) => {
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
      }),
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
    listImages: vi.fn(async () => [
      {
        id: "img_ubuntu24",
        name: "ubuntu-24.04",
        tag: "1.0.1",
        version: "1.0.1",
        digest: "sha256:0000111122223333",
        sizeBytes: 250_000_000,
        baseOs: "ubuntu-24.04",
        createdAt: new Date().toISOString(),
        immutable: true,
        isBuiltin: true,
      },
    ]),
    createSandbox: vi.fn(async (req) => ({
      id: `sbx_${req.name}`,
      owner_id: req.owner_id,
      name: req.name,
      state: "running",
      image: req.image,
    })) as unknown as StrataTemplateClient["createSandbox"],
    stopSandbox: vi.fn(async (id) => ({ id, state: "stopped" })) as unknown as StrataTemplateClient["stopSandbox"],
    deleteSandbox: vi.fn(async () => undefined),
    commitTemplate: vi.fn(async (sandboxId, req) => ({
      id: `img_${req.templateSlug}_${req.versionTag}`,
      name: req.templateSlug,
      tag: req.versionTag,
      imageRef: `${req.templateSlug}:${req.versionTag}`,
      canonicalRef: `${req.templateSlug}@${req.versionTag}`,
      digest: "sha256:abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789",
      sizeBytes: 123_456_789,
      baseOs: "ubuntu-24.04",
      immutable: true,
      sourceSandbox: sandboxId,
      scrub: { removed_entries: 12, paths: ["/tmp", "/root/.bash_history"] },
    })),
    deleteImage: vi.fn(async () => ({ deleted: true })),
    terminalURL: vi.fn((id) => `ws://127.0.0.1:4100/v1/sandboxes/${id}/pty`),
  };

  const config = loadTemplateBuilderConfig({
    DATABASE_URL: "postgresql://test:test@127.0.0.1:5432/test",
    SESSION_SECRET: TEST_SECRET,
    TEMPLATE_BUILDER_ENABLED: opts?.enabled === false ? "false" : "true",
    TEMPLATE_BUILDER_ACCESS: opts?.accessMode ?? "owner_only",
    METRICS_TOKEN: "metrics-secret-token",
  });

  return { config, prisma, strata, audits, buildSessions, issueAuthHeaders };
}

describe("template-builder service workflow (H066)", () => {
  it("exposes /healthz, /readyz, and token-protected /metrics", async () => {
    const h = createInMemoryHarness();
    const app = await buildTemplateBuilderApp({
      config: h.config,
      prisma: h.prisma,
      strata: h.strata,
    });

    const health = await app.inject({ method: "GET", url: "/healthz" });
    expect(health.statusCode).toBe(200);
    expect(health.json()).toEqual({ status: "ok", service: "template-builder" });

    const ready = await app.inject({ method: "GET", url: "/readyz" });
    expect(ready.statusCode).toBe(200);
    expect(ready.json()).toMatchObject({ status: "ready", enabled: true, accessMode: "owner_only" });

    const noToken = await app.inject({ method: "GET", url: "/metrics" });
    expect(noToken.statusCode).toBe(401);

    const metrics = await app.inject({
      method: "GET",
      url: "/metrics",
      headers: { authorization: "Bearer metrics-secret-token" },
    });
    expect(metrics.statusCode).toBe(200);
    expect(metrics.body).toContain("http_requests_total");

    await app.close();
  });

  it("completes full owner_only lifecycle: base-images -> create -> start -> seal -> publish -> archive", async () => {
    const h = createInMemoryHarness();
    const app = await buildTemplateBuilderApp({
      config: h.config,
      prisma: h.prisma,
      strata: h.strata,
    });
    const headers = h.issueAuthHeaders("owner1");

    const baseRes = await app.inject({
      method: "GET",
      url: "/api/v1/template-builder/base-images",
      headers,
    });
    expect(baseRes.statusCode).toBe(200);
    expect(baseRes.json().images).toHaveLength(1);
    expect(baseRes.headers["cache-control"]).toBe("no-store");

    const createRes = await app.inject({
      method: "POST",
      url: "/api/v1/template-builder/templates",
      headers,
      payload: {
        slug: "node-22-dev",
        name: "Node 22 Dev",
        description: "Preinstalled Node 22 toolchain",
        baseOs: "ubuntu-24.04",
        visibility: "GLOBAL",
      },
    });
    expect(createRes.statusCode).toBe(201);
    const tpl = createRes.json();
    expect(tpl.slug).toBe("node-22-dev");
    expect(tpl.visibility).toBe("GLOBAL");

    const startRes = await app.inject({
      method: "POST",
      url: "/api/v1/template-builder/sessions",
      headers,
      payload: {
        templateId: tpl.id,
        targetVersion: "1.0.0",
        baseImageRef: "ubuntu-24.04@1.0.1",
        ttlMinutes: 45,
      },
    });
    expect(startRes.statusCode).toBe(201);
    const started = startRes.json();
    expect(started.session.status).toBe("RUNNING");
    expect(started.sandbox.terminalUrl).toContain("/pty");
    expect(h.strata.createSandbox).toHaveBeenCalledWith(
      expect.objectContaining({
        owner_id: "tplbuilder:owner1",
        image: "ubuntu-24.04@1.0.1",
        keep_alive: false,
      }),
    );

    const sealRes = await app.inject({
      method: "POST",
      url: `/api/v1/template-builder/sessions/${started.session.id}/seal`,
      headers,
      payload: { changelog: "Initial release", scrubPaths: ["var/log/custom.log"] },
    });
    expect(sealRes.statusCode).toBe(201);
    const sealed = sealRes.json();
    expect(sealed.version.strataImageRef).toBe("node-22-dev:1.0.0");
    expect(sealed.version.status).toBe("BUILDING");
    expect(h.strata.stopSandbox).toHaveBeenCalledTimes(1);
    expect(h.strata.commitTemplate).toHaveBeenCalledWith(started.sandbox.id, {
      templateSlug: "node-22-dev",
      versionTag: "1.0.0",
      description: "Preinstalled Node 22 toolchain",
      scrubPaths: ["var/log/custom.log"],
    });
    expect(h.strata.deleteSandbox).toHaveBeenCalledWith(started.sandbox.id, true);

    const pubRes = await app.inject({
      method: "POST",
      url: `/api/v1/template-builder/templates/${tpl.id}/versions/${sealed.version.id}/publish`,
      headers,
      payload: { visibility: "GLOBAL" },
    });
    expect(pubRes.statusCode).toBe(200);
    expect(pubRes.json()).toMatchObject({ status: "PUBLISHED", visibility: "GLOBAL" });

    const archRes = await app.inject({
      method: "POST",
      url: `/api/v1/template-builder/templates/${tpl.id}/versions/${sealed.version.id}/archive`,
      headers,
    });
    expect(archRes.statusCode).toBe(200);
    expect(archRes.json()).toMatchObject({ status: "DEPRECATED" });

    expect(h.audits.map((a) => a.action)).toEqual([
      "template.created",
      "template.build.start",
      "template.version.seal",
      "template.version.publish",
      "template.version.archive",
    ]);

    await app.close();
  });

  it("cancels an active build session and deletes its ephemeral sandbox", async () => {
    const h = createInMemoryHarness();
    const app = await buildTemplateBuilderApp({
      config: h.config,
      prisma: h.prisma,
      strata: h.strata,
    });
    const headers = h.issueAuthHeaders("owner1");

    const tplRes = await app.inject({
      method: "POST",
      url: "/api/v1/template-builder/templates",
      headers,
      payload: { slug: "go-dev", name: "Go Dev", baseOs: "ubuntu-24.04" },
    });
    const startRes = await app.inject({
      method: "POST",
      url: "/api/v1/template-builder/sessions",
      headers,
      payload: {
        templateId: tplRes.json().id,
        targetVersion: "0.1.0",
        baseImageRef: "ubuntu-24.04@1.0.1",
      },
    });
    const sessionId = startRes.json().session.id;
    const sandboxId = startRes.json().sandbox.id;

    const delRes = await app.inject({
      method: "DELETE",
      url: `/api/v1/template-builder/sessions/${sessionId}`,
      headers,
    });
    expect(delRes.statusCode).toBe(204);
    expect(h.strata.stopSandbox).toHaveBeenCalledWith(sandboxId);
    expect(h.strata.deleteSandbox).toHaveBeenCalledWith(sandboxId, true);
    expect(h.buildSessions.get(sessionId)?.status).toBe("EXPIRED");

    await app.close();
  });
});
