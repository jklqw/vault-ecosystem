import { randomBytes, randomUUID } from "node:crypto";
import { createServer, type Server } from "node:http";
import type { FastifyInstance } from "fastify";
import { PrismaClient } from "@prisma/client";
import { Redis } from "ioredis";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { buildApp } from "../app.js";
import { loadEnv } from "../config/env.js";
import { CSRF_HEADER } from "../plugins/csrf.js";
import { HearthStrataClient } from "../services/strata-client.js";
import type { KeyDerivationProvider } from "../services/key-provider.js";
import { computeHookSignature } from "./strata-hooks.js";

const CONTRACT_TOKEN = "h6-sec-contract-canary-token-9911";
const DRIVE_TOKEN = "h6-sec-drive-canary-token-8822";
const HOOK_SECRET = "h6-sec-hook-canary-secret-773344";
const DERIVED_KEY_CANARY = Buffer.alloc(32, 0xab).toString("base64");

function sshString(bytes: Buffer): Buffer {
  const len = Buffer.alloc(4);
  len.writeUInt32BE(bytes.length, 0);
  return Buffer.concat([len, bytes]);
}

function makeEd25519Key(comment = "owner@hearth"): string {
  const wire = Buffer.concat([sshString(Buffer.from("ssh-ed25519")), sshString(randomBytes(32))]);
  return `ssh-ed25519 ${wire.toString("base64")} ${comment}`;
}

function parseCookies(setCookie: string | string[] | undefined): Record<string, string> {
  const out: Record<string, string> = {};
  const list = Array.isArray(setCookie) ? setCookie : setCookie ? [setCookie] : [];
  for (const line of list) {
    const first = line.split(";")[0] ?? "";
    const eq = first.indexOf("=");
    if (eq > 0) {
      out[first.slice(0, eq).trim()] = first.slice(eq + 1).trim();
    }
  }
  return out;
}

