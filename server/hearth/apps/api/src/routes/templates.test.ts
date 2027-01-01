import Fastify from "fastify";
import { describe, expect, it, vi } from "vitest";
import { PLAN_BY_SLUG } from "@ide/contracts";
import type { PrismaClient, SandboxRecord, User } from "@prisma/client";
import { loadEnv } from "../config/env.js";
import { AppError } from "../lib/errors.js";
import type { HearthStrataClient } from "../services/strata-client.js";
import { sandboxRoutes } from "./sandboxes.js";
import { templateRoutes } from "./templates.js";

function makeUser(id: string): User {
  const now = new Date();
  return {
    id,
    email: `${id}@example.test`,
    emailNorm: `${id}@example.test`,
    passwordHash: "!locked",
    displayName: id,
    status: "ACTIVE",
    role: "USER",
    createdAt: now,
    updatedAt: now,
  };
}

function makeApp(currentUser: User) {
  const now = new Date();
  const templates = [
    {
      id: "tpl_global",
      slug: "ubuntu-24-04",
      name: "Ubuntu 24.04",
      description: "Base OS",
      baseOs: "ubuntu-24.04",
      ownerId: "owner1",
      visibility: "GLOBAL",
      status: "PUBLISHED",
      createdAt: now,
      updatedAt: now,
      versions: [
        {
          id: "ver_global_pub",
          templateId: "tpl_global",
          version: "1.0.1",
          strataImageId: "img_u24",
          strataImageRef: "ubuntu-24.04@1.0.1",
          digestSha256: "sha256:aaa",
          sizeBytes: 1000n,
          changelog: null,
          status: "PUBLISHED",
          createdAt: now,
        },
        {
          id: "ver_global_building",
          templateId: "tpl_global",
          version: "1.0.2",
          strataImageId: "img_u24_b",
          strataImageRef: "ubuntu-24.04@1.0.2",
          digestSha256: "sha256:bbb",
          sizeBytes: 1000n,
          changelog: null,
          status: "BUILDING",
          createdAt: now,
        },
      ],
    },
    {
      id: "tpl_u1_priv",
      slug: "u1-custom",
      name: "User 1 Private",
      description: null,
      baseOs: "ubuntu-24.04",
      ownerId: "u1",
      visibility: "PRIVATE",
      status: "PUBLISHED",
      createdAt: now,
      updatedAt: now,
      versions: [
        {
          id: "ver_u1_priv",
          templateId: "tpl_u1_priv",
          version: "1.0.0",
          strataImageId: "img_u1",
          strataImageRef: "u1-custom:1.0.0",
          digestSha256: "sha256:ccc",
          sizeBytes: 2048n,
          changelog: "Private stack",
          status: "PUBLISHED",
          createdAt: now,
        },
      ],
    },
    {
      id: "tpl_u2_priv",
      slug: "u2-secret",
      name: "User 2 Private",
      description: null,
      baseOs: "ubuntu-24.04",
      ownerId: "u2",
      visibility: "PRIVATE",
      status: "PUBLISHED",
      createdAt: now,
      updatedAt: now,
      versions: [
        {
          id: "ver_u2_priv",
          templateId: "tpl_u2_priv",
          version: "1.0.0",
          strataImageId: "img_u2",
          strataImageRef: "u2-secret:1.0.0",
          digestSha256: "sha256:ddd",
          sizeBytes: 4096n,
          changelog: null,
          status: "PUBLISHED",
          createdAt: now,
        },
      ],
    },
  ];

  const allVersions = templates.flatMap((t) =>
    t.versions.map((v) => ({
      ...v,
      template: {
        id: t.id,
        slug: t.slug,
        visibility: t.visibility,
        status: t.status,
        ownerId: t.ownerId,
      },
    })),
  );

  const createdRecords: SandboxRecord[] = [];
  const createSandbox = vi.fn(async (req: { image: string; name: string }) => ({
    id: `sbx_${req.name}`,
    image: req.image,
    state: "running",
  }));

  const prisma = {
    template: {
      findMany: vi.fn(async ({ where }: { where: { OR: Array<{ visibility?: string; ownerId?: string }> } }) =>
        templates
          .filter(
            (t) =>
              t.status === "PUBLISHED" &&
              where.OR.some(
                (cond) =>
                  (cond.visibility && t.visibility === cond.visibility) ||
                  (cond.ownerId && t.ownerId === cond.ownerId),
              ) &&
              t.versions.some((v) => v.status === "PUBLISHED"),
          )
          .map((t) => ({
            ...t,
            versions: t.versions.filter((v) => v.status === "PUBLISHED"),
          })),
      ),
    },
    templateVersion: {
      findUnique: vi.fn(async ({ where }: { where: { id: string } }) =>
        allVersions.find((v) => v.id === where.id) ?? null,
      ),
    },
    userEntitlement: {
      findUnique: vi.fn(async () => ({
        plan: PLAN_BY_SLUG.start,
        overrideJson: null,
        quotaState: "ok",
      })),
    },
    sandboxRecord: {
      count: vi.fn(async () => 0),
      findFirst: vi.fn(async () => null),
      create: vi.fn(async ({ data }: { data: Record<string, unknown> }) => {
        const now2 = new Date();
        const rec: SandboxRecord = {
          id: `rec_${createdRecords.length + 1}`,
          ownerId: String(data.ownerId),
          strataSandboxId: String(data.strataSandboxId),
          name: String(data.name),
          username: String(data.username),
          image: String(data.image),
          toolchainsJson: [],
          state: String(data.state),
          lastActivityAt: now2,
          driveFolderId: null,
          keepAlive: false,
          deletedAt: null,
          createdAt: now2,
          updatedAt: now2,
        };
        createdRecords.push(rec);
        return rec;
      }),
    },
    auditEvent: {
      create: vi.fn(async () => ({})),
    },
  } as unknown as PrismaClient;

  const app = Fastify({ logger: false });
  app.decorate(
    "env",
    loadEnv({
      NODE_ENV: "test",
      DATABASE_URL: "postgresql://test:test@127.0.0.1:5432/test",
      REDIS_URL: "redis://127.0.0.1:6379",
      SESSION_SECRET: "test-session-secret-0123456789abcdef-long",
      RUNNER_SHARED_SECRET: "test-runner-secret-0123456789abcdef-long",
    }),
  );
  app.decorate("prisma", prisma);
  app.decorate("strata", { createSandbox } as unknown as HearthStrataClient);
  app.decorate("requireAuth", async (req: { user?: User }) => {
    req.user = currentUser;
  });
  app.setErrorHandler((err, _req, reply) => {
    if (err instanceof AppError) {
      return reply.status(err.statusCode).send({ error: { code: err.code, message: err.message } });
    }
    return reply
      .status(500)
      .send({ error: { code: "INTERNAL", message: err instanceof Error ? err.message : String(err) } });
  });

  return { app, createSandbox, createdRecords };
}

