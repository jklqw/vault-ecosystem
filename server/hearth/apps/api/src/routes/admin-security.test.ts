import { randomUUID } from "node:crypto";
import { afterAll, beforeAll, describe, expect, it, vi } from "vitest";
import { createPrismaClient, type PrismaClient } from "@ide/database";
import { Redis } from "ioredis";
import { buildApp } from "../app.js";
import { loadEnv } from "../config/env.js";
import { isIpAllowedByCidrs } from "../plugins/admin-auth.js";
import { CSRF_COOKIE, issueCsrfToken } from "../plugins/csrf.js";
import { createSession, SESSION_COOKIE } from "../services/sessions.js";
import type { HearthStrataClient } from "../services/strata-client.js";

const env = loadEnv();
const prisma: PrismaClient = createPrismaClient();
const redis = new Redis(env.REDIS_URL, { maxRetriesPerRequest: 2 });

describe("admin security hardening (H061)", () => {
  const createdUserIds: string[] = [];
  const createdSandboxIds: string[] = [];
  let userToken = "";
  let adminToken = "";
  let adminUserId = "";
  let sbxId = "";
  let app: Awaited<ReturnType<typeof buildApp>>;
  let ipApp: Awaited<ReturnType<typeof buildApp>>;
  let trustProxyApp: Awaited<ReturnType<typeof buildApp>>;
  let rateApp: Awaited<ReturnType<typeof buildApp>>;

  beforeAll(async () => {
    const suffix = randomUUID().slice(0, 8);
    const regularUser = await prisma.user.create({
      data: {
        email: `sec-user-${suffix}@example.com`,
        emailNorm: `sec-user-${suffix}@example.com`,
        passwordHash: "!test",
        displayName: "Regular User",
        role: "USER",
      },
    });
    const adminUser = await prisma.user.create({
      data: {
        email: `sec-admin-${suffix}@example.com`,
        emailNorm: `sec-admin-${suffix}@example.com`,
        passwordHash: "!test",
        displayName: "Admin User",
        role: "ADMIN",
      },
    });
    adminUserId = adminUser.id;
    createdUserIds.push(regularUser.id, adminUser.id);
    userToken = (await createSession(prisma, regularUser.id)).token;
    adminToken = (await createSession(prisma, adminUser.id)).token;

    const sbx = await prisma.sandboxRecord.create({
      data: {
        ownerId: regularUser.id,
        strataSandboxId: `strata-sec-${suffix}`,
        name: `sec-${suffix}`,
        username: "secuser",
        image: "ubuntu-24.04",
        state: "running",
      },
    });
    sbxId = sbx.id;
    createdSandboxIds.push(sbx.id);

    await prisma.auditEvent.create({
      data: {
        userId: adminUserId,
        action: "admin.sec.leak_check",
        outcome: "success",
        metadataJson: {
          password: "pw-secret-value",
          privateKey: "-----BEGIN PRIVATE KEY-----\nabc\n-----END PRIVATE KEY-----",
          cookie: "webide_session=session-secret-value",
        },
      },
    });

    const mockStrata = {
      getOwnerUsage: vi.fn().mockResolvedValue({
        home_bytes: 0,
        system_diff_bytes: 0,
        checkpoints_unique_bytes: 0,
        shared_base_bytes: 0,
      }),
      getSandboxStats: vi.fn().mockResolvedValue({ sandbox_id: sbx.strataSandboxId, latest: null }),
      getSandboxUsage: vi.fn().mockResolvedValue({
        home_bytes: 0,
        system_diff_bytes: 0,
        checkpoints_unique_bytes: 0,
        shared_base_bytes: 0,
      }),
      stopSandbox: vi.fn().mockResolvedValue({ id: sbx.strataSandboxId, state: "stopped" }),
      evictSandbox: vi.fn().mockResolvedValue({ id: sbx.strataSandboxId, state: "cold" }),
    } as unknown as HearthStrataClient;

    app = await buildApp({ env, prisma, redis, strata: mockStrata });
    await app.ready();

    ipApp = await buildApp({
      env: {
        ...env,
        ADMIN_ALLOWED_CIDRS: "10.10.0.0/16, 2001:db8::/32",
        ADMIN_TRUST_PROXY_HEADERS: false,
      },
      prisma,
      redis,
      strata: mockStrata,
    });
    await ipApp.ready();

    trustProxyApp = await buildApp({
      env: {
        ...env,
        ADMIN_ALLOWED_CIDRS: "10.10.0.0/16",
        ADMIN_TRUST_PROXY_HEADERS: true,
      },
      prisma,
      redis,
      strata: mockStrata,
    });
    await trustProxyApp.ready();

    rateApp = await buildApp({
      env,
      prisma,
      redis,
      strata: mockStrata,
      hearthMutationRateLimit: { max: 50, windowMs: 60_000, adminMax: 2, adminWindowMs: 60_000 },
    });
    await rateApp.ready();
  });

  afterAll(async () => {
    await Promise.all([app?.close(), ipApp?.close(), trustProxyApp?.close(), rateApp?.close()]);
    await prisma.sandboxRecord.deleteMany({ where: { id: { in: createdSandboxIds } } });
    await prisma.auditEvent.deleteMany({ where: { userId: { in: createdUserIds } } });
    await prisma.user.deleteMany({ where: { id: { in: createdUserIds } } });
    await prisma.$disconnect();
    redis.disconnect();
  });

  it("matches IPv4, IPv4-mapped IPv6, and IPv6 CIDRs accurately and fails closed", () => {
    expect(isIpAllowedByCidrs("10.10.5.9", ["10.10.0.0/16"])).toBe(true);
    expect(isIpAllowedByCidrs("::ffff:10.10.5.9", ["10.10.0.0/16"])).toBe(true);
    expect(isIpAllowedByCidrs("10.11.0.1", ["10.10.0.0/16"])).toBe(false);
    expect(isIpAllowedByCidrs("2001:db8:1::42", ["2001:db8::/32"])).toBe(true);
    expect(isIpAllowedByCidrs("2001:db9::1", ["2001:db8::/32"])).toBe(false);
    expect(isIpAllowedByCidrs("not-an-ip", ["10.10.0.0/16"])).toBe(false);
    expect(isIpAllowedByCidrs("1.2.3.4", [])).toBe(true);
  });

  it("denies anonymous (401) and regular USER (403) across every admin route with no-store headers", async () => {
    const routes: Array<{ method: "GET" | "POST"; url: string; payload?: unknown }> = [
      { method: "GET", url: "/api/v1/admin/overview" },
      { method: "GET", url: "/api/v1/admin/sandboxes" },
      { method: "GET", url: "/api/v1/admin/audit-logs" },
      { method: "GET", url: "/api/v1/admin/telemetry/system" },
      { method: "GET", url: "/api/v1/admin/telemetry/services" },
      { method: "POST", url: `/api/v1/admin/sandboxes/${sbxId}/force-stop`, payload: { reason: "test" } },
      { method: "POST", url: `/api/v1/admin/sandboxes/${sbxId}/force-evict`, payload: { reason: "test" } },
    ];

    const { token: csrf } = issueCsrfToken(env.SESSION_SECRET);
    for (const rt of routes) {
      const anon = await app.inject({
        method: rt.method,
        url: rt.url,
        ...(rt.payload ? { payload: rt.payload } : {}),
      });
      expect(anon.statusCode).toBe(401);
      expect(anon.headers["cache-control"]).toBe("no-store");

      const regular = await app.inject({
        method: rt.method,
        url: rt.url,
        cookies: { [SESSION_COOKIE]: userToken, [CSRF_COOKIE]: csrf },
        headers: { "x-csrf-token": csrf },
        ...(rt.payload ? { payload: rt.payload } : {}),
      });
      expect(regular.statusCode).toBe(403);
      expect(regular.headers["cache-control"]).toBe("no-store");
    }
  });

  it("enforces CSRF on admin mutation endpoints", async () => {
    for (const action of ["force-stop", "force-evict"]) {
      const res = await app.inject({
        method: "POST",
        url: `/api/v1/admin/sandboxes/${sbxId}/${action}`,
        cookies: { [SESSION_COOKIE]: adminToken },
        payload: { reason: "no csrf" },
      });
      expect(res.statusCode).toBe(403);
      expect(res.json().error.code).toBe("CSRF_INVALID");
      expect(res.headers["cache-control"]).toBe("no-store");
    }
  });

  it("enforces ADMIN_ALLOWED_CIDRS and ignores spoofed proxy headers unless trusted", async () => {
    // Untrusted proxy: spoofed X-Forwarded-For must be ignored -> 403.
    const spoofed = await ipApp.inject({
      method: "GET",
      url: "/api/v1/admin/overview",
      cookies: { [SESSION_COOKIE]: adminToken },
      headers: { "x-forwarded-for": "10.10.1.5" },
      remoteAddress: "203.0.113.99",
    });
    expect(spoofed.statusCode).toBe(403);
    expect(spoofed.json().error.code).toBe("ADMIN_IP_FORBIDDEN");
    expect(spoofed.headers["cache-control"]).toBe("no-store");

    // Trusted proxy: matching forwarded IP allowed -> 200; non-matching -> 403.
    const allowed = await trustProxyApp.inject({
      method: "GET",
      url: "/api/v1/admin/overview",
      cookies: { [SESSION_COOKIE]: adminToken },
      headers: { "x-forwarded-for": "10.10.1.5, 198.51.100.1" },
      remoteAddress: "127.0.0.1",
    });
    expect(allowed.statusCode).toBe(200);

    const denied = await trustProxyApp.inject({
      method: "GET",
      url: "/api/v1/admin/overview",
      cookies: { [SESSION_COOKIE]: adminToken },
      headers: { "x-forwarded-for": "198.51.100.9" },
      remoteAddress: "127.0.0.1",
    });
    expect(denied.statusCode).toBe(403);
    expect(denied.json().error.code).toBe("ADMIN_IP_FORBIDDEN");
  });

  it("redacts secrets in audit-log and telemetry responses", async () => {
    const auditRes = await app.inject({
      method: "GET",
      url: `/api/v1/admin/audit-logs?userId=${adminUserId}&action=admin.sec.leak_check`,
      cookies: { [SESSION_COOKIE]: adminToken },
    });
    expect(auditRes.statusCode).toBe(200);
    expect(auditRes.body).not.toContain("pw-secret-value");
    expect(auditRes.body).not.toContain("BEGIN PRIVATE KEY");
    expect(auditRes.body).not.toContain("session-secret-value");

    const telRes = await app.inject({
      method: "GET",
      url: "/api/v1/admin/telemetry/system",
      cookies: { [SESSION_COOKIE]: adminToken },
    });
    expect(telRes.statusCode).toBe(200);
    expect(telRes.body).not.toContain(env.SESSION_SECRET);
    expect(telRes.body).not.toContain(env.RUNNER_SHARED_SECRET);
  });

  it("applies strict mutation rate limiting on /api/v1/admin/* (429)", async () => {
    const { token: csrf } = issueCsrfToken(env.SESSION_SECRET);
    const cookies = { [SESSION_COOKIE]: adminToken, [CSRF_COOKIE]: csrf };
    const headers = { "x-csrf-token": csrf };

    const r1 = await rateApp.inject({
      method: "POST",
      url: `/api/v1/admin/sandboxes/${sbxId}/force-stop`,
      cookies,
      headers,
      payload: { reason: "limit check 1" },
    });
    const r2 = await rateApp.inject({
      method: "POST",
      url: `/api/v1/admin/sandboxes/${sbxId}/force-stop`,
      cookies,
      headers,
      payload: { reason: "limit check 2" },
    });
    const r3 = await rateApp.inject({
      method: "POST",
      url: `/api/v1/admin/sandboxes/${sbxId}/force-stop`,
      cookies,
      headers,
      payload: { reason: "limit check 3" },
    });

    expect(r1.statusCode).toBe(200);
    expect(r2.statusCode).toBe(200);
    expect(r3.statusCode).toBe(429);
    expect(r3.json().error.code).toBe("RATE_LIMITED");
    expect(r3.headers["cache-control"]).toBe("no-store");
  });
});
