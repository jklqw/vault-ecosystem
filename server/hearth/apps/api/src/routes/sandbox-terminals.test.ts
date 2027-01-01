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

function sendJson(res: ServerResponse, status: number, body: unknown) {
  const payload = Buffer.from(JSON.stringify(body));
  res.writeHead(status, {
    "Content-Type": "application/json",
    "Content-Length": String(payload.length),
  });
  res.end(payload);
}

function startFakeStrataPtyServer(token: string) {
  let state = "cold";
  let hydrateCalls = 0;
  let startCalls = 0;
  const receivedFrames: Array<Record<string, unknown>> = [];
  let lastAuthHeader: string | undefined;
  let lastUrl = "";

  const server = createServer((req: IncomingMessage, res: ServerResponse) => {
    const url = new URL(req.url ?? "/", "http://127.0.0.1");
    if (url.pathname.endsWith(":hydrate") && req.method === "POST") {
      hydrateCalls += 1;
      state = "stopped";
      sendJson(res, 200, { id: "st_term_1", owner_id: "u", name: "dev", state });
      return;
    }
    if (url.pathname.endsWith(":start") && req.method === "POST") {
      startCalls += 1;
      state = "running";
      sendJson(res, 200, { id: "st_term_1", owner_id: "u", name: "dev", state });
      return;
    }
    if (url.pathname === "/v1/sandboxes/st_term_1" && req.method === "GET") {
      sendJson(res, 200, { id: "st_term_1", owner_id: "u", name: "dev", state });
      return;
    }
    sendJson(res, 404, { code: "not_found", message: url.pathname });
  });

  const wss = new WebSocketServer({ noServer: true });
  server.on("upgrade", (req, socket, head) => {
    lastAuthHeader = req.headers.authorization;
    lastUrl = req.url ?? "";
    if (req.headers.authorization !== `Bearer ${token}`) {
      socket.write("HTTP/1.1 401 Unauthorized\r\n\r\n");
      socket.destroy();
      return;
    }
    wss.handleUpgrade(req, socket, head, (ws) => {
      wss.emit("connection", ws, req);
    });
  });

  wss.on("connection", (ws) => {
    ws.send(
      JSON.stringify({
        type: "ready",
        session_id: "pty-1",
        cols: 120,
        rows: 30,
        reattached: false,
        ts: new Date().toISOString(),
      }),
    );
    ws.on("message", (raw: Buffer | string) => {
      const frame = JSON.parse(String(raw)) as Record<string, unknown>;
      receivedFrames.push(frame);
      if (frame.type === "data" && typeof frame.data === "string") {
        const text = Buffer.from(frame.data, "base64").toString("utf8");
        ws.send(
          JSON.stringify({
            type: "data",
            data: Buffer.from(`echo:${text}`, "utf8").toString("base64"),
            ts: new Date().toISOString(),
          }),
        );
      } else if (frame.type === "ping") {
        ws.send(JSON.stringify({ type: "pong", ts: new Date().toISOString() }));
      }
    });
  });

  return new Promise<{
    baseUrl: string;
    getCounts: () => { hydrateCalls: number; startCalls: number };
    getReceivedFrames: () => Array<Record<string, unknown>>;
    getLastAuthHeader: () => string | undefined;
    getLastUrl: () => string;
    close: () => Promise<void>;
  }>((resolve) => {
    server.listen(0, "127.0.0.1", () => {
      const addr = server.address() as AddressInfo;
      resolve({
        baseUrl: `http://127.0.0.1:${addr.port}`,
        getCounts: () => ({ hydrateCalls, startCalls }),
        getReceivedFrames: () => receivedFrames,
        getLastAuthHeader: () => lastAuthHeader,
        getLastUrl: () => lastUrl,
        close: () =>
          new Promise<void>((done) => {
            wss.close(() => server.close(() => done()));
          }),
      });
    });
  });
}

function cookiesOf(res: { cookies: { name: string; value: string }[] }) {
  return Object.fromEntries(res.cookies.map((c) => [c.name, c.value]));
}

