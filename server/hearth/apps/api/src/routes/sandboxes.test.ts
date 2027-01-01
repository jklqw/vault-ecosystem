import Fastify from "fastify";
import { describe, expect, it, vi } from "vitest";
import { PLAN_BY_SLUG, deriveSandboxUsername } from "@ide/contracts";
import type { PrismaClient, SandboxRecord, User } from "@prisma/client";
import { loadEnv } from "../config/env.js";
import { AppError } from "../lib/errors.js";
import type { HearthStrataClient } from "../services/strata-client.js";
import { sandboxRoutes } from "./sandboxes.js";

function makeFakeUser(id: string, displayName: string, email: string): User {
  return {
    id,
    email,
    emailNorm: email.toLowerCase(),
    passwordHash: "!locked",
    displayName,
    status: "ACTIVE",
    role: "USER",
    createdAt: new Date(),
    updatedAt: new Date(),
  };
}

function makeSandboxApp(opts: {
  user: User;
  quotaState?: "ok" | "warn_80" | "warn_95" | "blocked_100";
  plan?: typeof PLAN_BY_SLUG.start;
  strataOverrides?: Partial<HearthStrataClient>;
}) {
  const records = new Map<string, SandboxRecord>();
  let seq = 0;

  const plan = opts.plan ?? PLAN_BY_SLUG.start;
  const prisma = {
    userEntitlement: {
      findUnique: vi.fn(async () => ({
        plan,
        overrideJson: null,
        quotaState: opts.quotaState ?? "ok",
      })),
    },
    sandboxRecord: {
      findMany: vi.fn(
        async ({
          where,
        }: {
          where: {
            ownerId: string;
            id?: { not?: string };
            state?: { in?: string[] };
          };
        }) =>
          [...records.values()].filter(
            (r) =>
              r.ownerId === where.ownerId &&
              r.deletedAt === null &&
              (where.id?.not === undefined || r.id !== where.id.not) &&
              (where.state?.in === undefined || where.state.in.includes(r.state)),
          ),
      ),
      findFirst: vi.fn(
        async ({
          where,
        }: {
          where: { id?: string; ownerId: string; name?: string };
        }) =>
          [...records.values()].find(
            (r) =>
              r.ownerId === where.ownerId &&
              r.deletedAt === null &&
              (where.id === undefined || r.id === where.id) &&
              (where.name === undefined || r.name === where.name),
          ) ?? null,
      ),
      count: vi.fn(
        async ({ where }: { where: { ownerId: string } }) =>
          [...records.values()].filter((r) => r.ownerId === where.ownerId && r.deletedAt === null)
            .length,
      ),
      create: vi.fn(async ({ data }: { data: Record<string, unknown> }) => {
        seq += 1;
        const now = new Date();
        const rec: SandboxRecord = {
          id: `rec_${seq}`,
          ownerId: String(data.ownerId),
          strataSandboxId: String(data.strataSandboxId),
          name: String(data.name),
          username: String(data.username),
          image: String(data.image),
          toolchainsJson: (data.toolchainsJson as SandboxRecord["toolchainsJson"]) ?? [],
          state: String(data.state),
          lastActivityAt: now,
          driveFolderId: null,
          keepAlive: Boolean(data.keepAlive),
          deletedAt: null,
          createdAt: now,
          updatedAt: now,
        };
        records.set(rec.id, rec);
        return rec;
      }),
      update: vi.fn(async ({ where, data }: { where: { id: string }; data: Record<string, unknown> }) => {
        const rec = records.get(where.id)!;
        const next: SandboxRecord = {
          ...rec,
          ...(data.name !== undefined ? { name: String(data.name) } : {}),
          ...(data.state !== undefined ? { state: String(data.state) } : {}),
          ...(data.keepAlive !== undefined ? { keepAlive: Boolean(data.keepAlive) } : {}),
          ...(data.toolchainsJson !== undefined
            ? { toolchainsJson: data.toolchainsJson as SandboxRecord["toolchainsJson"] }
            : {}),
          ...(data.deletedAt !== undefined ? { deletedAt: data.deletedAt as Date } : {}),
          updatedAt: new Date(),
        };
        records.set(where.id, next);
        return next;
      }),
    },
    auditEvent: {
      create: vi.fn(async () => ({})),
    },
  } as unknown as PrismaClient;

  const strata = {
    createSandbox: vi.fn(async () => ({ id: `sbx_${seq + 1}`, state: "stopped" })),
    updateSandbox: vi.fn(async () => ({ state: "stopped" })),
    startSandbox: vi.fn(async () => ({ state: "running" })),
    stopSandbox: vi.fn(async () => ({ state: "stopped" })),
    restartSandbox: vi.fn(async () => ({ state: "running" })),
    pauseSandbox: vi.fn(async () => ({ state: "paused" })),
    resumeSandbox: vi.fn(async () => ({ state: "running" })),
    evictSandbox: vi.fn(async () => ({ state: "cold" })),
    hydrateSandbox: vi.fn(async () => ({ state: "stopped" })),
    deleteSandbox: vi.fn(async () => ({ state: "deleted" })),
    ...opts.strataOverrides,
  } as unknown as HearthStrataClient;

  let activeUser = opts.user;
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

  return app.register(sandboxRoutes).then(() => ({
    app,
    prisma,
    strata,
    records,
    switchUser(next: User) {
      activeUser = next;
    },
  }));
}

