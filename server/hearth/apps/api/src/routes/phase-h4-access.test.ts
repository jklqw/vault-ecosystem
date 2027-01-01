import { randomBytes } from "node:crypto";
import { createServer, type IncomingMessage, type ServerResponse } from "node:http";
import type { AddressInfo } from "node:net";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { Redis } from "ioredis";
import WebSocket, { WebSocketServer } from "ws";
import type { FastifyInstance } from "fastify";
import { createPrismaClient, type PrismaClient } from "@ide/database";
import { buildApp } from "../app.js";
import { loadEnv } from "../config/env.js";
import { CSRF_COOKIE, CSRF_HEADER } from "../plugins/csrf.js";
import { SESSION_COOKIE } from "../services/sessions.js";
import { HearthStrataClient } from "../services/strata-client.js";

function sshString(bytes: Buffer): Buffer {
  const len = Buffer.alloc(4);
  len.writeUInt32BE(bytes.length, 0);
  return Buffer.concat([len, bytes]);
}

function sendJson(res: ServerResponse, status: number, body: unknown) {
  const payload = Buffer.from(JSON.stringify(body));
  res.writeHead(status, {
    "Content-Type": "application/json",
    "Content-Length": String(payload.length),
  });
  res.end(payload);
}

function cookiesOf(res: { cookies: { name: string; value: string }[] }) {
  return Object.fromEntries(res.cookies.map((c) => [c.name, c.value]));
}

