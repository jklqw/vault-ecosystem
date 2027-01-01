import { generateKeyPairSync, randomBytes } from "node:crypto";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { Redis } from "ioredis";
import type { FastifyInstance } from "fastify";
import { createPrismaClient, type PrismaClient } from "@ide/database";
import { buildApp } from "../app.js";
import { loadEnv } from "../config/env.js";
import { CSRF_COOKIE, CSRF_HEADER } from "../plugins/csrf.js";

function sshString(bytes: Buffer): Buffer {
  const len = Buffer.alloc(4);
  len.writeUInt32BE(bytes.length, 0);
  return Buffer.concat([len, bytes]);
}

function makeEd25519Key(comment = "user@hearth"): string {
  const wire = Buffer.concat([sshString(Buffer.from("ssh-ed25519")), sshString(randomBytes(32))]);
  return `ssh-ed25519 ${wire.toString("base64")} ${comment}`;
}

function makeRsaKey(bits: number): string {
  const { publicKey } = generateKeyPairSync("rsa", { modulusLength: bits });
  const jwk = publicKey.export({ format: "jwk" }) as { e: string; n: string };
  const eRaw = Buffer.from(jwk.e, "base64url");
  const nRaw = Buffer.from(jwk.n, "base64url");
  const eMpint = (eRaw[0]! & 0x80) !== 0 ? Buffer.concat([Buffer.from([0]), eRaw]) : eRaw;
  const nMpint = (nRaw[0]! & 0x80) !== 0 ? Buffer.concat([Buffer.from([0]), nRaw]) : nRaw;
  const wire = Buffer.concat([
    sshString(Buffer.from("ssh-rsa")),
    sshString(eMpint),
    sshString(nMpint),
  ]);
  return `ssh-rsa ${wire.toString("base64")} rsa@hearth`;
}

function cookiesOf(res: { cookies: { name: string; value: string }[] }) {
  return Object.fromEntries(res.cookies.map((c) => [c.name, c.value]));
}

describe("SSH public key management API (H034)", () => {
  const stamp = Date.now();
  const ownerEmail = `ssh-owner-${stamp}@example.com`;
  const otherEmail = `ssh-other-${stamp}@example.com`;
  const password = "correct horse battery";

  let app: FastifyInstance;
  let prisma: PrismaClient;
  let redis: Redis;
  let ownerCookies: Record<string, string> = {};
  let otherCookies: Record<string, string> = {};

  beforeAll(async () => {
    const env = loadEnv({
      NODE_ENV: "test",
      DATABASE_URL: process.env.DATABASE_URL ?? "postgresql://webide:webide@127.0.0.1:5432/webide",
      REDIS_URL: process.env.REDIS_URL ?? "redis://127.0.0.1:6379",
      SESSION_SECRET: "test-session-secret-0123456789abcdef",
      RUNNER_SHARED_SECRET: "test-runner-secret-0123456789abcdef",
      WEB_ORIGIN: "http://localhost:3000",
    });
    prisma = createPrismaClient(env.DATABASE_URL);
    redis = new Redis(env.REDIS_URL, { maxRetriesPerRequest: 2 });
    app = await buildApp({ env, prisma, redis });

    const r1 = await app.inject({
      method: "POST",
      url: "/api/v1/auth/register",
      payload: { email: ownerEmail, password, displayName: "SSH Owner" },
    });
    expect(r1.statusCode).toBe(201);
    ownerCookies = cookiesOf(r1);

    const r2 = await app.inject({
      method: "POST",
      url: "/api/v1/auth/register",
      payload: { email: otherEmail, password, displayName: "SSH Other" },
    });
    expect(r2.statusCode).toBe(201);
    otherCookies = cookiesOf(r2);
  });

  afterAll(async () => {
    await prisma.user.deleteMany({ where: { emailNorm: { in: [ownerEmail, otherEmail] } } });
    await app.close();
    await prisma.$disconnect();
    await redis.quit();
  });

  it("manages ed25519 and rsa-2048 keys, rejects weak/invalid/private keys, enforces 409 duplicate and 404 cross-tenant delete", async () => {
    const edKey = makeEd25519Key("laptop");
    const rsaKey = makeRsaKey(2048);

    // Add ed25519
    const createEd = await app.inject({
      method: "POST",
      url: "/api/v1/ssh-keys",
      cookies: ownerCookies,
      headers: { [CSRF_HEADER]: ownerCookies[CSRF_COOKIE]! },
      payload: { name: "Laptop", publicKey: edKey },
    });
    expect(createEd.statusCode).toBe(201);
    const edBody = createEd.json() as { key: { id: string; algorithm: string; fingerprint: string } };
    expect(edBody.key.algorithm).toBe("ssh-ed25519");
    expect(edBody.key.fingerprint.startsWith("SHA256:")).toBe(true);

    // Duplicate fingerprint (same user) -> 409
    const dup = await app.inject({
      method: "POST",
      url: "/api/v1/ssh-keys",
      cookies: ownerCookies,
      headers: { [CSRF_HEADER]: ownerCookies[CSRF_COOKIE]! },
      payload: { name: "Duplicate", publicKey: edKey },
    });
    expect(dup.statusCode).toBe(409);

    // Add rsa-2048
    const createRsa = await app.inject({
      method: "POST",
      url: "/api/v1/ssh-keys",
      cookies: ownerCookies,
      headers: { [CSRF_HEADER]: ownerCookies[CSRF_COOKIE]! },
      payload: { name: "Workstation", publicKey: rsaKey },
    });
    expect(createRsa.statusCode).toBe(201);

    // Reject DSA, weak RSA 1024, private key
    for (const badKey of [
      `ssh-dss ${Buffer.from("abcd").toString("base64")}`,
      makeRsaKey(1024),
      "-----BEGIN OPENSSH PRIVATE KEY-----\nabcd\n-----END OPENSSH PRIVATE KEY-----",
    ]) {
      const bad = await app.inject({
        method: "POST",
        url: "/api/v1/ssh-keys",
        cookies: ownerCookies,
        headers: { [CSRF_HEADER]: ownerCookies[CSRF_COOKIE]! },
        payload: { name: "Bad", publicKey: badKey },
      });
      expect(bad.statusCode).toBe(400);
    }

    // List keys
    const list = await app.inject({
      method: "GET",
      url: "/api/v1/ssh-keys",
      cookies: ownerCookies,
    });
    expect(list.statusCode).toBe(200);
    expect((list.json() as { keys: unknown[] }).keys).toHaveLength(2);

    // Cross-tenant delete -> 404
    const crossDel = await app.inject({
      method: "DELETE",
      url: `/api/v1/ssh-keys/${edBody.key.id}`,
      cookies: otherCookies,
      headers: { [CSRF_HEADER]: otherCookies[CSRF_COOKIE]! },
    });
    expect(crossDel.statusCode).toBe(404);

    // Owner delete -> 204
    const del = await app.inject({
      method: "DELETE",
      url: `/api/v1/ssh-keys/${edBody.key.id}`,
      cookies: ownerCookies,
      headers: { [CSRF_HEADER]: ownerCookies[CSRF_COOKIE]! },
    });
    expect(del.statusCode).toBe(204);
  });
});
