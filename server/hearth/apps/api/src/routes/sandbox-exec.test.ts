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

function cookiesOf(res: { cookies: { name: string; value: string }[] }) {
  return Object.fromEntries(res.cookies.map((c) => [c.name, c.value]));
}

describe("sandbox Exec proxy API (H044)", () => {
  const stamp = Date.now();
  const ownerEmail = `exec-owner-${stamp}@example.com`;
  const otherEmail = `exec-other-${stamp}@example.com`;
  const password = "correct horse battery";

  let fakeStrata: ReturnType<typeof createServer>;
  let app: FastifyInstance;
  let prisma: PrismaClient;
  let redis: Redis;
  let ownerCookies: Record<string, string> = {};
  let otherCookies: Record<string, string> = {};
  let sandboxId = "";

  beforeAll(async () => {
    fakeStrata = createServer((req, res: ServerResponse) => {
      if (req.url?.startsWith("/v1/sandboxes/st_exec_1/exec") && req.method === "POST") {
        const frames = [
          { type: "stdout", data: Buffer.from("hello world\n").toString("base64") },
          { type: "stderr", data: Buffer.from("warn line\n").toString("base64") },
          { type: "exit", exit_code: 0 },
        ];
        res.writeHead(200, { "Content-Type": "application/x-ndjson" });
        res.end(frames.map((f) => JSON.stringify(f)).join("\n") + "\n");
        return;
      }
      res.writeHead(404);
      res.end();
    });
    const baseUrl = await new Promise<string>((resolve) => {
      fakeStrata.listen(0, "127.0.0.1", () => {
        resolve(`http://127.0.0.1:${(fakeStrata.address() as AddressInfo).port}`);
      });
    });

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
    app = await buildApp({ env, prisma, redis, strata: new HearthStrataClient({ baseUrl }) });

    const r1 = await app.inject({
      method: "POST",
      url: "/api/v1/auth/register",
      payload: { email: ownerEmail, password, displayName: "Exec Owner" },
    });
    ownerCookies = cookiesOf(r1);
    const ownerId = (r1.json().user as { id: string }).id;

    const r2 = await app.inject({
      method: "POST",
      url: "/api/v1/auth/register",
      payload: { email: otherEmail, password, displayName: "Exec Other" },
    });
    otherCookies = cookiesOf(r2);

    const rec = await prisma.sandboxRecord.create({
      data: {
        ownerId,
        strataSandboxId: "st_exec_1",
        name: "execbox",
        username: "execowner",
        image: "ubuntu:24.04",
        state: "running",
      },
    });
    sandboxId = rec.id;
  });

  afterAll(async () => {
    await prisma.user.deleteMany({ where: { emailNorm: { in: [ownerEmail, otherEmail] } } });
    await app.close();
    await new Promise<void>((resolve) => fakeStrata.close(() => resolve()));
    await prisma.$disconnect();
    await redis.quit();
  });

  it("streams decoded stdout/stderr/exitCode and rejects cross-tenant callers with 404", async () => {
    const cross = await app.inject({
      method: "POST",
      url: `/api/v1/sandboxes/${sandboxId}/exec`,
      cookies: otherCookies,
      headers: { [CSRF_HEADER]: otherCookies[CSRF_COOKIE]! },
      payload: { cmd: ["echo", "nope"] },
    });
    expect(cross.statusCode).toBe(404);

    const res = await app.inject({
      method: "POST",
      url: `/api/v1/sandboxes/${sandboxId}/exec`,
      cookies: ownerCookies,
      headers: { [CSRF_HEADER]: ownerCookies[CSRF_COOKIE]! },
      payload: { cmd: ["sh", "-c", "echo hello world"] },
    });
    expect(res.statusCode).toBe(200);
    expect(res.json()).toMatchObject({
      sandboxId,
      stdout: "hello world\n",
      stderr: "warn line\n",
      exitCode: 0,
      truncated: false,
    });
  });
});
