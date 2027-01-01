import Fastify from "fastify";
import { describe, expect, it, vi } from "vitest";
import { PLAN_BY_SLUG } from "@ide/contracts";
import type { PrismaClient, SandboxRecord, User } from "@prisma/client";
import { loadEnv } from "../config/env.js";
import { AppError } from "../lib/errors.js";
import type { HearthStrataClient } from "../services/strata-client.js";
import { checkpointRoutes } from "./checkpoints.js";

function makeUser(id: string): User {
  return {
    id,
    email: `${id}@example.com`,
    emailNorm: `${id}@example.com`,
    passwordHash: "!locked",
    displayName: id,
    status: "ACTIVE",
    role: "USER",
    createdAt: new Date(),
    updatedAt: new Date(),
  };
}

function makeApp(opts?: {
  quotaState?: "ok" | "blocked_100";
  storedCount?: number;
}) {
  const now = new Date();
  const sbx: SandboxRecord = {
    id: "rec_1",
    ownerId: "u_alice",
    strataSandboxId: "sbx_1",
    name: "dev-box",
    username: "alice",
    image: "ubuntu:24.04",
    toolchainsJson: ["node-lts"],
    state: "stopped",
    lastActivityAt: now,
    driveFolderId: null,
    keepAlive: false,
    deletedAt: null,
    createdAt: now,
    updatedAt: now,
  };

  let activeUser = makeUser("u_alice");
  const prisma = {
    userEntitlement: {
      findUnique: vi.fn(async () => ({
        plan: PLAN_BY_SLUG.start,
        overrideJson: null,
        quotaState: opts?.quotaState ?? "ok",
      })),
    },
    sandboxRecord: {
      findFirst: vi.fn(async ({ where }: { where: { id: string; ownerId: string } }) =>
        where.id === sbx.id && where.ownerId === sbx.ownerId ? sbx : null,
      ),
      count: vi.fn(async () => opts?.storedCount ?? 1),
      create: vi.fn(async ({ data }: { data: Record<string, unknown> }) => ({
        ...sbx,
        id: "rec_clone",
        strataSandboxId: String(data.strataSandboxId),
        name: String(data.name),
        state: String(data.state),
      })),
    },
    auditEvent: { create: vi.fn(async () => ({})) },
  } as unknown as PrismaClient;

  const strata = {
    createCheckpoint: vi.fn(async () => ({ job_id: "job_cp_1" })),
    listCheckpoints: vi.fn(async () => [{ id: "cp_1", seq: 1 }]),
    restoreCheckpoint: vi.fn(async () => ({ job_id: "job_res_1" })),
    deleteCheckpoint: vi.fn(async () => undefined),
    cloneSandbox: vi.fn(async () => ({ id: "sbx_clone", state: "stopped" })),
    diffSandbox: vi.fn(async () => ({ added: ["a.txt"], modified: [], deleted: [] })),
  } as unknown as HearthStrataClient;

  const app = Fastify();
  app.decorate(
    "env",
    loadEnv({
      DATABASE_URL: "postgresql://x",
      REDIS_URL: "redis://x",
      SESSION_SECRET: "a".repeat(32),
      RUNNER_SHARED_SECRET: "b".repeat(32),
    }),
  );
  app.decorate("prisma", prisma);
  app.decorate("strata", strata);
  app.decorate("requireAuth", async (req) => {
    req.user = activeUser;
  });
  app.setErrorHandler((err, _req, reply) => {
    if (err instanceof AppError) {
      return reply
        .status(err.statusCode)
        .send({ error: { code: err.code, message: err.message, details: err.details } });
    }
    return reply.status(500).send({ error: { code: "INTERNAL", message: String(err) } });
  });

  return app.register(checkpointRoutes).then(() => ({
    app,
    strata,
    switchUser(u: User) {
      activeUser = u;
    },
  }));
}

describe("checkpointRoutes (H022)", () => {
  it("handles create, list, restore, clone, diff, delete, and cross-tenant 404", async () => {
    const ctx = await makeApp();

    const cp = await ctx.app.inject({
      method: "POST",
      url: "/api/v1/sandboxes/rec_1/checkpoints",
      payload: { scope: "both", label: "before-upgrade" },
    });
    expect(cp.statusCode).toBe(202);
    expect(cp.json()).toEqual({ jobId: "job_cp_1" });

    const list = await ctx.app.inject({
      method: "GET",
      url: "/api/v1/sandboxes/rec_1/checkpoints",
    });
    expect(list.statusCode).toBe(200);
    expect(list.json().checkpoints).toHaveLength(1);

    const restore = await ctx.app.inject({
      method: "POST",
      url: "/api/v1/sandboxes/rec_1/checkpoints/cp_1/restore",
    });
    expect(restore.statusCode).toBe(202);

    const diff = await ctx.app.inject({
      method: "GET",
      url: "/api/v1/sandboxes/rec_1/diff?against=cp_1",
    });
    expect(diff.statusCode).toBe(200);
    expect(diff.json().added).toEqual(["a.txt"]);

    const clone = await ctx.app.inject({
      method: "POST",
      url: "/api/v1/sandboxes/rec_1/clone",
      payload: { name: "dev-clone", checkpointId: "cp_1" },
    });
    expect(clone.statusCode).toBe(201);
    expect(clone.json().name).toBe("dev-clone");

    const del = await ctx.app.inject({
      method: "DELETE",
      url: "/api/v1/sandboxes/rec_1/checkpoints/cp_1",
    });
    expect(del.statusCode).toBe(204);

    // Cross-tenant denial.
    ctx.switchUser(makeUser("u_bob"));
    expect(
      (await ctx.app.inject({ method: "GET", url: "/api/v1/sandboxes/rec_1/checkpoints" }))
        .statusCode,
    ).toBe(404);
    expect(
      (await ctx.app.inject({ method: "POST", url: "/api/v1/sandboxes/rec_1/clone", payload: { name: "x" } }))
        .statusCode,
    ).toBe(404);

    await ctx.app.close();
  });

  it("soft-blocks checkpoint create and clone at blocked_100 (507) and clone at maxStored (403)", async () => {
    const blocked = await makeApp({ quotaState: "blocked_100" });
    expect(
      (
        await blocked.app.inject({
          method: "POST",
          url: "/api/v1/sandboxes/rec_1/checkpoints",
          payload: {},
        })
      ).statusCode,
    ).toBe(507);
    expect(
      (
        await blocked.app.inject({
          method: "POST",
          url: "/api/v1/sandboxes/rec_1/clone",
          payload: { name: "c1" },
        })
      ).statusCode,
    ).toBe(507);
    await blocked.app.close();

    const full = await makeApp({ storedCount: 3 });
    const cloneRes = await full.app.inject({
      method: "POST",
      url: "/api/v1/sandboxes/rec_1/clone",
      payload: { name: "c4" },
    });
    expect(cloneRes.statusCode).toBe(403);
    expect(cloneRes.json().error.code).toBe("plan_limit_exceeded");
    await full.app.close();
  });
});