describe("Phase H4 access control-plane E2E (H040)", () => {
  const stamp = Date.now();
  const ownerEmail = `h4-owner-${stamp}@example.com`;
  const otherEmail = `h4-other-${stamp}@example.com`;
  const password = "correct horse battery";
  const strataToken = "h4-strata-token";

  let fakeStrataState = "cold";
  let fakeStrataServer: ReturnType<typeof createServer>;
  let fakeWss: WebSocketServer;
  let app: FastifyInstance;
  let apiUrl = "";
  let prisma: PrismaClient;
  let redis: Redis;
  let ownerCookies: Record<string, string> = {};
  let otherCookies: Record<string, string> = {};
  let sandboxId = "";

  beforeAll(async () => {
    fakeStrataServer = createServer((req: IncomingMessage, res: ServerResponse) => {
      const url = new URL(req.url ?? "/", "http://127.0.0.1");
      if (url.pathname === "/v1/sandboxes/st_h4_1:hydrate" && req.method === "POST") {
        fakeStrataState = "stopped";
        sendJson(res, 200, { id: "st_h4_1", owner_id: "u", name: "app", state: fakeStrataState });
        return;
      }
      if (url.pathname === "/v1/sandboxes/st_h4_1:start" && req.method === "POST") {
        fakeStrataState = "running";
        sendJson(res, 200, { id: "st_h4_1", owner_id: "u", name: "app", state: fakeStrataState });
        return;
      }
      if (url.pathname === "/v1/sandboxes/st_h4_1" && req.method === "GET") {
        sendJson(res, 200, { id: "st_h4_1", owner_id: "u", name: "app", state: fakeStrataState });
        return;
      }
      if (url.pathname === "/v1/sandboxes/st_h4_1/ports" && req.method === "GET") {
        sendJson(res, 200, {
          sandbox_id: "st_h4_1",
          ports: [{ port: 3000, protocol: "tcp", address: "0.0.0.0", state: "LISTEN" }],
        });
        return;
      }
      sendJson(res, 404, { code: "not_found", message: url.pathname });
    });

    fakeWss = new WebSocketServer({ noServer: true });
    fakeStrataServer.on("upgrade", (req, socket, head) => {
      if (req.headers.authorization !== `Bearer ${strataToken}`) {
        socket.write("HTTP/1.1 401 Unauthorized\r\n\r\n");
        socket.destroy();
        return;
      }
      fakeWss.handleUpgrade(req, socket, head, (ws) => {
        ws.on("message", (raw: Buffer | string) => {
          const msg = JSON.parse(String(raw)) as { type: string; data?: string };
          if (msg.type === "data" && msg.data) {
            const text = Buffer.from(msg.data, "base64").toString("utf8");
            ws.send(
              JSON.stringify({
                type: "data",
                data: Buffer.from(`ok:${text}`, "utf8").toString("base64"),
                ts: new Date().toISOString(),
              }),
            );
          }
        });
      });
    });

    const strataUrl = await new Promise<string>((resolve) => {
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
    app = await buildApp({
      env,
      prisma,
      redis,
      strata: new HearthStrataClient({ baseUrl: strataUrl, token: strataToken }),
    });
    apiUrl = await app.listen({ port: 0, host: "127.0.0.1" });

    const r1 = await app.inject({
      method: "POST",
      url: "/api/v1/auth/register",
      payload: { email: ownerEmail, password, displayName: "H4 Owner" },
    });
    ownerCookies = cookiesOf(r1);
    const ownerId = (r1.json().user as { id: string }).id;

    const r2 = await app.inject({
      method: "POST",
      url: "/api/v1/auth/register",
      payload: { email: otherEmail, password, displayName: "H4 Other" },
    });
    otherCookies = cookiesOf(r2);

    const rec = await prisma.sandboxRecord.create({
      data: {
        ownerId,
        strataSandboxId: "st_h4_1",
        name: "app",
        username: "h4owner",
        image: "ubuntu:24.04",
        state: "cold",
      },
    });
    sandboxId = rec.id;
  });

  afterAll(async () => {
    await prisma.user.deleteMany({ where: { emailNorm: { in: [ownerEmail, otherEmail] } } });
    await app.close();
    await new Promise<void>((resolve) => fakeWss.close(() => fakeStrataServer.close(() => resolve())));
    await prisma.$disconnect();
    await redis.quit();
  });

  it("completes terminal wake-on-use + SSH key registration + port discovery/toggle in one flow", async () => {
    // 1. Terminal wake-on-use from cold -> single-use ticket -> WS I/O -> replay rejected
    const ticketRes = await app.inject({
      method: "POST",
      url: `/api/v1/sandboxes/${sandboxId}/terminals`,
      cookies: ownerCookies,
      headers: { [CSRF_HEADER]: ownerCookies[CSRF_COOKIE]! },
      payload: { cols: 100, rows: 30 },
    });
    expect(ticketRes.statusCode).toBe(201);
    const { ticket, sandboxState } = ticketRes.json() as { ticket: string; sandboxState: string };
    expect(sandboxState).toBe("running");

    const wsBase = apiUrl.replace(/^http/, "ws");
    const cookieHeader = `${SESSION_COOKIE}=${ownerCookies[SESSION_COOKIE]!}`;
    const reply = await new Promise<string>((resolve, reject) => {
      const ws = new WebSocket(
        `${wsBase}/api/v1/sandboxes/${sandboxId}/terminals/stream?ticket=${ticket}`,
        { headers: { Cookie: cookieHeader } },
      );
      ws.on("open", () => ws.send(JSON.stringify({ type: "input", data: "hi\n" })));
      ws.on("message", (d: Buffer | string) => {
        ws.close();
        resolve(String(d));
      });
      ws.on("error", reject);
    });
    expect(JSON.parse(reply)).toEqual({ type: "data", data: "ok:hi\n" });

    const replayCode = await new Promise<number>((resolve) => {
      const ws = new WebSocket(
        `${wsBase}/api/v1/sandboxes/${sandboxId}/terminals/stream?ticket=${ticket}`,
        { headers: { Cookie: cookieHeader } },
      );
      ws.on("close", (code: number) => resolve(code));
    });
    expect(replayCode).toBe(4401);

    // 2. Register ed25519 SSH key & reject duplicate
    const edWire = Buffer.concat([sshString(Buffer.from("ssh-ed25519")), sshString(randomBytes(32))]);
    const edPub = `ssh-ed25519 ${edWire.toString("base64")} h4@dev`;
    const k1 = await app.inject({
      method: "POST",
      url: "/api/v1/ssh-keys",
      cookies: ownerCookies,
      headers: { [CSRF_HEADER]: ownerCookies[CSRF_COOKIE]! },
      payload: { name: "H4 Key", publicKey: edPub },
    });
    expect(k1.statusCode).toBe(201);
    const kDup = await app.inject({
      method: "POST",
      url: "/api/v1/ssh-keys",
      cookies: ownerCookies,
      headers: { [CSRF_HEADER]: ownerCookies[CSRF_COOKIE]! },
      payload: { name: "H4 Dup", publicKey: edPub },
    });
    expect(kDup.statusCode).toBe(409);

    // 3. Port discovery (private by default) -> create -> explicit public toggle -> cross-tenant 404
    const disc = await app.inject({
      method: "GET",
      url: `/api/v1/sandboxes/${sandboxId}/ports`,
      cookies: ownerCookies,
    });
    expect(disc.statusCode).toBe(200);
    expect((disc.json() as { ports: Array<{ port: number; isPublic: boolean }> }).ports).toMatchObject([
      { port: 3000, isPublic: false },
    ]);

    const createdRoute = await app.inject({
      method: "POST",
      url: `/api/v1/sandboxes/${sandboxId}/ports`,
      cookies: ownerCookies,
      headers: { [CSRF_HEADER]: ownerCookies[CSRF_COOKIE]! },
      payload: { port: 3000 },
    });
    expect(createdRoute.statusCode).toBe(201);
    expect((createdRoute.json() as { route: { isPublic: boolean } }).route.isPublic).toBe(false);

    const toggled = await app.inject({
      method: "PATCH",
      url: `/api/v1/sandboxes/${sandboxId}/ports/3000`,
      cookies: ownerCookies,
      headers: { [CSRF_HEADER]: ownerCookies[CSRF_COOKIE]! },
      payload: { isPublic: true },
    });
    expect(toggled.statusCode).toBe(200);
    expect((toggled.json() as { route: { isPublic: boolean } }).route.isPublic).toBe(true);

    const otherPorts = await app.inject({
      method: "GET",
      url: `/api/v1/sandboxes/${sandboxId}/ports`,
      cookies: otherCookies,
    });
    expect(otherPorts.statusCode).toBe(404);
  });
});
