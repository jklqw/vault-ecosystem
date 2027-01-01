import { createServer, type ServerResponse } from "node:http";
import type { AddressInfo } from "node:net";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { Redis } from "ioredis";
import type { FastifyInstance } from "fastify";
import { createPrismaClient, type PrismaClient } from "@ide/database";
import { buildApp } from "../app.js";
import { loadEnv } from "../config/env.js";
import { CSRF_COOKIE, CSRF_HEADER } from "../plugins/csrf.js";
import { HearthStrataClient } from "../services/strata-client.js";

function sendJson(res: ServerResponse, status: number, body: unknown) {
  const buf = Buffer.from(JSON.stringify(body));
  res.writeHead(status, { "Content-Type": "application/json", "Content-Length": String(buf.length) });
  res.end(buf);
}

function cookiesOf(res: { cookies: { name: string; value: string }[] }) {
  return Object.fromEntries(res.cookies.map((c) => [c.name, c.value]));
}

describe("port discovery & route management API (H037)", () => {
  const stamp = Date.now();
  const ownerEmail = `ports-owner-${stamp}@example.com`;
  const otherEmail = `ports-other-${stamp}@example.com`;
  const password = "correct horse battery";

  let app: FastifyInstance;
  let prisma: PrismaClient;
  let redis: Redis;
  let fakeStrataServer: ReturnType<typeof createServer>;
  let ownerCookies: Record<string, string> = {};
  let otherCookies: Record<string, string> = {};
  let ownerId = "";
  let sandboxId = "";

  beforeAll(async () => {
    fakeStrataServer = createServer((req, res) => {
      if (req.url === "/v1/sandboxes/st_ports_1/ports" && req.method === "GET") {
        sendJson(res, 200, {
          sandbox_id: "st_ports_1",
          ports: [
            { port: 22, protocol: "tcp", address: "0.0.0.0", state: "LISTEN" },
            { port: 3000, protocol: "tcp", address: "0.0.0.0", state: "LISTEN" },
            { port: 5173, protocol: "tcp6", address: "::", state: "LISTEN" },
          ],
        });
        return;
      }
      sendJson(res, 404, { code: "not_found", message: req.url ?? "" });
    });
    const baseUrl = await new Promise<string>((resolve) => {
      fakeStrataServer.listen(0, "127.0.0.1", () => {
        resolve(`http://127.0.0.1:${(fakeStrataServer.address() as AddressInfo).port}`);
      });
    });

    const env = loadEnv({
      NODE_ENV: "test",
      DATABASE_URL: process.env.DATABASE_URL ?? "postgresql://webide:webide@127.0.0.1:5432/webide",
      REDIS_URL: process.env.REDIS_URL ?? "redis://127.0.0.1:6379",
      SESSION_SECRET: "test-session-secret-0123456789abcdef",
      RUNNER_SHARED_SECRET: "test-runner-secret-0123456789abcdef",
      WEB_ORIGIN: "http://localhost:3000",
      PREVIEW_DOMAIN: "preview.hearth.test",
    });
    prisma = createPrismaClient(env.DATABASE_URL);
    redis = new Redis(env.REDIS_URL, { maxRetriesPerRequest: 2 });
    const strata = new HearthStrataClient({ baseUrl });
    app = await buildApp({ env, prisma, redis, strata });

    const r1 = await app.inject({
      method: "POST",
      url: "/api/v1/auth/register",
      payload: { email: ownerEmail, password, displayName: "Ports Owner" },
    });
    ownerCookies = cookiesOf(r1);
    ownerId = (r1.json().user as { id: string }).id;

    const r2 = await app.inject({
      method: "POST",
      url: "/api/v1/auth/register",
      payload: { email: otherEmail, password, displayName: "Ports Other" },
    });
    otherCookies = cookiesOf(r2);

    const rec = await prisma.sandboxRecord.create({
      data: {
        ownerId,
        strataSandboxId: "st_ports_1",
        name: "web",
        username: "portsowner",
        image: "ubuntu:24.04",
        state: "running",
      },
    });
    sandboxId = rec.id;
  });

  afterAll(async () => {
    await prisma.user.deleteMany({ where: { emailNorm: { in: [ownerEmail, otherEmail] } } });
    await app.close();
    await new Promise<void>((resolve) => fakeStrataServer.close(() => resolve()));
    await prisma.$disconnect();
    await redis.quit();
  });

  it("merges discovered ports, defaults routes to private, toggles public with audit event, rejects invalid ports, and blocks cross-tenant access", async () => {
    // Reject privileged/invalid port 22, 0, 70000
    for (const badPort of [22, 0, 70000]) {
      const bad = await app.inject({
        method: "POST",
        url: `/api/v1/sandboxes/${sandboxId}/ports`,
        cookies: ownerCookies,
        headers: { [CSRF_HEADER]: ownerCookies[CSRF_COOKIE]! },
        payload: { port: badPort },
      });
      expect(bad.statusCode).toBe(400);
    }

    // Create route for 3000 without isPublic -> MUST default to private (false)
    const createRes = await app.inject({
      method: "POST",
      url: `/api/v1/sandboxes/${sandboxId}/ports`,
      cookies: ownerCookies,
      headers: { [CSRF_HEADER]: ownerCookies[CSRF_COOKIE]! },
      payload: { port: 3000 },
    });
    expect(createRes.statusCode).toBe(201);
    const created = createRes.json() as {
      route: { port: number; isPublic: boolean; subdomain: string; previewUrl: string };
    };
    expect(created.route.isPublic).toBe(false);
    expect(created.route.subdomain.startsWith("p3000-")).toBe(true);
    expect(created.route.previewUrl).toContain(".preview.hearth.test");

    // GET merges discovered ports (3000 persisted + discovered, 5173 discovered-only private, 22 filtered out)
    const listRes = await app.inject({
      method: "GET",
      url: `/api/v1/sandboxes/${sandboxId}/ports`,
      cookies: ownerCookies,
    });
    expect(listRes.statusCode).toBe(200);
    const list = listRes.json() as {
      ports: Array<{ port: number; isPublic: boolean; discovered: boolean; routeId: string | null }>;
    };
    expect(list.ports.map((p) => p.port)).toEqual([3000, 5173]);
    expect(list.ports[0]?.discovered).toBe(true);
    expect(list.ports[0]?.routeId).not.toBeNull();
    expect(list.ports[0]?.isPublic).toBe(false);
    expect(list.ports[1]?.discovered).toBe(true);
    expect(list.ports[1]?.routeId).toBeNull();
    expect(list.ports[1]?.isPublic).toBe(false);

    // Explicit public toggle -> PATCH + AuditEvent port.visibility.changed
    const patchRes = await app.inject({
      method: "PATCH",
      url: `/api/v1/sandboxes/${sandboxId}/ports/3000`,
      cookies: ownerCookies,
      headers: { [CSRF_HEADER]: ownerCookies[CSRF_COOKIE]! },
      payload: { isPublic: true },
    });
    expect(patchRes.statusCode).toBe(200);
    expect((patchRes.json() as { route: { isPublic: boolean } }).route.isPublic).toBe(true);

    const auditRow = await prisma.auditEvent.findFirst({
      where: { userId: ownerId, action: "port.visibility.changed" },
      orderBy: { createdAt: "desc" },
    });
    expect(auditRow).not.toBeNull();
    expect(auditRow?.metadataJson).toMatchObject({
      sandboxId,
      port: 3000,
      previousIsPublic: false,
      isPublic: true,
    });

    // Cross-tenant GET/POST/PATCH/DELETE -> 404
    expect(
      (await app.inject({ method: "GET", url: `/api/v1/sandboxes/${sandboxId}/ports`, cookies: otherCookies })).statusCode,
    ).toBe(404);
    expect(
      (
        await app.inject({
          method: "POST",
          url: `/api/v1/sandboxes/${sandboxId}/ports`,
          cookies: otherCookies,
          headers: { [CSRF_HEADER]: otherCookies[CSRF_COOKIE]! },
          payload: { port: 8080 },
        })
      ).statusCode,
    ).toBe(404);
    expect(
      (
        await app.inject({
          method: "PATCH",
          url: `/api/v1/sandboxes/${sandboxId}/ports/3000`,
          cookies: otherCookies,
          headers: { [CSRF_HEADER]: otherCookies[CSRF_COOKIE]! },
          payload: { isPublic: false },
        })
      ).statusCode,
    ).toBe(404);
    expect(
      (
        await app.inject({
          method: "DELETE",
          url: `/api/v1/sandboxes/${sandboxId}/ports/3000`,
          cookies: otherCookies,
          headers: { [CSRF_HEADER]: otherCookies[CSRF_COOKIE]! },
        })
      ).statusCode,
    ).toBe(404);

    // Owner DELETE -> 204
    const delRes = await app.inject({
      method: "DELETE",
      url: `/api/v1/sandboxes/${sandboxId}/ports/3000`,
      cookies: ownerCookies,
      headers: { [CSRF_HEADER]: ownerCookies[CSRF_COOKIE]! },
    });
    expect(delRes.statusCode).toBe(204);
  });
});
