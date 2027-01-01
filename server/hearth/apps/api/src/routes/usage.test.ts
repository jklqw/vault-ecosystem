import Fastify from "fastify";
import { describe, expect, it, vi } from "vitest";
import { PLAN_BY_SLUG } from "@ide/contracts";
import type { PrismaClient, SandboxRecord, User } from "@prisma/client";
import { loadEnv } from "../config/env.js";
import { AppError } from "../lib/errors.js";
import type { HearthStrataClient } from "../services/strata-client.js";
import { usageRoutes } from "./usage.js";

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

function makeApp(opts?: { strata?: Partial<HearthStrataClient>; driveThrows?: boolean }) {
  const now = new Date();
  const sbx: SandboxRecord = {
    id: "rec_1",
    ownerId: "u_alice",
    strataSandboxId: "sbx_1",
    name: "dev-box",
    username: "alice",
    image: "ubuntu:24.04",
    toolchainsJson: [],
    state: "running",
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
        plan: { ...PLAN_BY_SLUG.start, driveQuotaBytes: 1000n },
        overrideJson: null,
        quotaState: "ok",
      })),
    },
    sandboxRecord: {
      findFirst: vi.fn(async ({ where }: { where: { id: string; ownerId: string } }) =>
        where.id === sbx.id && where.ownerId === sbx.ownerId ? sbx : null,
      ),
    },
  } as unknown as PrismaClient;

  const strata = {
    getOwnerUsage: vi.fn(async () => ({
      owner_id: "u_alice",
      home_bytes: 200,
      system_diff_bytes: 300,
      checkpoints_unique_bytes: 100,
      total_bytes: 600,
      sandboxes: [{ shared_base_bytes: 9_000_000_000 }],
    })),
    getSandboxStats: vi.fn(async () => ({ sandbox_id: "sbx_1", latest: { cpu_percent: 12.5 } })),
    getSandboxUsage: vi.fn(async () => ({
      sandbox_id: "sbx_1",
      owner_id: "u_alice",
      home_bytes: 200,
      system_diff_bytes: 300,
      checkpoints_unique_bytes: 100,
      shared_base_bytes: 9_000_000_000,
    })),
    listOOMEvents: vi.fn(async () => ({ sandbox_id: "sbx_1", events: [{ id: 1 }] })),
    ...opts?.strata,
  } as unknown as HearthStrataClient;

  const driveUsageFetcher = {
    fetchBlobUsage: vi.fn(async () => {
      if (opts?.driveThrows) throw new Error("drive down");
      return { bytes: 150, count: 3 };
    }),
  };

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
      return reply.status(err.statusCode).send({ error: { code: err.code, message: err.message } });
    }
    return reply.status(500).send({ error: { code: "INTERNAL", message: String(err) } });
  });

  return app.register(usageRoutes, { driveUsageFetcher }).then(() => ({
    app,
    switchUser(u: User) {
      activeUser = u;
    },
  }));
}

describe("usageRoutes (H023)", () => {
  it("aggregates usage while excluding sharedBaseBytes from billable quota", async () => {
    const ctx = await makeApp();
    const res = await ctx.app.inject({ method: "GET", url: "/api/v1/usage" });
    expect(res.statusCode).toBe(200);
    const body = res.json();
    expect(body.degraded).toBe(false);
    expect(body.storage.sharedBaseBytes).toBe(9_000_000_000);
    expect(body.storage.totalUsedBytes).toBe(750);
    expect(body.storage.driveBlobsBytes).toBe(150);
    expect(body.quota).toEqual({ state: "ok", pct: 75, softBlocked: false });

    const sbxUsage = await ctx.app.inject({ method: "GET", url: "/api/v1/sandboxes/rec_1/usage" });
    expect(sbxUsage.statusCode).toBe(200);
    expect(sbxUsage.json().totalBillableBytes).toBe(600);
    expect(sbxUsage.json().sharedBaseBytes).toBe(9_000_000_000);

    expect(
      (await ctx.app.inject({ method: "GET", url: "/api/v1/sandboxes/rec_1/stats" })).json().latest
        .cpu_percent,
    ).toBe(12.5);
    expect(
      (await ctx.app.inject({ method: "GET", url: "/api/v1/sandboxes/rec_1/oom" })).json().events,
    ).toHaveLength(1);

    // Cross-tenant denial.
    ctx.switchUser(makeUser("u_bob"));
    expect(
      (await ctx.app.inject({ method: "GET", url: "/api/v1/sandboxes/rec_1/stats" })).statusCode,
    ).toBe(404);
    expect(
      (await ctx.app.inject({ method: "GET", url: "/api/v1/sandboxes/rec_1/usage" })).statusCode,
    ).toBe(404);
    expect(
      (await ctx.app.inject({ method: "GET", url: "/api/v1/sandboxes/rec_1/oom" })).statusCode,
    ).toBe(404);

    await ctx.app.close();
  });

  it("degrades gracefully when Strata usage is unreachable", async () => {
    const ctx = await makeApp({
      strata: {
        getOwnerUsage: vi.fn(async () => {
          throw new Error("strata down");
        }),
      },
    });
    const res = await ctx.app.inject({ method: "GET", url: "/api/v1/usage" });
    expect(res.statusCode).toBe(200);
    expect(res.json().degraded).toBe(true);
    expect(res.json().unavailableSources).toEqual(["strata"]);
    await ctx.app.close();
  });
});