describe("deriveSandboxUsername", () => {
  it("produces safe Linux usernames and avoids reserved names", () => {
    expect(deriveSandboxUsername("Alice Smith")).toBe("alice-smith");
    expect(deriveSandboxUsername("bob.dev@example.com")).toBe("bob-dev");
    expect(deriveSandboxUsername("root")).toBe("dev");
    expect(deriveSandboxUsername("1234")).toBe("dev");
  });
});

describe("sandboxRoutes CRUD (H019)", () => {
  it("creates, lists, gets, updates, deletes, and isolates across tenants", async () => {
    const alice = makeFakeUser("u_alice", "Alice Dev", "alice@example.com");
    const bob = makeFakeUser("u_bob", "Bob Dev", "bob@example.com");
    const ctx = await makeSandboxApp({ user: alice });

    const c1 = await ctx.app.inject({
      method: "POST",
      url: "/api/v1/sandboxes",
      payload: { name: "api-box", toolchains: ["node-lts", "go"] },
    });
    expect(c1.statusCode).toBe(201);
    const created = c1.json();
    expect(created.username).toBe("alice-dev");
    expect(created.name).toBe("api-box");

    // Cross-tenant GET/PATCH/DELETE return 404.
    ctx.switchUser(bob);
    expect((await ctx.app.inject({ method: "GET", url: `/api/v1/sandboxes/${created.id}` })).statusCode).toBe(404);
    expect(
      (
        await ctx.app.inject({
          method: "PATCH",
          url: `/api/v1/sandboxes/${created.id}`,
          payload: { name: "hijack" },
        })
      ).statusCode,
    ).toBe(404);
    expect(
      (await ctx.app.inject({ method: "DELETE", url: `/api/v1/sandboxes/${created.id}` })).statusCode,
    ).toBe(404);

    // Owner updates and deletes.
    ctx.switchUser(alice);
    const upd = await ctx.app.inject({
      method: "PATCH",
      url: `/api/v1/sandboxes/${created.id}`,
      payload: { name: "api-box-2" },
    });
    expect(upd.statusCode).toBe(200);
    expect(upd.json().name).toBe("api-box-2");

    // Start plan rejects always-on / idleStopSeconds=0.
    const noAlwaysOn = await ctx.app.inject({
      method: "PATCH",
      url: `/api/v1/sandboxes/${created.id}`,
      payload: { keepAlive: true },
    });
    expect(noAlwaysOn.statusCode).toBe(403);
    expect(noAlwaysOn.json().error.code).toBe("plan_limit_exceeded");

    const del = await ctx.app.inject({
      method: "DELETE",
      url: `/api/v1/sandboxes/${created.id}?purge=true`,
    });
    expect(del.statusCode).toBe(204);
    expect(ctx.strata.deleteSandbox).toHaveBeenCalledWith(created.strataSandboxId, true);

    await ctx.app.close();
  });

  it("enforces maxStored plan limit (403) and quota blocked_100 soft-block (507)", async () => {
    const alice = makeFakeUser("u_alice", "Alice", "alice@example.com");
    const ctx = await makeSandboxApp({ user: alice, plan: PLAN_BY_SLUG.start });

    for (const name of ["box-1", "box-2", "box-3"]) {
      const r = await ctx.app.inject({ method: "POST", url: "/api/v1/sandboxes", payload: { name } });
      expect(r.statusCode).toBe(201);
    }

    const over = await ctx.app.inject({
      method: "POST",
      url: "/api/v1/sandboxes",
      payload: { name: "box-4" },
    });
    expect(over.statusCode).toBe(403);
    expect(over.json().error.code).toBe("plan_limit_exceeded");
    await ctx.app.close();

    // blocked_100 soft-blocks creation with 507.
    const ctxBlocked = await makeSandboxApp({ user: alice, quotaState: "blocked_100" });
    const blocked = await ctxBlocked.app.inject({
      method: "POST",
      url: "/api/v1/sandboxes",
      payload: { name: "blocked-box" },
    });
    expect(blocked.statusCode).toBe(507);
    expect(blocked.json().error.code).toBe("quota_exceeded");
    await ctxBlocked.app.close();
  });
});

