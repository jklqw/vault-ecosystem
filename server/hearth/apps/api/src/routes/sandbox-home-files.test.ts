import { createHash } from "node:crypto";
import { createServer, type IncomingMessage, type ServerResponse } from "node:http";
import type { AddressInfo } from "node:net";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { Redis } from "ioredis";
import type { FastifyInstance } from "fastify";
import { createPrismaClient, type PrismaClient } from "@ide/database";
import { buildApp } from "../app.js";
import { loadEnv } from "../config/env.js";
import { CSRF_COOKIE, CSRF_HEADER } from "../plugins/csrf.js";
import { HearthStrataClient } from "../services/strata-client.js";

function etagOf(buf: Buffer): string {
  return `"${createHash("sha256").update(buf).digest("hex").slice(0, 16)}"`;
}

async function readBody(req: IncomingMessage): Promise<Buffer> {
  const chunks: Buffer[] = [];
  for await (const c of req) chunks.push(Buffer.isBuffer(c) ? c : Buffer.from(c));
  return Buffer.concat(chunks);
}

function cookiesOf(res: { cookies: { name: string; value: string }[] }) {
  return Object.fromEntries(res.cookies.map((c) => [c.name, c.value]));
}

describe("sandbox Home Files proxy API (H043)", () => {
  const stamp = Date.now();
  const ownerEmail = `home-owner-${stamp}@example.com`;
  const otherEmail = `home-other-${stamp}@example.com`;
  const password = "correct horse battery";

  const files = new Map<string, Buffer>([["src/index.ts", Buffer.from("export const v = 1;\n")]]);
  let fakeStrata: ReturnType<typeof createServer>;
  let app: FastifyInstance;
  let prisma: PrismaClient;
  let redis: Redis;
  let ownerCookies: Record<string, string> = {};
  let otherCookies: Record<string, string> = {};
  let sandboxId = "";

  beforeAll(async () => {
    fakeStrata = createServer(async (req, res: ServerResponse) => {
      const url = new URL(req.url ?? "/", "http://127.0.0.1");
      if (url.pathname === "/v1/sandboxes/st_home_1/home/tree" && req.method === "GET") {
        const entries = [...files.entries()].map(([path, buf]) => ({
          path,
          type: "file",
          size: buf.length,
          etag: etagOf(buf),
        }));
        const body = JSON.stringify({ entries, next_cursor: "" });
        res.writeHead(200, { "Content-Type": "application/json" });
        res.end(body);
        return;
      }
      const m = /^\/v1\/sandboxes\/st_home_1\/home\/files\/(.+)$/.exec(url.pathname);
      if (m) {
        const rel = m[1]!.split("/").map((s) => decodeURIComponent(s)).join("/");
        if (req.method === "GET") {
          const buf = files.get(rel);
          if (!buf) {
            res.writeHead(404);
            res.end();
            return;
          }
          res.writeHead(200, { "Content-Type": "application/octet-stream", ETag: etagOf(buf) });
          res.end(buf);
          return;
        }
        if (req.method === "PUT") {
          const existing = files.get(rel);
          const ifMatch = req.headers["if-match"];
          if (existing && ifMatch && ifMatch !== etagOf(existing)) {
            res.writeHead(412, { "Content-Type": "application/json", ETag: etagOf(existing) });
            res.end(JSON.stringify({ code: "etag_mismatch", etag: etagOf(existing) }));
            return;
          }
          const data = await readBody(req);
          files.set(rel, data);
          res.writeHead(200, { ETag: etagOf(data) });
          res.end();
          return;
        }
        if (req.method === "DELETE") {
          files.delete(rel);
          res.writeHead(204);
          res.end();
          return;
        }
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
      payload: { email: ownerEmail, password, displayName: "Home Owner" },
    });
    ownerCookies = cookiesOf(r1);
    const ownerId = (r1.json().user as { id: string }).id;

    const r2 = await app.inject({
      method: "POST",
      url: "/api/v1/auth/register",
      payload: { email: otherEmail, password, displayName: "Home Other" },
    });
    otherCookies = cookiesOf(r2);

    const rec = await prisma.sandboxRecord.create({
      data: {
        ownerId,
        strataSandboxId: "st_home_1",
        name: "idebox",
        username: "homeowner",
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

  it("supports tree, read, write, optimistic 409 conflict, traversal 400, delete, and cross-tenant 404", async () => {
    // Tree
    const tree = await app.inject({
      method: "GET",
      url: `/api/v1/sandboxes/${sandboxId}/home/tree`,
      cookies: ownerCookies,
    });
    expect(tree.statusCode).toBe(200);
    expect((tree.json() as { entries: Array<{ path: string }> }).entries[0]?.path).toBe("src/index.ts");

    // Read
    const read = await app.inject({
      method: "GET",
      url: `/api/v1/sandboxes/${sandboxId}/home/files?path=src/index.ts`,
      cookies: ownerCookies,
    });
    expect(read.statusCode).toBe(200);
    const { content, etag } = read.json() as { content: string; etag: string };
    expect(content).toBe("export const v = 1;\n");

    // Write with matching ETag
    const save = await app.inject({
      method: "PUT",
      url: `/api/v1/sandboxes/${sandboxId}/home/files`,
      cookies: ownerCookies,
      headers: { [CSRF_HEADER]: ownerCookies[CSRF_COOKIE]! },
      payload: { path: "src/index.ts", content: "export const v = 2;\n", expectedEtag: etag },
    });
    expect(save.statusCode).toBe(200);

    // Stale ETag -> 409 home_file_conflict
    const conflict = await app.inject({
      method: "PUT",
      url: `/api/v1/sandboxes/${sandboxId}/home/files`,
      cookies: ownerCookies,
      headers: { [CSRF_HEADER]: ownerCookies[CSRF_COOKIE]! },
      payload: { path: "src/index.ts", content: "export const v = 3;\n", expectedEtag: etag },
    });
    expect(conflict.statusCode).toBe(409);
    expect((conflict.json() as { error: { code: string } }).error.code).toBe("home_file_conflict");

    // Path traversal -> 400
    expect(
      (
        await app.inject({
          method: "GET",
          url: `/api/v1/sandboxes/${sandboxId}/home/files?path=../etc/passwd`,
          cookies: ownerCookies,
        })
      ).statusCode,
    ).toBe(400);

    // Cross-tenant -> 404
    expect(
      (
        await app.inject({
          method: "GET",
          url: `/api/v1/sandboxes/${sandboxId}/home/tree`,
          cookies: otherCookies,
        })
      ).statusCode,
    ).toBe(404);

    // Delete
    const del = await app.inject({
      method: "DELETE",
      url: `/api/v1/sandboxes/${sandboxId}/home/files?path=src/index.ts`,
      cookies: ownerCookies,
      headers: { [CSRF_HEADER]: ownerCookies[CSRF_COOKIE]! },
    });
    expect(del.statusCode).toBe(204);
  });
});