describe("Phase H6 final consolidated security verification suite (H055)", () => {
  let prisma: PrismaClient;
  let redisA: Redis;
  let redisB: Redis;
  let strataServer: Server;
  let appA: FastifyInstance;
  let appB: FastifyInstance;
  let userAId = "";
  let userBId = "";
  let userCId = "";
  let sandboxAId = "";
  let sshKeyAId = "";
  let suspendedIncidentAId = "";

  async function register(app: FastifyInstance, prefix: string) {
    const email = `${prefix}-${randomUUID().slice(0, 8)}@hearth.test`;
    const res = await app.inject({
      method: "POST",
      url: "/api/v1/auth/register",
      payload: { email, password: "Str0ng!Password123", displayName: prefix },
    });
    expect(res.statusCode).toBe(201);
    const rawCookies = res.headers["set-cookie"];
    const cookies = parseCookies(rawCookies);
    const body = res.json() as { user: { id: string } };
    return {
      userId: body.user.id,
      rawCookies: Array.isArray(rawCookies) ? rawCookies : rawCookies ? [rawCookies] : [],
      cookieHeader: `webide_session=${cookies.webide_session}; webide_csrf=${cookies.webide_csrf}`,
      csrf: cookies.webide_csrf!,
      headers: {
        cookie: `webide_session=${cookies.webide_session}; webide_csrf=${cookies.webide_csrf}`,
        [CSRF_HEADER]: cookies.webide_csrf!,
      },
    };
  }

  beforeAll(async () => {
    strataServer = createServer((req, res) => {
      const url = new URL(req.url ?? "/", "http://127.0.0.1");
      res.setHeader("Content-Type", "application/json");
      if (url.pathname === "/healthz" || url.pathname === "/readyz") {
        res.end(JSON.stringify({ status: "ok" }));
        return;
      }
      if (url.pathname === "/v1/sandboxes" && req.method === "POST") {
        res.statusCode = 201;
        res.end(
          JSON.stringify({
            id: "st-h6-sec-1",
            owner_id: userAId,
            name: "alpha-box",
            username: "alpha",
            image: "ubuntu:24.04",
            state: "running",
            created_at: new Date().toISOString(),
          }),
        );
        return;
      }
      if (url.pathname.endsWith("/ports")) {
        res.end(JSON.stringify({ ports: [{ port: 3000, proto: "tcp", process: "node" }] }));
        return;
      }
      if (url.pathname.endsWith("/checkpoints")) {
        res.end(JSON.stringify({ checkpoints: [] }));
        return;
      }
      if (url.pathname.endsWith("/diff")) {
        res.end(JSON.stringify({ added: [], modified: [], deleted: [] }));
        return;
      }
      res.end(JSON.stringify({ ok: true }));
    });
    await new Promise<void>((resolve) => strataServer.listen(0, "127.0.0.1", resolve));
    const strataPort = (strataServer.address() as { port: number }).port;
    const strataUrl = `http://127.0.0.1:${strataPort}`;

    const env = loadEnv({
      ...process.env,
      STRATA_BASE_URL: strataUrl,
      STRATA_CONTRACT_TOKEN: CONTRACT_TOKEN,
      STRATA_HOOK_SECRET: HOOK_SECRET,
      DRIVE_API_URL: strataUrl,
      DRIVE_SERVICE_TOKEN: DRIVE_TOKEN,
    });

    prisma = new PrismaClient();
    redisA = new Redis(env.REDIS_URL);
    redisB = new Redis(env.REDIS_URL);

    const keyProvider: KeyDerivationProvider = {
      async deriveKey(req) {
        return {
          key_id: "h6-sec-key-1",
          key_version: req.keyVersion ?? 1,
          key: DERIVED_KEY_CANARY,
        };
      },
    };

    const strata = new HearthStrataClient({ baseUrl: strataUrl, timeoutMs: 5_000 });
    const hookHandler = {
      onPreStart: async () => {},
      onPostStop: async () => {},
    };

    appA = await buildApp({
      env,
      prisma,
      redis: redisA,
      strata,
      keyProvider,
      strataHookHandler: hookHandler,
      hearthMutationRateLimit: { max: 50, windowMs: 60_000 },
    });
    appB = await buildApp({
      env,
      prisma,
      redis: redisB,
      strata,
      keyProvider,
      strataHookHandler: hookHandler,
      hearthMutationRateLimit: { max: 3, windowMs: 60_000 },
    });
  });

  afterAll(async () => {
    const ids = [userAId, userBId, userCId].filter(Boolean);
    if (ids.length > 0) {
      await prisma.auditEvent.deleteMany({ where: { userId: { in: ids } } });
      await prisma.abuseIncident.deleteMany({ where: { userId: { in: ids } } });
      await prisma.sshPublicKey.deleteMany({ where: { userId: { in: ids } } });
      await prisma.sandboxRecord.deleteMany({ where: { ownerId: { in: ids } } });
      await prisma.user.deleteMany({ where: { id: { in: ids } } });
    }
    await appA.close();
    await appB.close();
    await new Promise<void>((resolve) => strataServer.close(() => resolve()));
    await prisma.$disconnect();
    redisA.disconnect();
    redisB.disconnect();
  });

  it("enforces cross-tenant isolation, privilege boundaries, replay/signature guards, CSRF, rate limits, and redaction", async () => {
    const userA = await register(appA, "h6-a");
    const userB = await register(appA, "h6-b");
    const userC = await register(appB, "h6-c");
    userAId = userA.userId;
    userBId = userB.userId;
    userCId = userC.userId;

    // 1. Cookie isolation & preview CORS denial
    for (const line of userA.rawCookies) {
      expect(line.toLowerCase()).not.toContain("domain=");
      expect(line.toLowerCase()).toContain("httponly");
    }
    const csrfCookie = userA.rawCookies.find((c) => c.startsWith("webide_csrf=")) ?? "";
    expect(csrfCookie.toLowerCase()).toContain("samesite=strict");
    const previewCors = await appA.inject({
      method: "GET",
      url: "/api/v1/health",
      headers: { origin: "https://p3000-alpha.preview.localhost" },
    });
    expect(previewCors.headers["access-control-allow-origin"]).toBeUndefined();

    // Seed User A resources (sandbox, port route, SSH key, suspended abuse incident)
    const sbxRow = await prisma.sandboxRecord.create({
      data: {
        ownerId: userAId,
        strataSandboxId: `st-h6-${randomUUID().slice(0, 8)}`,
        name: "alpha-box",
        username: "alpha",
        image: "ubuntu:24.04",
        toolchainsJson: ["node-lts"],
        state: "running",
        keepAlive: false,
      },
    });
    sandboxAId = sbxRow.id;

    const portRes = await appA.inject({
      method: "POST",
      url: `/api/v1/sandboxes/${sandboxAId}/ports`,
      headers: userA.headers,
      payload: { port: 3000, isPublic: false },
    });
    expect(portRes.statusCode).toBe(201);

    // Reject privileged/system port 22
    const badPort = await appA.inject({
      method: "POST",
      url: `/api/v1/sandboxes/${sandboxAId}/ports`,
      headers: userA.headers,
      payload: { port: 22 },
    });
    expect(badPort.statusCode).toBe(400);

    // Reject path traversal in home/files
    const traversal = await appA.inject({
      method: "GET",
      url: `/api/v1/sandboxes/${sandboxAId}/home/files?path=../../etc/passwd`,
      headers: userA.headers,
    });
    expect(traversal.statusCode).toBe(400);

    const keyRes = await appA.inject({
      method: "POST",
      url: "/api/v1/ssh-keys",
      headers: userA.headers,
      payload: { name: "alpha-laptop", publicKey: makeEd25519Key("alpha@hearth") },
    });
    expect(keyRes.statusCode).toBe(201);
    sshKeyAId = (keyRes.json() as { id: string }).id;

    const inc = await prisma.abuseIncident.create({
      data: {
        userId: userAId,
        sandboxId: sandboxAId,
        signal: "crypto_mining",
        evidenceJson: { proc: "miner" },
        throttled: true,
        status: "suspended",
      },
    });
    suspendedIncidentAId = inc.id;

    // 2. Cross-tenant isolation: User B gets 404 across every User A resource
    const crossTenantChecks: Array<{
      method: "GET" | "POST" | "PUT" | "PATCH" | "DELETE";
      url: string;
      payload?: Record<string, unknown>;
    }> = [
      { method: "GET", url: `/api/v1/sandboxes/${sandboxAId}` },
      { method: "PATCH", url: `/api/v1/sandboxes/${sandboxAId}`, payload: { keepAlive: true } },
      { method: "POST", url: `/api/v1/sandboxes/${sandboxAId}/wake` },
      { method: "DELETE", url: `/api/v1/sandboxes/${sandboxAId}` },
      { method: "GET", url: `/api/v1/sandboxes/${sandboxAId}/checkpoints` },
      { method: "POST", url: `/api/v1/sandboxes/${sandboxAId}/checkpoints`, payload: {} },
      { method: "POST", url: `/api/v1/sandboxes/${sandboxAId}/checkpoints/cp1/restore` },
      { method: "DELETE", url: `/api/v1/sandboxes/${sandboxAId}/checkpoints/cp1` },
      { method: "POST", url: `/api/v1/sandboxes/${sandboxAId}/clone`, payload: { name: "stolen" } },
      { method: "GET", url: `/api/v1/sandboxes/${sandboxAId}/diff` },
      { method: "GET", url: `/api/v1/sandboxes/${sandboxAId}/ports` },
      { method: "POST", url: `/api/v1/sandboxes/${sandboxAId}/ports`, payload: { port: 8080 } },
      { method: "PATCH", url: `/api/v1/sandboxes/${sandboxAId}/ports/3000`, payload: { isPublic: true } },
      { method: "DELETE", url: `/api/v1/sandboxes/${sandboxAId}/ports/3000` },
      { method: "DELETE", url: `/api/v1/ssh-keys/${sshKeyAId}` },
      { method: "GET", url: `/api/v1/sandboxes/${sandboxAId}/home/files?path=app.ts` },
      { method: "PUT", url: `/api/v1/sandboxes/${sandboxAId}/home/files`, payload: { path: "app.ts", content: "pwn" } },
      { method: "DELETE", url: `/api/v1/sandboxes/${sandboxAId}/home/files?path=app.ts` },
      { method: "POST", url: `/api/v1/sandboxes/${sandboxAId}/exec`, payload: { cmd: ["id"] } },
      { method: "POST", url: `/api/v1/sandboxes/${sandboxAId}/terminals`, payload: {} },
      { method: "POST", url: `/api/v1/abuse/incidents/${suspendedIncidentAId}/resolve` },
    ];

    for (const check of crossTenantChecks) {
      const res = await appA.inject({
        method: check.method,
        url: check.url,
        headers: userB.headers,
        ...(check.payload !== undefined ? { payload: check.payload } : {}),
      });
      expect(res.statusCode, `${check.method} ${check.url}`).toBe(404);
    }

    const listKeysB = await appA.inject({ method: "GET", url: "/api/v1/ssh-keys", headers: userB.headers });
    expect(listKeysB.statusCode).toBe(200);
    expect(listKeysB.json().keys).toEqual([]);

    const listIncB = await appA.inject({ method: "GET", url: "/api/v1/abuse/incidents", headers: userB.headers });
    expect(listIncB.statusCode).toBe(200);
    expect(listIncB.json().incidents).toEqual([]);

    // 3. Privilege escalation denial
    const selfResolveSuspended = await appA.inject({
      method: "POST",
      url: `/api/v1/abuse/incidents/${suspendedIncidentAId}/resolve`,
      headers: userA.headers,
    });
    expect(selfResolveSuspended.statusCode).toBe(403);
    expect(selfResolveSuspended.json().error.code).toBe("ADMIN_REVIEW_REQUIRED");

    const blobsWithCookie = await appA.inject({
      method: "GET",
      url: "/v1/blobs:usage",
      headers: { cookie: userA.cookieHeader, "x-strata-owner": userAId },
    });
    expect(blobsWithCookie.statusCode).toBe(401);

    const keysWithCookie = await appA.inject({
      method: "POST",
      url: "/v1/keys:derive",
      headers: userA.headers,
      payload: { owner_id: userAId, purpose: "owner", key_version: 1 },
    });
    expect(keysWithCookie.statusCode).toBe(401);

    const hooksWithCookie = await appA.inject({
      method: "POST",
      url: "/internal/strata/hooks",
      headers: userA.headers,
      payload: { event: "pre_start" },
    });
    expect(hooksWithCookie.statusCode).toBe(401);

    // 4. Replay, tamper & stale timestamp protection via shared live Redis
    const nowTs = Math.floor(Date.now() / 1000);
    const dlvId = `dlv-h6-sec-${randomUUID()}`;
    const rawHook = JSON.stringify({
      event: "pre_start",
      sandbox_id: sbxRow.strataSandboxId,
      owner_id: userAId,
      name: "alpha-box",
      username: "alpha",
      attempt: 1,
      delivery_id: dlvId,
      ts: nowTs,
    });
    const hookSig = computeHookSignature(HOOK_SECRET, String(nowTs), Buffer.from(rawHook, "utf8"));
    const hookHeaders = {
      "Content-Type": "application/json",
      "X-Strata-Timestamp": String(nowTs),
      "X-Strata-Signature": hookSig,
      "X-Strata-Event": "pre_start",
      "X-Strata-Delivery-ID": dlvId,
    };

    const firstHook = await appA.inject({
      method: "POST",
      url: "/internal/strata/hooks",
      headers: hookHeaders,
      payload: rawHook,
    });
    expect(firstHook.statusCode).toBe(200);

    const replayHook = await appB.inject({
      method: "POST",
      url: "/internal/strata/hooks",
      headers: hookHeaders,
      payload: rawHook,
    });
    expect(replayHook.statusCode).toBe(409);
    expect(replayHook.json().code).toBe("duplicate_delivery");

    const tamperedHook = await appA.inject({
      method: "POST",
      url: "/internal/strata/hooks",
      headers: hookHeaders,
      payload: rawHook.replace("alpha-box", "tampered!"),
    });
    expect(tamperedHook.statusCode).toBe(401);

    const staleTs = nowTs - 600;
    const staleRaw = JSON.stringify({
      event: "pre_start",
      sandbox_id: sbxRow.strataSandboxId,
      owner_id: userAId,
      name: "alpha-box",
      username: "alpha",
      attempt: 1,
      delivery_id: `dlv-stale-${randomUUID()}`,
      ts: staleTs,
    });
    const staleSig = computeHookSignature(HOOK_SECRET, String(staleTs), Buffer.from(staleRaw, "utf8"));
    const staleHook = await appA.inject({
      method: "POST",
      url: "/internal/strata/hooks",
      headers: {
        "Content-Type": "application/json",
        "X-Strata-Timestamp": String(staleTs),
        "X-Strata-Signature": staleSig,
      },
      payload: staleRaw,
    });
    expect(staleHook.statusCode).toBe(401);

    // 5. CSRF enforcement & burst rate limiting (429) on appB (max=3)
    const noCsrf = await appB.inject({
      method: "POST",
      url: "/api/v1/sandboxes",
      headers: { cookie: userC.cookieHeader },
      payload: { name: "no-csrf" },
    });
    expect(noCsrf.statusCode).toBe(403);
    expect(noCsrf.json().error.code).toBe("CSRF_INVALID");

    for (let i = 0; i < 3; i++) {
      const r = await appB.inject({
        method: "POST",
        url: `/api/v1/quota/alerts/none-${i}/ack`,
        headers: userC.headers,
      });
      expect(r.statusCode).toBe(404);
    }
    const burst = await appB.inject({
      method: "POST",
      url: "/api/v1/quota/alerts/none-over/ack",
      headers: userC.headers,
    });
    expect(burst.statusCode).toBe(429);
    expect(burst.json().error.code).toBe("RATE_LIMITED");
    expect(Number(burst.headers["retry-after"])).toBeGreaterThanOrEqual(1);

    // 6. Redaction check across serialized errors & AuditEvent records
    const combinedResponses = [
      blobsWithCookie.body,
      keysWithCookie.body,
      hooksWithCookie.body,
      tamperedHook.body,
      staleHook.body,
    ].join("\n");
    const auditRows = await prisma.auditEvent.findMany({
      where: { userId: { in: [userAId, userBId, userCId] } },
    });
    const serializedAudit = JSON.stringify(auditRows);
    for (const secret of [CONTRACT_TOKEN, DRIVE_TOKEN, HOOK_SECRET, DERIVED_KEY_CANARY]) {
      expect(combinedResponses).not.toContain(secret);
      expect(serializedAudit).not.toContain(secret);
    }
  }, 15_000);
});
