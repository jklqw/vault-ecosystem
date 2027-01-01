import Fastify from "fastify";
import { describe, expect, it, vi } from "vitest";
import type { PrismaClient, QuotaAlert, QuotaState, User } from "@prisma/client";
import { loadEnv } from "../config/env.js";
import { AppError } from "../lib/errors.js";
import { reconcileUserQuota } from "../services/quota-ladder.js";
import { quotaRoutes } from "./quota.js";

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

function makeStore() {
  let quotaState: QuotaState = "ok";
  const alerts: QuotaAlert[] = [];
  let seq = 0;

  const prisma = {
    userEntitlement: {
      findUnique: vi.fn(async () => ({ userId: "u_alice", quotaState })),
      update: vi.fn(async ({ data }: { data: { quotaState: QuotaState } }) => {
        quotaState = data.quotaState;
        return { userId: "u_alice", quotaState };
      }),
    },
    quotaAlert: {
      findFirst: vi.fn(
        async ({
          where,
        }: {
          where: { id?: string; userId: string; thresholdPct?: number; acknowledgedAt?: null };
        }) =>
          alerts.find(
            (a) =>
              a.userId === where.userId &&
              (where.id === undefined || a.id === where.id) &&
              (where.thresholdPct === undefined || a.thresholdPct === where.thresholdPct) &&
              (where.acknowledgedAt === undefined || a.acknowledgedAt === where.acknowledgedAt),
          ) ?? null,
      ),
      findMany: vi.fn(async ({ where }: { where: { userId: string } }) =>
        alerts.filter((a) => a.userId === where.userId),
      ),
      create: vi.fn(async ({ data }: { data: Record<string, unknown> }) => {
        seq += 1;
        const alert: QuotaAlert = {
          id: `qa_${seq}`,
          userId: String(data.userId),
          thresholdPct: Number(data.thresholdPct),
          usedBytes: data.usedBytes as bigint,
          quotaBytes: data.quotaBytes as bigint,
          acknowledgedAt: null,
          createdAt: new Date(),
        };
        alerts.push(alert);
        return alert;
      }),
      update: vi.fn(async ({ where, data }: { where: { id: string }; data: { acknowledgedAt: Date } }) => {
        const idx = alerts.findIndex((a) => a.id === where.id);
        const updated = { ...alerts[idx]!, acknowledgedAt: data.acknowledgedAt };
        alerts[idx] = updated;
        return updated;
      }),
    },
  } as unknown as PrismaClient;

  const publisher = { publish: vi.fn(async () => {}) };

  return { prisma, publisher, alerts, getState: () => quotaState };
}

describe("quota ladder (H024)", () => {
  it("transitions 79% -> 80% -> 95% -> 100% -> 60%, deduplicates alerts, and never deletes data", async () => {
    const store = makeStore();
    const deps = { prisma: store.prisma, publisher: store.publisher };

    const r79 = await reconcileUserQuota(deps, { userId: "u_alice", usedBytes: 790n, quotaBytes: 1000n });
    expect(r79).toMatchObject({ state: "ok", pct: 79, softBlocked: false, alertCreated: null });

    const r80 = await reconcileUserQuota(deps, { userId: "u_alice", usedBytes: 800n, quotaBytes: 1000n });
    expect(r80).toMatchObject({ state: "warn_80", pct: 80, softBlocked: false, stateChanged: true });
    expect(r80.alertCreated?.thresholdPct).toBe(80);

    // Repeated 80% does not spam duplicate unacknowledged alert.
    const r80Dup = await reconcileUserQuota(deps, { userId: "u_alice", usedBytes: 820n, quotaBytes: 1000n });
    expect(r80Dup.alertCreated).toBeNull();

    const r95 = await reconcileUserQuota(deps, { userId: "u_alice", usedBytes: 950n, quotaBytes: 1000n });
    expect(r95).toMatchObject({ state: "warn_95", pct: 95, softBlocked: false, stateChanged: true });
    expect(r95.alertCreated?.thresholdPct).toBe(95);

    const r100 = await reconcileUserQuota(deps, { userId: "u_alice", usedBytes: 1000n, quotaBytes: 1000n });
    expect(r100).toMatchObject({ state: "blocked_100", pct: 100, softBlocked: true, stateChanged: true });
    expect(r100.alertCreated?.thresholdPct).toBe(100);

    // Dropping usage to 60% clears soft-block state while keeping historical alerts intact.
    const r60 = await reconcileUserQuota(deps, { userId: "u_alice", usedBytes: 600n, quotaBytes: 1000n });
    expect(r60).toMatchObject({ state: "ok", pct: 60, softBlocked: false, stateChanged: true });
    expect(store.getState()).toBe("ok");
    expect(store.alerts).toHaveLength(3);
    expect(store.publisher.publish).toHaveBeenCalledWith(
      "user:u_alice:quota",
      expect.stringContaining("blocked_100"),
    );
  });

  it("lists and acknowledges alerts with strict ownership check", async () => {
    const store = makeStore();
    const res = await reconcileUserQuota(
      { prisma: store.prisma, publisher: store.publisher },
      { userId: "u_alice", usedBytes: 950n, quotaBytes: 1000n },
    );
    const alertId = res.alertCreated!.id;

    let activeUser = makeUser("u_alice");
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
    app.decorate("prisma", store.prisma);
    app.decorate("requireAuth", async (req) => {
      req.user = activeUser;
    });
    app.setErrorHandler((err, _req, reply) => {
      if (err instanceof AppError) {
        return reply.status(err.statusCode).send({ error: { code: err.code, message: err.message } });
      }
      return reply.status(500).send({ error: { code: "INTERNAL", message: String(err) } });
    });
    await app.register(quotaRoutes);

    const list = await app.inject({ method: "GET", url: "/api/v1/quota/alerts" });
    expect(list.statusCode).toBe(200);
    expect(list.json().alerts).toHaveLength(1);

    // Cross-tenant ack returns 404.
    activeUser = makeUser("u_bob");
    expect(
      (await app.inject({ method: "POST", url: `/api/v1/quota/alerts/${alertId}/ack` })).statusCode,
    ).toBe(404);

    // Owner ack succeeds.
    activeUser = makeUser("u_alice");
    const ack = await app.inject({ method: "POST", url: `/api/v1/quota/alerts/${alertId}/ack` });
    expect(ack.statusCode).toBe(200);
    expect(ack.json().acknowledgedAt).not.toBeNull();

    await app.close();
  });
});
