import Fastify from "fastify";
import { createServer, type Server } from "node:http";
import type { PrismaClient } from "@prisma/client";
import { afterAll, beforeAll, describe, expect, it, vi } from "vitest";
import { loadEnv } from "../config/env.js";
import { syncAccountToDrive } from "../services/drive-account-sync.js";
import {
  computeSyncSignature,
  internalUsersRoutes,
  verifySyncSignature,
} from "./internal-users.js";

const SECRET = "hearth-drive-sync-unit-secret-99887766";

function signedHeaders(rawBody: string, ts: string = new Date().toISOString()) {
  return {
    authorization: `Bearer ${SECRET}`,
    "content-type": "application/json",
    "x-sync-timestamp": ts,
    "x-sync-signature": computeSyncSignature(SECRET, ts, Buffer.from(rawBody, "utf8")),
  };
}

describe("internalUsersRoutes passwordless HMAC contract (unit)", () => {
  let fakeDrive: Server;
  let drivePort = 0;
  const outboundCalls: Array<{ auth: string | undefined; body: Record<string, unknown> }> = [];

  beforeAll(async () => {
    fakeDrive = createServer((req, res) => {
      const chunks: Buffer[] = [];
      req.on("data", (c: Buffer) => chunks.push(c));
      req.on("end", () => {
        outboundCalls.push({
          auth: req.headers.authorization,
          body: JSON.parse(Buffer.concat(chunks).toString("utf8")) as Record<string, unknown>,
        });
        res.writeHead(200, { "Content-Type": "application/json" });
        res.end(JSON.stringify({ ok: true }));
      });
    });
    await new Promise<void>((resolve) => fakeDrive.listen(0, "127.0.0.1", resolve));
    drivePort = (fakeDrive.address() as { port: number }).port;
  });

  afterAll(async () => {
    await new Promise<void>((resolve) => fakeDrive.close(() => resolve()));
  });

  it("verifies HMAC signatures in constant time and rejects malformed/tampered inputs", () => {
    const ts = new Date().toISOString();
    const raw = Buffer.from('{"email":"a@b.c"}', "utf8");
    const sig = computeSyncSignature(SECRET, ts, raw);
    expect(verifySyncSignature(SECRET, ts, raw, sig)).toBe(true);
    expect(verifySyncSignature(SECRET, ts, Buffer.from('{"email":"x@b.c"}', "utf8"), sig)).toBe(false);
    expect(verifySyncSignature(SECRET, ts, raw, "bad-format")).toBe(false);
    expect(verifySyncSignature("wrong-secret", ts, raw, sig)).toBe(false);
  });

  it("enforces Bearer + HMAC + timestamp skew + strict passwordless body and Argon2id hash", async () => {
    const users = new Map<string, { id: string; email: string; emailNorm: string; passwordHash: string; displayName: string; status: string }>();
    const prisma = {
      user: {
        findUnique: vi.fn(async ({ where }: { where: { emailNorm: string } }) => users.get(where.emailNorm) ?? null),
        create: vi.fn(async ({ data }: { data: { email: string; emailNorm: string; passwordHash: string; displayName: string; status: string } }) => {
          const row = { id: "u_new_1", ...data };
          users.set(data.emailNorm, row);
          return row;
        }),
        update: vi.fn(async ({ where, data }: { where: { id: string }; data: { displayName?: string; status?: string } }) => {
          const row = [...users.values()].find((u) => u.id === where.id)!;
          if (data.displayName) row.displayName = data.displayName;
          if (data.status) row.status = data.status;
          return row;
        }),
      },
      plan: { findUnique: vi.fn(async () => ({ id: "plan_start" })) },
      userEntitlement: { upsert: vi.fn(async () => ({})) },
      auditEvent: { create: vi.fn(async () => ({})) },
    } as unknown as PrismaClient;

    const app = Fastify();
    app.decorate(
      "env",
      loadEnv({
        DATABASE_URL: "postgresql://x",
        REDIS_URL: "redis://x",
        SESSION_SECRET: "a".repeat(32),
        RUNNER_SHARED_SECRET: "b".repeat(32),
        DRIVE_SERVICE_TOKEN: SECRET,
      }),
    );
    app.decorate("prisma", prisma);
    await app.register(internalUsersRoutes);

    const payload = JSON.stringify({
      event: "account.upsert",
      email: "alice@example.com",
      displayName: "Alice",
      isActive: true,
      driveUserId: "drv-123",
    });

    // Missing auth
    expect(
      (await app.inject({ method: "POST", url: "/internal/users/sync", headers: { "content-type": "application/json" }, payload })).statusCode,
    ).toBe(401);

    // Bearer without HMAC headers
    expect(
      (await app.inject({ method: "POST", url: "/internal/users/sync", headers: { authorization: `Bearer ${SECRET}`, "content-type": "application/json" }, payload })).statusCode,
    ).toBe(401);

    // Stale timestamp (>300s)
    const staleTs = new Date(Date.now() - 600_000).toISOString();
    expect(
      (await app.inject({ method: "POST", url: "/internal/users/sync", headers: signedHeaders(payload, staleTs), payload })).statusCode,
    ).toBe(401);

    // Legacy password field rejected by strict schema
    const withPassword = JSON.stringify({
      event: "account.upsert",
      email: "alice@example.com",
      displayName: "Alice",
      password: "do-not-accept",
    });
    expect(
      (await app.inject({ method: "POST", url: "/internal/users/sync", headers: signedHeaders(withPassword), payload: withPassword })).statusCode,
    ).toBe(400);

    // Valid signed upsert creates user with random Argon2id hash
    const created = await app.inject({
      method: "POST",
      url: "/internal/users/sync",
      headers: signedHeaders(payload),
      payload,
    });
    expect(created.statusCode).toBe(201);
    expect(created.json()).toMatchObject({ email: "alice@example.com", status: "active", created: true });
    expect(users.get("alice@example.com")?.passwordHash.startsWith("$argon2id$")).toBe(true);

    // Deactivation updates status to DISABLED
    const disablePayload = JSON.stringify({
      event: "account.upsert",
      email: "alice@example.com",
      displayName: "Alice",
      isActive: false,
    });
    const disabled = await app.inject({
      method: "POST",
      url: "/internal/users/sync",
      headers: signedHeaders(disablePayload),
      payload: disablePayload,
    });
    expect(disabled.statusCode).toBe(200);
    expect(disabled.json().status).toBe("disabled");

    // Outbound sync omits password completely
    const ok = await syncAccountToDrive(
      { DRIVE_API_URL: `http://127.0.0.1:${drivePort}`, DRIVE_SERVICE_TOKEN: SECRET },
      { warn: vi.fn() },
      { email: "bob@example.com", displayName: "Bob", isActive: true },
    );
    expect(ok).toBe(true);
    expect(outboundCalls).toHaveLength(1);
    expect(outboundCalls[0]?.body).toEqual({
      email: "bob@example.com",
      full_name: "Bob",
      is_active: true,
    });

    await app.close();
  });
});