describe("sandboxRoutes lifecycle actions (H020)", () => {
  it("executes all 7 lifecycle actions and denies cross-tenant callers with 404", async () => {
    const alice = makeFakeUser("u_alice", "Alice", "alice@example.com");
    const bob = makeFakeUser("u_bob", "Bob", "bob@example.com");
    const ctx = await makeSandboxApp({ user: alice, plan: PLAN_BY_SLUG.start });

    const created = (
      await ctx.app.inject({ method: "POST", url: "/api/v1/sandboxes", payload: { name: "life-1" } })
    ).json();

    const expected: Array<[string, string]> = [
      ["start", "running"],
      ["pause", "paused"],
      ["resume", "running"],
      ["restart", "running"],
      ["stop", "stopped"],
      ["evict", "cold"],
      ["hydrate", "stopped"],
    ];

    for (const [action, state] of expected) {
      const res = await ctx.app.inject({
        method: "POST",
        url: `/api/v1/sandboxes/${created.id}/${action}`,
      });
      expect(res.statusCode).toBe(200);
      expect(res.json().state).toBe(state);
    }

    ctx.switchUser(bob);
    expect(
      (await ctx.app.inject({ method: "POST", url: `/api/v1/sandboxes/${created.id}/start` }))
        .statusCode,
    ).toBe(404);

    await ctx.app.close();
  });

  it("enforces maxRunning cap (403) and surfaces running stop candidates", async () => {
    const alice = makeFakeUser("u_alice", "Alice", "alice@example.com");
    const ctx = await makeSandboxApp({ user: alice, plan: PLAN_BY_SLUG.start });

    const b1 = (
      await ctx.app.inject({ method: "POST", url: "/api/v1/sandboxes", payload: { name: "run-1" } })
    ).json();
    const b2 = (
      await ctx.app.inject({ method: "POST", url: "/api/v1/sandboxes", payload: { name: "run-2" } })
    ).json();

    expect(
      (await ctx.app.inject({ method: "POST", url: `/api/v1/sandboxes/${b1.id}/start` })).statusCode,
    ).toBe(200);

    const over = await ctx.app.inject({
      method: "POST",
      url: `/api/v1/sandboxes/${b2.id}/start`,
    });
    expect(over.statusCode).toBe(403);
    expect(over.json().error.code).toBe("plan_limit_exceeded");
    expect(over.json().error.details.runningSandboxes).toHaveLength(1);
    expect(over.json().error.details.runningSandboxes[0].id).toBe(b1.id);

    await ctx.app.close();
  });

  it("passes through Strata 409 capacity_exceeded candidates and 409 hydrate_required", async () => {
    const alice = makeFakeUser("u_alice", "Alice", "alice@example.com");
    const startSandbox = vi
      .fn()
      .mockRejectedValueOnce(
        AppError.conflict("capacity_exceeded", "insufficient memory", {
          candidates: ["sbx_idle_1"],
          retryAfter: 30,
        }),
      )
      .mockRejectedValueOnce(AppError.conflict("hydrate_required", "sandbox is cold"));

    const ctx = await makeSandboxApp({
      user: alice,
      strataOverrides: { startSandbox },
    });

    const b1 = (
      await ctx.app.inject({ method: "POST", url: "/api/v1/sandboxes", payload: { name: "cap-1" } })
    ).json();

    const rCap = await ctx.app.inject({
      method: "POST",
      url: `/api/v1/sandboxes/${b1.id}/start`,
    });
    expect(rCap.statusCode).toBe(409);
    expect(rCap.json().error.code).toBe("capacity_exceeded");
    expect(rCap.json().error.details).toEqual({ candidates: ["sbx_idle_1"], retryAfter: 30 });

    const rHyd = await ctx.app.inject({
      method: "POST",
      url: `/api/v1/sandboxes/${b1.id}/start`,
    });
    expect(rHyd.statusCode).toBe(409);
    expect(rHyd.json().error.code).toBe("hydrate_required");

    await ctx.app.close();
  });
});