describe("sandbox terminal wake-on-use WebSocket proxy (H033)", () => {
  const stamp = Date.now();
  const ownerEmail = `term-owner-${stamp}@example.com`;
  const otherEmail = `term-other-${stamp}@example.com`;
  const password = "correct horse battery";
  const strataToken = "strata-pty-secret-token";

  let app: FastifyInstance;
  let apiUrl = "";
  let prisma: PrismaClient;
  let redis: Redis;
  let fakeStrata: Awaited<ReturnType<typeof startFakeStrataPtyServer>>;
  let ownerCookies: Record<string, string> = {};
  let otherCookies: Record<string, string> = {};
  let sandboxId = "";

  beforeAll(async () => {
    fakeStrata = await startFakeStrataPtyServer(strataToken);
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
    const strata = new HearthStrataClient({
      baseUrl: fakeStrata.baseUrl,
      token: strataToken,
    });
    app = await buildApp({ env, prisma, redis, strata });
    apiUrl = await app.listen({ port: 0, host: "127.0.0.1" });

    const r1 = await app.inject({
      method: "POST",
      url: "/api/v1/auth/register",
      payload: { email: ownerEmail, password, displayName: "Term Owner" },
    });
    expect(r1.statusCode).toBe(201);
    ownerCookies = cookiesOf(r1);
    const ownerUser = r1.json().user as { id: string };

    const r2 = await app.inject({
      method: "POST",
      url: "/api/v1/auth/register",
      payload: { email: otherEmail, password, displayName: "Term Other" },
    });
    expect(r2.statusCode).toBe(201);
    otherCookies = cookiesOf(r2);

    const rec = await prisma.sandboxRecord.create({
      data: {
        ownerId: ownerUser.id,
        strataSandboxId: "st_term_1",
        name: "dev",
        username: "termowner",
        image: "ubuntu:24.04",
        state: "cold",
      },
    });
    sandboxId = rec.id;
  });

  afterAll(async () => {
    await prisma.user.deleteMany({ where: { emailNorm: { in: [ownerEmail, otherEmail] } } });
    await app.close();
    await fakeStrata.close();
    await prisma.$disconnect();
    await redis.quit();
  });

  it("wakes cold sandbox, issues single-use ticket, proxies I/O + resize, and rejects replay & cross-tenant access", async () => {
    // Cross-tenant ticket request -> 404
    const cross = await app.inject({
      method: "POST",
      url: `/api/v1/sandboxes/${sandboxId}/terminals`,
      cookies: otherCookies,
      headers: { [CSRF_HEADER]: otherCookies[CSRF_COOKIE]! },
      payload: { cols: 100, rows: 30 },
    });
    expect(cross.statusCode).toBe(404);

    // Owner wakes cold sandbox & gets single-use 30s ticket
    const issue = await app.inject({
      method: "POST",
      url: `/api/v1/sandboxes/${sandboxId}/terminals`,
      cookies: ownerCookies,
      headers: { [CSRF_HEADER]: ownerCookies[CSRF_COOKIE]! },
      payload: { cols: 100, rows: 30 },
    });
    expect(issue.statusCode).toBe(201);
    const issued = issue.json() as {
      terminalId: string;
      ticket: string;
      expiresInSeconds: number;
      sandboxState: string;
    };
    expect(issued.expiresInSeconds).toBe(30);
    expect(issued.sandboxState).toBe("running");
    expect(fakeStrata.getCounts()).toEqual({ hydrateCalls: 1, startCalls: 1 });

    // Unauthenticated WS attempt without session cookie -> closed 4401 (ticket NOT consumed)
    const wsBase = apiUrl.replace(/^http/, "ws");
    const unauthCode = await new Promise<number>((resolve) => {
      const ws = new WebSocket(
        `${wsBase}/api/v1/sandboxes/${sandboxId}/terminals/stream?ticket=${issued.ticket}`,
      );
      ws.on("close", (code: number) => resolve(code));
    });
    expect(unauthCode).toBe(4401);

    // Legitimate WS connection with owner session cookie + single-use ticket
    const cookieHeader = `${SESSION_COOKIE}=${ownerCookies[SESSION_COOKIE]!}`;
    const messages: Array<Record<string, unknown>> = [];
    const client = new WebSocket(
      `${wsBase}/api/v1/sandboxes/${sandboxId}/terminals/stream?ticket=${issued.ticket}`,
      { headers: { Cookie: cookieHeader } },
    );

    await new Promise<void>((resolve, reject) => {
      client.on("open", () => {
        client.send(JSON.stringify({ type: "resize", cols: 120, rows: 40 }));
        client.send(JSON.stringify({ type: "input", data: "pwd\n" }));
        client.send(JSON.stringify({ type: "ping" }));
      });
      client.on("message", (raw: Buffer | string) => {
        messages.push(JSON.parse(String(raw)) as Record<string, unknown>);
        if (messages.length >= 2) resolve();
      });
      client.on("error", reject);
      setTimeout(() => reject(new Error("WS timed out")), 4_000);
    });

    expect(messages).toContainEqual({ type: "data", data: "echo:pwd\n" });
    expect(messages).toContainEqual({ type: "pong" });
    expect(fakeStrata.getLastAuthHeader()).toBe(`Bearer ${strataToken}`);
    expect(fakeStrata.getLastUrl()).toContain("/v1/sandboxes/st_term_1/terminal?");
    expect(fakeStrata.getLastUrl()).toContain("cols=100");
    expect(fakeStrata.getLastUrl()).toContain("rows=30");
    expect(fakeStrata.getReceivedFrames()).toContainEqual({ type: "resize", cols: 120, rows: 40 });
    client.close();

    // Replay of already-consumed single-use ticket -> rejected 4401
    const replayCode = await new Promise<number>((resolve) => {
      const ws = new WebSocket(
        `${wsBase}/api/v1/sandboxes/${sandboxId}/terminals/stream?ticket=${issued.ticket}`,
        { headers: { Cookie: cookieHeader } },
      );
      ws.on("close", (code: number) => resolve(code));
    });
    expect(replayCode).toBe(4401);
  });
});