describe("template catalog & sandbox boot routes (H066)", () => {
  it("lists only GLOBAL published templates plus caller's own PRIVATE published templates", async () => {
    const { app } = makeApp(makeUser("u1"));
    await app.register(templateRoutes);

    const res = await app.inject({ method: "GET", url: "/api/v1/templates" });
    expect(res.statusCode).toBe(200);
    const body = res.json();
    expect(body.templates.map((t: { slug: string }) => t.slug)).toEqual(["ubuntu-24-04", "u1-custom"]);
    expect(body.templates[0].versions.map((v: { version: string }) => v.version)).toEqual(["1.0.1"]);

    await app.close();
  });

  it("boots a sandbox from an accessible published templateVersionId", async () => {
    const { app, createSandbox } = makeApp(makeUser("u1"));
    await app.register(sandboxRoutes);

    const res = await app.inject({
      method: "POST",
      url: "/api/v1/sandboxes",
      payload: {
        name: "from-private",
        templateVersionId: "ver_u1_priv",
      },
    });
    expect(res.statusCode).toBe(201);
    expect(createSandbox).toHaveBeenCalledWith(
      expect.objectContaining({
        image: "u1-custom:1.0.0",
      }),
    );
    expect(res.json().image).toBe("u1-custom:1.0.0");

    await app.close();
  });

  it("denies booting from another user's private template or an unpublished version with 404", async () => {
    const { app, createSandbox } = makeApp(makeUser("u1"));
    await app.register(sandboxRoutes);

    const crossTenant = await app.inject({
      method: "POST",
      url: "/api/v1/sandboxes",
      payload: {
        name: "steal-tpl",
        templateVersionId: "ver_u2_priv",
      },
    });
    expect(crossTenant.statusCode).toBe(404);
    expect(crossTenant.json().error.code).toBe("TEMPLATE_VERSION_NOT_FOUND");

    const building = await app.inject({
      method: "POST",
      url: "/api/v1/sandboxes",
      payload: {
        name: "unpublished-tpl",
        templateVersionId: "ver_global_building",
      },
    });
    expect(building.statusCode).toBe(404);
    expect(createSandbox).not.toHaveBeenCalled();

    await app.close();
  });
});
