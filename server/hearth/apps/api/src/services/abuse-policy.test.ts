import { randomUUID } from "node:crypto";
import type { FastifyInstance } from "fastify";
import { PrismaClient } from "@prisma/client";
import { Redis } from "ioredis";
import { afterAll, beforeAll, describe, expect, it, vi } from "vitest";
import type { StrataEvent } from "@hearth/strata-client";
import { buildApp } from "../app.js";
import { loadEnv } from "../config/env.js";
import { CSRF_HEADER } from "../plugins/csrf.js";
import { createAbusePolicyHandler, isAdminUserId } from "./abuse-policy.js";
import { dispatchStrataEvent, type StrataEventRepository } from "./strata-events.js";

function parseCookies(setCookie: string | string[] | undefined): Record<string, string> {
  const out: Record<string, string> = {};
  const list = Array.isArray(setCookie) ? setCookie : setCookie ? [setCookie] : [];
  for (const line of list) {
    const first = line.split(";")[0] ?? "";
    const eq = first.indexOf("=");
    if (eq > 0) {
      out[first.slice(0, eq).trim()] = first.slice(eq + 1).trim();
    }
  }
  return out;
}

describe("abuse-policy service (H050)", () => {
  it("warns on 1st/2nd strikes, auto-suspends on 3rd strike, and audits every transition", async () => {
    const incidents: Array<{
      id: string;
      userId: string;
      sandboxId: string | null;
      signal: string;
      status: string;
      resolvedAt: Date | null;
      createdAt: Date;
    }> = [];
    const audits: Array<{ action: string; outcome: string; metadataJson?: unknown }> = [];
    const published: Array<{ channel: string; payload: Record<string, unknown> }> = [];
    const stopSandbox = vi.fn(async () => ({}) as never);
    const sandboxUpdate = vi.fn(async () => ({}));

    const now = 1_750_000_000_000;
    const mockPrisma = {
      sandboxRecord: {
        findFirst: vi.fn(async ({ where }: { where: { strataSandboxId: string; ownerId: string } }) =>
          where.strataSandboxId === "st_1" && where.ownerId === "u_alice"
            ? { id: "sbx_row_1", strataSandboxId: "st_1" }
            : null,
        ),
        update: sandboxUpdate,
      },
      abuseIncident: {
        create: vi.fn(async ({ data }: { data: Record<string, unknown> }) => {
          const row = {
            id: `inc_${incidents.length + 1}`,
            userId: String(data.userId),
            sandboxId: (data.sandboxId as string | null) ?? null,
            signal: String(data.signal),
            status: String(data.status),
            resolvedAt: null,
            createdAt: new Date(now),
          };
          incidents.push(row);
          return row;
        }),
        count: vi.fn(async ({ where }: { where: { userId: string; createdAt: { gte: Date } } }) =>
          incidents.filter(
            (i) =>
              i.userId === where.userId &&
              i.resolvedAt === null &&
              ["open", "warned", "suspended"].includes(i.status) &&
              i.createdAt >= where.createdAt.gte,
          ).length,
        ),
        update: vi.fn(async ({ where, data }: { where: { id: string }; data: { status: string } }) => {
          const target = incidents.find((i) => i.id === where.id)!;
          target.status = data.status;
          return target;
        }),
      },
      auditEvent: {
        create: vi.fn(async ({ data }: { data: { action: string; outcome: string; metadataJson?: unknown } }) => {
          audits.push(data);
          return data;
        }),
      },
    } as unknown as PrismaClient;

    const publisher = {
      publish: vi.fn(async (channel: string, message: string) => {
        published.push({ channel, payload: JSON.parse(message) as Record<string, unknown> });
      }),
    };

    const policy = createAbusePolicyHandler({
      prisma: mockPrisma,
      strata: { stopSandbox, pauseSandbox: vi.fn() },
      publisher,
      nowFn: () => now,
    });

    // Strike 1 -> warned
    const d1 = await policy.handleAbuseSuspect({
      ownerId: "u_alice",
      strataSandboxId: "st_1",
      signal: "cpu_sustained_high",
      evidence: { cpuPct: 99 },
      throttled: true,
    });
    expect(d1).toEqual({
      incidentId: "inc_1",
      sandboxId: "sbx_row_1",
      status: "warned",
      suspended: false,
      unresolvedCount24h: 1,
    });
    expect(stopSandbox).not.toHaveBeenCalled();
    expect(published[0]?.channel).toBe("user:u_alice:abuse");
    expect(published[0]?.payload.type).toBe("abuse.warning");

    // Strike 2 -> warned
    const d2 = await policy.handleAbuseSuspect({
      ownerId: "u_alice",
      strataSandboxId: "st_1",
      signal: "net_spike",
      evidence: { mbps: 900 },
      throttled: false,
    });
    expect(d2.status).toBe("warned");
    expect(d2.unresolvedCount24h).toBe(2);
    expect(stopSandbox).not.toHaveBeenCalled();

    // Strike 3 -> suspended + stopSandbox
    const d3 = await policy.handleAbuseSuspect({
      ownerId: "u_alice",
      strataSandboxId: "st_1",
      signal: "net_spike",
      evidence: { mbps: 950 },
      throttled: true,
    });
    expect(d3.status).toBe("suspended");
    expect(d3.suspended).toBe(true);
    expect(d3.unresolvedCount24h).toBe(3);
    expect(stopSandbox).toHaveBeenCalledTimes(1);
    expect(stopSandbox).toHaveBeenCalledWith("st_1");
    expect(sandboxUpdate).toHaveBeenCalledWith({
      where: { id: "sbx_row_1" },
      data: { state: "stopped" },
    });
    expect(audits.map((a) => a.action)).toEqual([
      "abuse.suspect.detected",
      "abuse.suspect.detected",
      "abuse.suspect.detected",
      "abuse.sandbox.suspended",
    ]);
    expect(published.some((p) => p.channel === "sandbox:st_1" && p.payload.type === "abuse.sandbox.suspended")).toBe(true);
  });

  it("suspends immediately on severe signal and survives stopSandbox failure", async () => {
    const audits: Array<{ action: string; outcome: string }> = [];
    const mockPrisma = {
      sandboxRecord: {
        findFirst: vi.fn(async () => ({ id: "sbx_row_9", strataSandboxId: "st_9" })),
        update: vi.fn(async () => ({})),
      },
      abuseIncident: {
        create: vi.fn(async () => ({ id: "inc_sev" })),
        count: vi.fn(async () => 1),
        update: vi.fn(async () => ({ id: "inc_sev", status: "suspended" })),
      },
      auditEvent: {
        create: vi.fn(async ({ data }: { data: { action: string; outcome: string } }) => {
          audits.push({ action: data.action, outcome: data.outcome });
          return data;
        }),
      },
    } as unknown as PrismaClient;

    const stopSandbox = vi.fn(async () => {
      throw new Error("strata unreachable");
    });

    const policy = createAbusePolicyHandler({
      prisma: mockPrisma,
      strata: { stopSandbox, pauseSandbox: vi.fn() },
    });

    const ev: StrataEvent = {
      id: "ev_abuse_1",
      type: "abuse.suspect",
      ts: new Date().toISOString(),
      owner_id: "u_bob",
      sandbox_id: "st_9",
      payload: { signal: "crypto_mining", evidence: { proc: "xmrig" }, throttled: true },
    };

    const repo: StrataEventRepository = {
      updateSandboxState: vi.fn(async () => {}),
      recordOOMEvent: vi.fn(async () => {}),
      recordQuotaThreshold: vi.fn(async () => {}),
      createAbuseIncident: vi.fn(async () => {}),
    };
    const publisher = { publish: vi.fn(async () => {}) };

    await dispatchStrataEvent(ev, repo, publisher, undefined, policy);

    expect(repo.createAbuseIncident).not.toHaveBeenCalled();
    expect(stopSandbox).toHaveBeenCalledWith("st_9");
    expect(audits).toEqual([
      { action: "abuse.suspect.detected", outcome: "success" },
      { action: "abuse.sandbox.suspended", outcome: "failure" },
    ]);
  });

  it("parses ADMIN_USER_IDS accurately", () => {
    expect(isAdminUserId("u_admin", "u_other, u_admin ,u_third")).toBe(true);
    expect(isAdminUserId("u_user", "u_other, u_admin")).toBe(false);
    expect(isAdminUserId("u_admin", "")).toBe(false);
  });
});

