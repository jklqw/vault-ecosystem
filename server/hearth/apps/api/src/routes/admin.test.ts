import { randomUUID } from "node:crypto";
import { afterAll, beforeAll, describe, expect, it, vi } from "vitest";
import { createPrismaClient, type PrismaClient } from "@ide/database";
import { Redis } from "ioredis";
import { buildApp } from "../app.js";
import { loadEnv } from "../config/env.js";
import { CSRF_COOKIE, issueCsrfToken } from "../plugins/csrf.js";
import { createSession, SESSION_COOKIE } from "../services/sessions.js";
import type { HearthStrataClient } from "../services/strata-client.js";

const env = loadEnv();
const prisma: PrismaClient = createPrismaClient();
const redis = new Redis(env.REDIS_URL, { maxRetriesPerRequest: 2 });

describe("admin fleet monitor & control routes (H060)", () => {
  const createdUserIds: string[] = [];
  const createdSandboxIds: string[] = [];
  let ownerUserId = "";
  let adminUserId = "";
  let adminToken = "";
  let regularToken = "";
  let sbxAId = "";
  let sbxBId = "";
  let stopMock: ReturnType<typeof vi.fn>;
  let evictMock: ReturnType<typeof vi.fn>;
  let app: Awaited<ReturnType<typeof buildApp>>;

  beforeAll(async () => {
    const suffix = randomUUID().slice(0, 8);
    const adminUser = await prisma.user.create({
      data: {
        email: `fleet-admin-${suffix}@example.com`,
        emailNorm: `fleet-admin-${suffix}@example.com`,
        passwordHash: "!test",
        displayName: "Fleet Admin",
        role: "ADMIN",
      },
    });
    const regularUser = await prisma.user.create({
      data: {
        email: `fleet-user-${suffix}@example.com`,
        emailNorm: `fleet-user-${suffix}@example.com`,
        passwordHash: "!test",
        displayName: "Fleet User",
        role: "USER",
      },
    });
    adminUserId = adminUser.id;
    ownerUserId = regularUser.id;
    createdUserIds.push(adminUser.id, regularUser.id);

    adminToken = (await createSession(prisma, adminUser.id)).token;
    regularToken = (await createSession(prisma, regularUser.id)).token;

    const sbxA = await prisma.sandboxRecord.create({
      data: {
        ownerId: ownerUserId,
        strataSandboxId: `strata-a-${suffix}`,
        name: `alpha-${suffix}`,
        username: "alice",
        image: "ubuntu-24.04",
        state: "running",
      },
    });
    const sbxB = await prisma.sandboxRecord.create({
      data: {
        ownerId: ownerUserId,
        strataSandboxId: `strata-b-${suffix}`,
        name: `beta-${suffix}`,
        username: "alice",
        image: "ubuntu-24.04",
        state: "stopped",
      },
    });
    sbxAId = sbxA.id;
    sbxBId = sbxB.id;
    createdSandboxIds.push(sbxA.id, sbxB.id);

    stopMock = vi.fn().mockResolvedValue({ id: sbxA.strataSandboxId, state: "stopped" });
    evictMock = vi.fn().mockResolvedValue({ id: sbxB.strataSandboxId, state: "cold" });

    const mockStrata = {
      getOwnerUsage: vi.fn().mockResolvedValue({
        home_bytes: 1000,
        system_diff_bytes: 2000,
        checkpoints_unique_bytes: 3000,
        shared_base_bytes: 50000,
      }),
      getSandboxStats: vi.fn().mockImplementation(async (strataId: string) => ({
        sandbox_id: strataId,
        latest: {
          mem_current_bytes: strataId === sbxA.strataSandboxId ? 512_000_000 : 0,
          mem_limit_bytes: 1_073_741_824,
          cpu_percent: strataId === sbxA.strataSandboxId ? 42.5 : 0,
        },
      })),
      getSandboxUsage: vi.fn().mockImplementation(async (strataId: string) => ({
        home_bytes: strataId === sbxA.strataSandboxId ? 100 : 5000,
        system_diff_bytes: 200,
        checkpoints_unique_bytes: 300,
        shared_base_bytes: 10000,
      })),
      stopSandbox: stopMock,
      evictSandbox: evictMock,
    } as unknown as HearthStrataClient;

    // Seed one audit event containing secret-like metadata to verify redaction.
    await prisma.auditEvent.create({
      data: {
        userId: adminUserId,
        action: "admin.test.secret_seed",
        outcome: "success",
        metadataJson: {
          token: "should-be-redacted",
          note: "Bearer abcdefghijklmnop",
        },
      },
    });

    app = await buildApp({
      env,
      prisma,
      redis,
      strata: mockStrata,
    });
    await app.ready();
  });

  afterAll(async () => {
    await app?.close();
    await prisma.sandboxRecord.deleteMany({ where: { id: { in: createdSandboxIds } } });
    await prisma.auditEvent.deleteMany({ where: { userId: { in: createdUserIds } } });
    await prisma.user.deleteMany({ where: { id: { in: createdUserIds } } });
    await prisma.$disconnect();
    redis.disconnect();
  });

  it("denies regular USER and returns consolidated overview for ADMIN", async () => {
    expect(
      (
        await app.inject({
          method: "GET",
          url: "/api/v1/admin/overview",
          cookies: { [SESSION_COOKIE]: regularToken },
        })
      ).statusCode,
    ).toBe(403);

    const res = await app.inject({
      method: "GET",
      url: "/api/v1/admin/overview",
      cookies: { [SESSION_COOKIE]: adminToken },
    });
    expect(res.statusCode).toBe(200);
    expect(res.headers["cache-control"]).toBe("no-store");
    const body = res.json();
    expect(body.users.total).toBeGreaterThanOrEqual(2);
    expect(body.sandboxes.total).toBeGreaterThanOrEqual(2);
    expect(body.storage.source).toBe("strata");
    expect(body.storage.billableBytes).toBeGreaterThan(0);
    expect(body.storage.sharedBaseBytes).toBeGreaterThan(0);
    expect(body.host.cpu.cores).toBeGreaterThanOrEqual(1);
  });

  it("paginates, filters, and sorts fleet sandboxes by resource metrics", async () => {
    const byDisk = await app.inject({
      method: "GET",
      url: `/api/v1/admin/sandboxes?ownerId=${ownerUserId}&sortBy=diskBytes&sortDir=desc&limit=10`,
      cookies: { [SESSION_COOKIE]: adminToken },
    });
    expect(byDisk.statusCode).toBe(200);
    expect(byDisk.json().total).toBe(2);
    expect(byDisk.json().sandboxes[0].id).toBe(sbxBId);
    expect(byDisk.json().sandboxes[1].id).toBe(sbxAId);

    const byMem = await app.inject({
      method: "GET",
      url: `/api/v1/admin/sandboxes?ownerId=${ownerUserId}&sortBy=memoryBytes&sortDir=desc&page=1&limit=1`,
      cookies: { [SESSION_COOKIE]: adminToken },
    });
    expect(byMem.statusCode).toBe(200);
    expect(byMem.json().sandboxes).toHaveLength(1);
    expect(byMem.json().sandboxes[0].id).toBe(sbxAId);
    expect(byMem.json().totalPages).toBe(2);

    const filtered = await app.inject({
      method: "GET",
      url: `/api/v1/admin/sandboxes?ownerId=${ownerUserId}&state=running`,
      cookies: { [SESSION_COOKIE]: adminToken },
    });
    expect(filtered.statusCode).toBe(200);
    expect(filtered.json().total).toBe(1);
    expect(filtered.json().sandboxes[0].id).toBe(sbxAId);
  });

  it("requires non-empty reason and executes force-stop/force-evict with redacted audit trail", async () => {
    const { token: csrf } = issueCsrfToken(env.SESSION_SECRET);
    const headers = { "x-csrf-token": csrf };
    const cookies = { [SESSION_COOKIE]: adminToken, [CSRF_COOKIE]: csrf };

    const missingReason = await app.inject({
      method: "POST",
      url: `/api/v1/admin/sandboxes/${sbxAId}/force-stop`,
      cookies,
      headers,
      payload: { reason: "   " },
    });
    expect(missingReason.statusCode).toBe(400);

    const stopRes = await app.inject({
      method: "POST",
      url: `/api/v1/admin/sandboxes/${sbxAId}/force-stop`,
      cookies,
      headers,
      payload: { reason: "Runaway CPU; auth Bearer supersecret12345" },
    });
    expect(stopRes.statusCode).toBe(200);
    expect(stopRes.json().state).toBe("stopped");
    expect(stopRes.json().reason).not.toContain("supersecret12345");
    expect(stopMock).toHaveBeenCalledTimes(1);

    const evictRes = await app.inject({
      method: "POST",
      url: `/api/v1/admin/sandboxes/${sbxBId}/force-evict`,
      cookies,
      headers,
      payload: { reason: "Reclaiming disk space" },
    });
    expect(evictRes.statusCode).toBe(200);
    expect(evictRes.json().state).toBe("cold");
    expect(evictMock).toHaveBeenCalledTimes(1);

    const stopAudit = await prisma.auditEvent.findFirst({
      where: { userId: adminUserId, action: "admin.sandbox.force_stop" },
      orderBy: { createdAt: "desc" },
    });
    expect(stopAudit).not.toBeNull();
    expect(JSON.stringify(stopAudit?.metadataJson)).not.toContain("supersecret12345");
    expect(JSON.stringify(stopAudit?.metadataJson)).toContain(sbxAId);
    expect(JSON.stringify(stopAudit?.metadataJson)).toContain(ownerUserId);
  });

  it("paginates, filters, and redacts audit logs", async () => {
    const res = await app.inject({
      method: "GET",
      url: `/api/v1/admin/audit-logs?userId=${adminUserId}&action=admin.test.secret_seed`,
      cookies: { [SESSION_COOKIE]: adminToken },
    });
    expect(res.statusCode).toBe(200);
    expect(res.headers["cache-control"]).toBe("no-store");
    expect(res.json().events).toHaveLength(1);
    const meta = JSON.stringify(res.json().events[0].metadata);
    expect(meta).not.toContain("should-be-redacted");
    expect(meta).not.toContain("abcdefghijklmnop");
    expect(meta).toContain("[REDACTED]");
  });
});
