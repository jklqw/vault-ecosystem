import { randomUUID } from "node:crypto";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { createPrismaClient, type PrismaClient } from "@ide/database";
import { Redis } from "ioredis";
import { loadEnv } from "../config/env.js";
import { buildApp } from "../app.js";
import { CSRF_COOKIE, issueCsrfToken } from "./csrf.js";
import { createSession, SESSION_COOKIE } from "../services/sessions.js";
import { hasAdminAccess, isAdminRole, isOwnerRole } from "./admin-auth.js";

const env = loadEnv();
const prisma: PrismaClient = createPrismaClient();
const redis = new Redis(env.REDIS_URL, { maxRetriesPerRequest: 2 });

describe("admin-auth RBAC plugin (H058)", () => {
  const createdUserIds: string[] = [];
  let userToken = "";
  let adminToken = "";
  let ownerToken = "";
  let legacyAdminToken = "";
  let userId = "";
  let legacyAdminId = "";
  let app: Awaited<ReturnType<typeof buildApp>>;

  beforeAll(async () => {
    const suffix = randomUUID().slice(0, 8);
    const regularUser = await prisma.user.create({
      data: {
        email: `rbac-user-${suffix}@example.com`,
        emailNorm: `rbac-user-${suffix}@example.com`,
        passwordHash: "!test",
        displayName: "Regular User",
        role: "USER",
      },
    });
    const adminUser = await prisma.user.create({
      data: {
        email: `rbac-admin-${suffix}@example.com`,
        emailNorm: `rbac-admin-${suffix}@example.com`,
        passwordHash: "!test",
        displayName: "Admin User",
        role: "ADMIN",
      },
    });
    const ownerUser = await prisma.user.create({
      data: {
        email: `rbac-owner-${suffix}@example.com`,
        emailNorm: `rbac-owner-${suffix}@example.com`,
        passwordHash: "!test",
        displayName: "Owner User",
        role: "OWNER",
      },
    });
    const legacyAdminUser = await prisma.user.create({
      data: {
        email: `rbac-legacy-${suffix}@example.com`,
        emailNorm: `rbac-legacy-${suffix}@example.com`,
        passwordHash: "!test",
        displayName: "Legacy Admin",
        role: "USER",
      },
    });
    userId = regularUser.id;
    legacyAdminId = legacyAdminUser.id;
    createdUserIds.push(regularUser.id, adminUser.id, ownerUser.id, legacyAdminUser.id);

    userToken = (await createSession(prisma, regularUser.id)).token;
    adminToken = (await createSession(prisma, adminUser.id)).token;
    ownerToken = (await createSession(prisma, ownerUser.id)).token;
    legacyAdminToken = (await createSession(prisma, legacyAdminUser.id)).token;

    app = await buildApp({
      env: { ...env, ADMIN_USER_IDS: legacyAdminId },
      prisma,
      redis,
    });

    app.get("/api/v1/test-admin", { preHandler: [app.requireAdmin] }, async () => ({
      ok: true,
    }));
    app.post("/api/v1/test-admin", { preHandler: [app.requireAdmin] }, async () => ({
      mutated: true,
    }));
    app.get("/api/v1/test-owner", { preHandler: [app.requireOwner] }, async () => ({
      ownerOk: true,
    }));
    await app.ready();
  });

  afterAll(async () => {
    await app?.close();
    await prisma.auditEvent.deleteMany({ where: { userId: { in: createdUserIds } } });
    await prisma.user.deleteMany({ where: { id: { in: createdUserIds } } });
    await prisma.$disconnect();
    redis.disconnect();
  });

  it("evaluates role helpers cleanly", () => {
    expect(isAdminRole("USER")).toBe(false);
    expect(isAdminRole("ADMIN")).toBe(true);
    expect(isAdminRole("OWNER")).toBe(true);
    expect(isOwnerRole("ADMIN")).toBe(false);
    expect(isOwnerRole("OWNER")).toBe(true);
    expect(hasAdminAccess({ id: "u1", role: "USER" }, "u1,u2")).toBe(true);
    expect(hasAdminAccess({ id: "u3", role: "USER" }, "u1,u2")).toBe(false);
  });

  it("returns 401 for anonymous callers on admin and owner routes", async () => {
    const rAdmin = await app.inject({ method: "GET", url: "/api/v1/test-admin" });
    expect(rAdmin.statusCode).toBe(401);
    const rOwner = await app.inject({ method: "GET", url: "/api/v1/test-owner" });
    expect(rOwner.statusCode).toBe(401);
  });

  it("denies regular USER with constant-shape 403 and records audit event", async () => {
    const r = await app.inject({
      method: "GET",
      url: "/api/v1/test-admin",
      cookies: { [SESSION_COOKIE]: userToken },
    });
    expect(r.statusCode).toBe(403);
    expect(r.json().error.code).toBe("ADMIN_REQUIRED");
    expect(r.json().error.message).toBe("Administrator privileges required");

    const auditRow = await prisma.auditEvent.findFirst({
      where: { userId, action: "admin.access.denied", outcome: "denied" },
      orderBy: { createdAt: "desc" },
    });
    expect(auditRow).not.toBeNull();
  });

  it("allows ADMIN on requireAdmin and denies ADMIN on requireOwner", async () => {
    const ok = await app.inject({
      method: "GET",
      url: "/api/v1/test-admin",
      cookies: { [SESSION_COOKIE]: adminToken },
    });
    expect(ok.statusCode).toBe(200);
    expect(ok.json()).toEqual({ ok: true });

    const denied = await app.inject({
      method: "GET",
      url: "/api/v1/test-owner",
      cookies: { [SESSION_COOKIE]: adminToken },
    });
    expect(denied.statusCode).toBe(403);
    expect(denied.json().error.code).toBe("OWNER_REQUIRED");
  });

  it("allows OWNER on both requireAdmin and requireOwner", async () => {
    const r1 = await app.inject({
      method: "GET",
      url: "/api/v1/test-admin",
      cookies: { [SESSION_COOKIE]: ownerToken },
    });
    expect(r1.statusCode).toBe(200);

    const r2 = await app.inject({
      method: "GET",
      url: "/api/v1/test-owner",
      cookies: { [SESSION_COOKIE]: ownerToken },
    });
    expect(r2.statusCode).toBe(200);
    expect(r2.json()).toEqual({ ownerOk: true });
  });

  it("supports ADMIN_USER_IDS fallback for requireAdmin only", async () => {
    const ok = await app.inject({
      method: "GET",
      url: "/api/v1/test-admin",
      cookies: { [SESSION_COOKIE]: legacyAdminToken },
    });
    expect(ok.statusCode).toBe(200);

    const denied = await app.inject({
      method: "GET",
      url: "/api/v1/test-owner",
      cookies: { [SESSION_COOKIE]: legacyAdminToken },
    });
    expect(denied.statusCode).toBe(403);
  });

  it("enforces CSRF on cookie-authenticated admin mutations", async () => {
    const noCsrf = await app.inject({
      method: "POST",
      url: "/api/v1/test-admin",
      cookies: { [SESSION_COOKIE]: adminToken },
      payload: {},
    });
    expect(noCsrf.statusCode).toBe(403);
    expect(noCsrf.json().error.code).toBe("CSRF_INVALID");

    const { token: csrf } = issueCsrfToken(env.SESSION_SECRET);
    const withCsrf = await app.inject({
      method: "POST",
      url: "/api/v1/test-admin",
      cookies: { [SESSION_COOKIE]: adminToken, [CSRF_COOKIE]: csrf },
      headers: { "x-csrf-token": csrf },
      payload: {},
    });
    expect(withCsrf.statusCode).toBe(200);
    expect(withCsrf.json()).toEqual({ mutated: true });
  });
});