describe("abuse routes integration (H050)", () => {
  let prisma: PrismaClient;
  let redis: Redis;
  let app: FastifyInstance;
  let userAId = "";
  let userBId = "";
  let adminId = "";
  let warnedIncidentId = "";
  let suspendedIncidentId = "";

  async function register(prefix: string) {
    const email = `${prefix}-${randomUUID().slice(0, 8)}@hearth.test`;
    const res = await app.inject({
      method: "POST",
      url: "/api/v1/auth/register",
      payload: { email, password: "Str0ng!Password123", displayName: prefix },
    });
    expect(res.statusCode).toBe(201);
    const cookies = parseCookies(res.headers["set-cookie"]);
    const body = res.json() as { user: { id: string } };
    return {
      userId: body.user.id,
      headers: {
        cookie: `webide_session=${cookies.webide_session}; webide_csrf=${cookies.webide_csrf}`,
        [CSRF_HEADER]: cookies.webide_csrf!,
      },
    };
  }

  beforeAll(async () => {
    const env = loadEnv(process.env);
    prisma = new PrismaClient();
    redis = new Redis(env.REDIS_URL);
    app = await buildApp({
      env,
      prisma,
      redis,
      isAbuseAdmin: (uid) => uid === adminId,
    });
  });

  afterAll(async () => {
    const ids = [userAId, userBId, adminId].filter(Boolean);
    if (ids.length > 0) {
      await prisma.auditEvent.deleteMany({ where: { userId: { in: ids } } });
      await prisma.abuseIncident.deleteMany({ where: { userId: { in: ids } } });
      await prisma.user.deleteMany({ where: { id: { in: ids } } });
    }
    await app.close();
    await prisma.$disconnect();
    redis.disconnect();
  });

  it("enforces cross-tenant isolation, owner resolve on warned, 403 on suspended, and admin resolve", async () => {
    const userA = await register("abuse-a");
    const userB = await register("abuse-b");
    const admin = await register("abuse-admin");
    userAId = userA.userId;
    userBId = userB.userId;
    adminId = admin.userId;

    const warned = await prisma.abuseIncident.create({
      data: {
        userId: userAId,
        signal: "cpu_spike",
        evidenceJson: { cpuPct: 98 },
        throttled: false,
        status: "warned",
      },
    });
    const suspended = await prisma.abuseIncident.create({
      data: {
        userId: userAId,
        signal: "crypto_mining",
        evidenceJson: { proc: "miner" },
        throttled: true,
        status: "suspended",
      },
    });
    warnedIncidentId = warned.id;
    suspendedIncidentId = suspended.id;

    // User A sees both of their incidents
    const listA = await app.inject({
      method: "GET",
      url: "/api/v1/abuse/incidents",
      headers: userA.headers,
    });
    expect(listA.statusCode).toBe(200);
    expect(listA.json().incidents.map((i: { id: string }) => i.id).sort()).toEqual(
      [warnedIncidentId, suspendedIncidentId].sort(),
    );

    // User B sees none of User A's incidents and gets 404 resolving them
    const listB = await app.inject({
      method: "GET",
      url: "/api/v1/abuse/incidents",
      headers: userB.headers,
    });
    expect(listB.statusCode).toBe(200);
    expect(listB.json().incidents).toEqual([]);

    const crossResolve = await app.inject({
      method: "POST",
      url: `/api/v1/abuse/incidents/${warnedIncidentId}/resolve`,
      headers: userB.headers,
    });
    expect(crossResolve.statusCode).toBe(404);

    // User A resolves warned incident -> 200
    const resolveWarned = await app.inject({
      method: "POST",
      url: `/api/v1/abuse/incidents/${warnedIncidentId}/resolve`,
      headers: userA.headers,
    });
    expect(resolveWarned.statusCode).toBe(200);
    expect(resolveWarned.json().status).toBe("resolved");
    expect(resolveWarned.json().resolvedAt).toBeTruthy();

    // User A tries to self-resolve suspended incident -> 403 ADMIN_REVIEW_REQUIRED
    const selfResolveSusp = await app.inject({
      method: "POST",
      url: `/api/v1/abuse/incidents/${suspendedIncidentId}/resolve`,
      headers: userA.headers,
    });
    expect(selfResolveSusp.statusCode).toBe(403);
    expect(selfResolveSusp.json().error.code).toBe("ADMIN_REVIEW_REQUIRED");

    // Admin resolves suspended incident -> 200
    const adminResolve = await app.inject({
      method: "POST",
      url: `/api/v1/abuse/incidents/${suspendedIncidentId}/resolve`,
      headers: admin.headers,
    });
    expect(adminResolve.statusCode).toBe(200);
    expect(adminResolve.json().status).toBe("resolved");

    // Audit records exist for denied + succeeded resolutions
    const auditRows = await prisma.auditEvent.findMany({
      where: { action: "abuse.incident.resolved", userId: { in: [userAId, adminId] } },
    });
    expect(auditRows.some((r) => r.userId === userAId && r.outcome === "denied")).toBe(true);
    expect(auditRows.some((r) => r.userId === userAId && r.outcome === "success")).toBe(true);
    expect(auditRows.some((r) => r.userId === adminId && r.outcome === "success")).toBe(true);
  });
});
