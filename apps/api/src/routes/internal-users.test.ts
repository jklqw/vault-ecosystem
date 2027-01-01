import { randomUUID } from "node:crypto";
import { createServer, type Server } from "node:http";
import type { FastifyInstance } from "fastify";
import { PrismaClient } from "@prisma/client";
import { Redis } from "ioredis";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { buildApp } from "../app.js";
import { loadEnv } from "../config/env.js";
import { computeSyncSignature } from "./internal-users.js";

const SERVICE_TOKEN = "hearth-drive-sync-token-99887766";

function signedHeaders(rawBody: string, ts: string = new Date().toISOString()) {
  return {
    authorization: `Bearer ${SERVICE_TOKEN}`,
    "content-type": "application/json",
    "x-sync-timestamp": ts,
    "x-sync-signature": computeSyncSignature(SERVICE_TOKEN, ts, Buffer.from(rawBody, "utf8")),
  };
}

describe("Unified Hearth <-> Drive passwordless HMAC account sync", () => {
  let prisma: PrismaClient;
  let redis: Redis;
  let app: FastifyInstance;
  let fakeDrive: Server;
  const driveSyncCalls: Array<{ auth: string | undefined; body: Record<string, unknown> }> = [];
  const createdEmails: string[] = [];

  beforeAll(async () => {
    fakeDrive = createServer((req, res) => {
      const chunks: Buffer[] = [];
      req.on("data", (c: Buffer) => chunks.push(c));
      req.on("end", () => {
        if (req.url === "/v1/users/sync" && req.method === "POST") {
          driveSyncCalls.push({
            auth: req.headers.authorization,
            body: JSON.parse(Buffer.concat(chunks).toString("utf8")) as Record<string, unknown>,
          });
          res.writeHead(201, { "Content-Type": "application/json" });
          res.end(JSON.stringify({ id: "drv_1", created: true }));
          return;
        }
        res.writeHead(404);
        res.end();
      });
    });
    await new Promise<void>((resolve) => fakeDrive.listen(0, "127.0.0.1", resolve));
    const drivePort = (fakeDrive.address() as { port: number }).port;

    const env = loadEnv({
      ...process.env,
      DRIVE_API_URL: `http://127.0.0.1:${drivePort}`,
      DRIVE_SERVICE_TOKEN: SERVICE_TOKEN,
    });
    prisma = new PrismaClient();
    redis = new Redis(env.REDIS_URL);
    app = await buildApp({ env, prisma, redis });
  });

  afterAll(async () => {
    if (createdEmails.length > 0) {
      const users = await prisma.user.findMany({ where: { emailNorm: { in: createdEmails } } });
      const ids = users.map((u) => u.id);
      if (ids.length > 0) {
        await prisma.auditEvent.deleteMany({ where: { userId: { in: ids } } });
        await prisma.user.deleteMany({ where: { id: { in: ids } } });
      }
    }
    await app.close();
    await new Promise<void>((resolve) => fakeDrive.close(() => resolve()));
    await prisma.$disconnect();
    redis.disconnect();
  });

  it("enforces Bearer + HMAC signature on /internal/users/sync and omits passwords outbound", async () => {
    const email1 = `sync-d2h-${randomUUID().slice(0, 8)}@platform.local`;
    createdEmails.push(email1.toLowerCase());
    const validRaw = JSON.stringify({
      event: "account.upsert",
      email: email1,
      displayName: "D2H User",
      isActive: true,
      driveUserId: "drv-uuid-1",
    });

    // Fail-closed auth checks
    expect(
      (
        await app.inject({
          method: "POST",
          url: "/internal/users/sync",
          headers: { "content-type": "application/json" },
          payload: validRaw,
        })
      ).statusCode,
    ).toBe(401);

    // Bearer without HMAC headers -> 401
    expect(
      (
        await app.inject({
          method: "POST",
          url: "/internal/users/sync",
          headers: { authorization: `Bearer ${SERVICE_TOKEN}`, "content-type": "application/json" },
          payload: validRaw,
        })
      ).statusCode,
    ).toBe(401);

    // Bad HMAC signature -> 401
    expect(
      (
        await app.inject({
          method: "POST",
          url: "/internal/users/sync",
          headers: {
            ...signedHeaders(validRaw),
            "x-sync-signature": `sha256=${"0".repeat(64)}`,
          },
          payload: validRaw,
        })
      ).statusCode,
    ).toBe(401);

    // Stale timestamp (> 300s) -> 401
    const staleTs = new Date(Date.now() - 600_000).toISOString();
    expect(
      (
        await app.inject({
          method: "POST",
          url: "/internal/users/sync",
          headers: signedHeaders(validRaw, staleTs),
          payload: validRaw,
        })
      ).statusCode,
    ).toBe(401);

    // Rejects legacy password field via strict schema -> 400
    const withPassword = JSON.stringify({
      event: "account.upsert",
      email: email1,
      displayName: "D2H User",
      password: "Str0ng!Password123",
    });
    expect(
      (
        await app.inject({
          method: "POST",
          url: "/internal/users/sync",
          headers: signedHeaders(withPassword),
          payload: withPassword,
        })
      ).statusCode,
    ).toBe(400);

    // Valid signed passwordless upsert creates user with random unusable Argon2id hash
    const created = await app.inject({
      method: "POST",
      url: "/internal/users/sync",
      headers: signedHeaders(validRaw),
      payload: validRaw,
    });
    expect(created.statusCode).toBe(201);
    expect(created.json().created).toBe(true);
    expect(created.json().status).toBe("active");

    const dbUser = await prisma.user.findUnique({ where: { emailNorm: email1.toLowerCase() } });
    expect(dbUser?.passwordHash.startsWith("$argon2id$")).toBe(true);

    // Audit metadata never leaks service token
    const auditRows = await prisma.auditEvent.findMany({
      where: { userId: created.json().id as string },
    });
    expect(JSON.stringify(auditRows)).not.toContain(SERVICE_TOKEN);

    // Registering on Hearth sends passwordless { email, full_name, is_active } to Drive
    const email2 = `sync-h2d-${randomUUID().slice(0, 8)}@platform.local`;
    createdEmails.push(email2.toLowerCase());
    const reg = await app.inject({
      method: "POST",
      url: "/api/v1/auth/register",
      payload: { email: email2, displayName: "H2D User", password: "Str0ng!Password456" },
    });
    expect(reg.statusCode).toBe(201);
    const matching = driveSyncCalls.find(
      (c) => c.auth === `Bearer ${SERVICE_TOKEN}` && c.body.email === email2,
    );
    expect(matching).toBeDefined();
    expect(matching?.body).toEqual({
      email: email2,
      full_name: "H2D User",
      is_active: true,
    });
    expect("password" in (matching?.body ?? {})).toBe(false);
  });
});
