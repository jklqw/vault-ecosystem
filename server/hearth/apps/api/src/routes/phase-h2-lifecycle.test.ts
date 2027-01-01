import { createHash, randomUUID } from "node:crypto";
import { createServer, type IncomingMessage, type Server, type ServerResponse } from "node:http";
import type { FastifyInstance } from "fastify";
import { PrismaClient } from "@prisma/client";
import { Redis } from "ioredis";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { PLAN_BY_SLUG } from "@ide/contracts";
import { buildApp } from "../app.js";
import { loadEnv } from "../config/env.js";
import { CSRF_HEADER } from "../plugins/csrf.js";
import { reconcileUserQuota } from "../services/quota-ladder.js";
import { HearthStrataClient } from "../services/strata-client.js";
import { computeHookSignature } from "./strata-hooks.js";

const CONTRACT_TOKEN = "h2-e2e-contract-token-9988";
const DRIVE_TOKEN = "h2-e2e-drive-token-7766";
const HOOK_SECRET = "h2-e2e-hook-secret-55443322";

function readRaw(req: IncomingMessage): Promise<Buffer> {
  return new Promise((resolve, reject) => {
    const chunks: Buffer[] = [];
    req.on("data", (c: Buffer) => chunks.push(c));
    req.on("end", () => resolve(Buffer.concat(chunks)));
    req.on("error", reject);
  });
}

describe("Phase H2 end-to-end lifecycle integration (H025)", () => {
  let prisma: PrismaClient;
  let redis: Redis;
  let app: FastifyInstance;
  let strataServer: Server;
  let driveServer: Server;
  let userId = "";

  const strataCounts = { hydrate: 0, start: 0 };
  const strataStates = new Map<string, string>();
  const blobs = new Map<string, Buffer>();
  const hookEvents: string[] = [];
  let seq = 0;

  beforeAll(async () => {
    const env = loadEnv({
      ...process.env,
      NODE_ENV: "test",
      DATABASE_URL: process.env.DATABASE_URL ?? "postgresql://webide:webide@127.0.0.1:5432/webide",
      REDIS_URL: process.env.REDIS_URL ?? "redis://127.0.0.1:6379",
      SESSION_SECRET: process.env.SESSION_SECRET ?? "a".repeat(32),
      RUNNER_SHARED_SECRET: process.env.RUNNER_SHARED_SECRET ?? "b".repeat(32),
      STRATA_CONTRACT_TOKEN: CONTRACT_TOKEN,
      STRATA_HOOK_SECRET: HOOK_SECRET,
      DRIVE_SERVICE_TOKEN: DRIVE_TOKEN,
    });

    prisma = new PrismaClient({ datasources: { db: { url: env.DATABASE_URL } } });
    redis = new Redis(env.REDIS_URL, { maxRetriesPerRequest: 2 });

    // Ensure canonical start plan exists in Postgres.
    await prisma.plan.upsert({
      where: { slug: "start" },
      update: {},
      create: { ...PLAN_BY_SLUG.start },
    });

    // In-process Fake-Strata server.
    strataServer = createServer(async (req: IncomingMessage, res: ServerResponse) => {
      const url = new URL(req.url ?? "/", "http://127.0.0.1");
      const path = url.pathname;
      const method = req.method ?? "GET";

      const send = (status: number, body: unknown) => {
        res.writeHead(status, { "Content-Type": "application/json" });
        res.end(JSON.stringify(body));
      };

      if (method === "POST" && path === "/v1/sandboxes") {
        const body = JSON.parse((await readRaw(req)).toString("utf8")) as Record<string, unknown>;
        seq += 1;
        const id = `sbx_h2_${seq}_${randomUUID().slice(0, 6)}`;
        strataStates.set(id, "stopped");
        send(201, { id, state: "stopped", name: body.name });
        return;
      }

      const actionMatch = /^\/v1\/sandboxes\/([^/:]+):(start|stop|restart|pause|resume|evict|hydrate|clone)$/.exec(path);
      if (method === "POST" && actionMatch) {
        const id = actionMatch[1]!;
        const action = actionMatch[2]!;
        if (action === "hydrate") {
          strataCounts.hydrate += 1;
          await new Promise((r) => setTimeout(r, 40));
          strataStates.set(id, "stopped");
          send(200, { id, state: "stopped" });
          return;
        }
        if (action === "start") {
          strataCounts.start += 1;
          await new Promise((r) => setTimeout(r, 40));
          strataStates.set(id, "running");
          send(200, { id, state: "running" });
          return;
        }
        if (action === "clone") {
          seq += 1;
          const cid = `sbx_clone_${seq}_${randomUUID().slice(0, 6)}`;
          strataStates.set(cid, "stopped");
          send(201, { id: cid, state: "stopped" });
          return;
        }
        const map: Record<string, string> = {
          stop: "stopped",
          restart: "running",
          pause: "paused",
          resume: "running",
          evict: "cold",
        };
        const next = map[action] ?? "stopped";
        strataStates.set(id, next);
        send(200, { id, state: next });
        return;
      }

      const cpMatch = /^\/v1\/sandboxes\/([^/]+)\/checkpoints$/.exec(path);
      if (cpMatch) {
        if (method === "POST") {
          send(202, { job_id: "job_cp_h2" });
          return;
        }
        send(200, [{ id: "cp_h2_1", seq: 1 }]);
        return;
      }

      if (method === "GET" && path.endsWith("/diff")) {
        send(200, { added: ["hello.py"], modified: [], deleted: [] });
        return;
      }

      if (method === "GET" && /^\/v1\/owners\/[^/]+\/usage$/.test(path)) {
        send(200, {
          owner_id: userId,
          home_bytes: 200,
          system_diff_bytes: 100,
          checkpoints_unique_bytes: 50,
          total_bytes: 350,
          sandboxes: [{ shared_base_bytes: 5_000_000_000 }],
        });
        return;
      }

      const sbxMatch = /^\/v1\/sandboxes\/([^/]+)$/.exec(path);
      if (sbxMatch) {
        const id = sbxMatch[1]!;
        if (method === "GET") {
          send(200, { id, state: strataStates.get(id) ?? "stopped" });
          return;
        }
        if (method === "DELETE") {
          strataStates.delete(id);
          send(200, { id, state: "deleted" });
          return;
        }
      }

      send(404, { code: "not_found", message: "not found" });
    });

    // In-process Fake-Drive server.
    driveServer = createServer(async (req: IncomingMessage, res: ServerResponse) => {
      if (req.headers.authorization !== `Bearer ${DRIVE_TOKEN}`) {
        res.writeHead(401, { "Content-Type": "application/json" });
        res.end(JSON.stringify({ code: "unauthorized", message: "bad token" }));
        return;
      }
      const owner = String(req.headers["x-strata-owner"] ?? "");
      const url = new URL(req.url ?? "/", "http://127.0.0.1");
      const path = url.pathname;
      const method = req.method ?? "GET";

      if (method === "POST" && path === "/v1/keys:derive") {
        res.writeHead(200, { "Content-Type": "application/json" });
        res.end(
          JSON.stringify({
            key_id: "drive-v1-h2test00",
            key_version: 1,
            key: Buffer.alloc(32, 0x33).toString("base64"),
          }),
        );
        return;
      }

      if (method === "GET" && path === "/v1/blobs:usage") {
        let bytes = 0;
        let count = 0;
        for (const [k, v] of blobs.entries()) {
          if (k.startsWith(`${owner}:`)) {
            bytes += v.length;
            count += 1;
          }
        }
        res.writeHead(200, { "Content-Type": "application/json" });
        res.end(JSON.stringify({ bytes, count }));
        return;
      }

      const bm = /^\/v1\/blobs\/([0-9a-f]{64})$/.exec(path);
      if (bm) {
        const key = `${owner}:${bm[1]!}`;
        if (method === "PUT") {
          const raw = await readRaw(req);
          blobs.set(key, raw);
          res.writeHead(201, { "Content-Type": "application/json" });
          res.end(JSON.stringify({ id: bm[1], size_bytes: raw.length }));
          return;
        }
        if (method === "GET") {
          const raw = blobs.get(key);
          if (!raw) {
            res.writeHead(404);
            res.end();
            return;
          }
          res.writeHead(200, { "Content-Type": "application/octet-stream" });
          res.end(raw);
          return;
        }
      }

      res.writeHead(404);
      res.end();
    });

    await new Promise<void>((resolve) => strataServer.listen(0, "127.0.0.1", () => resolve()));
    await new Promise<void>((resolve) => driveServer.listen(0, "127.0.0.1", () => resolve()));

    const sAddr = strataServer.address() as { port: number };
    const dAddr = driveServer.address() as { port: number };

    const strata = new HearthStrataClient({ baseUrl: `http://127.0.0.1:${sAddr.port}` });
    app = await buildApp({
      env: { ...env, DRIVE_API_URL: `http://127.0.0.1:${dAddr.port}` },
      prisma,
      redis,
      strata,
      strataHookHandler: {
        async onPreStart(p) {
          hookEvents.push(`pre_start:${p.sandbox_id}`);
        },
        async onPostStop(p) {
          hookEvents.push(`post_stop:${p.sandbox_id}`);
        },
      },
    });
  });

  afterAll(async () => {
    if (userId) {
      await prisma.quotaAlert.deleteMany({ where: { userId } });
      await prisma.sandboxRecord.deleteMany({ where: { ownerId: userId } });
      await prisma.userEntitlement.deleteMany({ where: { userId } });
      await prisma.auditEvent.deleteMany({ where: { userId } });
      await prisma.session.deleteMany({ where: { userId } });
      await prisma.user.deleteMany({ where: { id: userId } });
    }
    await app.close();
    await new Promise<void>((resolve) => strataServer.close(() => resolve()));
    await new Promise<void>((resolve) => driveServer.close(() => resolve()));
    redis.disconnect();
    await prisma.$disconnect();
  });

  it("exercises plans, concurrent wake-on-use (real Redis), checkpoints, usage, quota ladder, and A.1-A.3", async () => {
    // 1. Register user and attach default Start plan entitlement in Postgres.
    const email = `h2-e2e-${randomUUID().slice(0, 8)}@hearth.local`;
    const reg = await app.inject({
      method: "POST",
      url: "/api/v1/auth/register",
      payload: { email, password: "StrongPassword!123", displayName: "H2 Tester" },
    });
    expect(reg.statusCode).toBe(201);
    userId = reg.json().user.id;
    const cookies = Object.fromEntries(reg.cookies.map((c) => [c.name, c.value]));
    const csrf = cookies.webide_csrf!;
    const authHeaders = { [CSRF_HEADER]: csrf };

    const startPlan = await prisma.plan.findUniqueOrThrow({ where: { slug: "start" } });
    await prisma.userEntitlement.upsert({
      where: { userId },
      update: {},
      create: { userId, planId: startPlan.id, quotaState: "ok" },
    });

    // 2. Create 3 sandboxes (Start maxStored=3), verify username parity, 4th rejected with 403.
    const sbxIds: string[] = [];
    for (const name of ["h2-a", "h2-b", "h2-c"]) {
      const r = await app.inject({
        method: "POST",
        url: "/api/v1/sandboxes",
        cookies,
        headers: authHeaders,
        payload: { name },
      });
      expect(r.statusCode).toBe(201);
      expect(r.json().username).toBe("h2-tester");
      sbxIds.push(r.json().id);
    }
    const overStored = await app.inject({
      method: "POST",
      url: "/api/v1/sandboxes",
      cookies,
      headers: authHeaders,
      payload: { name: "h2-d" },
    });
    expect(overStored.statusCode).toBe(403);
    expect(overStored.json().error.code).toBe("plan_limit_exceeded");

    // 3. Start 1 sandbox, 2nd rejected by maxRunning=1 (403).
    expect(
      (
        await app.inject({
          method: "POST",
          url: `/api/v1/sandboxes/${sbxIds[0]}/start`,
          cookies,
          headers: authHeaders,
        })
      ).statusCode,
    ).toBe(200);
    expect(
      (
        await app.inject({
          method: "POST",
          url: `/api/v1/sandboxes/${sbxIds[1]}/start`,
          cookies,
          headers: authHeaders,
        })
      ).statusCode,
    ).toBe(403);

    // 4. Stop -> evict to cold -> 5 concurrent wake calls via REAL Redis single-flight lock.
    await app.inject({
      method: "POST",
      url: `/api/v1/sandboxes/${sbxIds[0]}/stop`,
      cookies,
      headers: authHeaders,
    });
    await app.inject({
      method: "POST",
      url: `/api/v1/sandboxes/${sbxIds[0]}/evict`,
      cookies,
      headers: authHeaders,
    });
    strataCounts.hydrate = 0;
    strataCounts.start = 0;

    const wakeResponses = await Promise.all(
      Array.from({ length: 5 }, () =>
        app.inject({
          method: "POST",
          url: `/api/v1/sandboxes/${sbxIds[0]}/wake`,
          cookies,
          headers: authHeaders,
        }),
      ),
    );
    expect(wakeResponses.every((r) => r.statusCode === 200 && r.json().state === "running")).toBe(
      true,
    );
    expect(strataCounts.hydrate).toBe(1);
    expect(strataCounts.start).toBe(1);

    // 5. Checkpoints, diff, delete 1 slot -> clone, and unified usage excluding sharedBaseBytes.
    expect(
      (
        await app.inject({
          method: "POST",
          url: `/api/v1/sandboxes/${sbxIds[0]}/checkpoints`,
          cookies,
          headers: authHeaders,
          payload: { scope: "both" },
        })
      ).statusCode,
    ).toBe(202);
    expect(
      (
        await app.inject({
          method: "GET",
          url: `/api/v1/sandboxes/${sbxIds[0]}/diff`,
          cookies,
        })
      ).statusCode,
    ).toBe(200);
    await app.inject({
      method: "DELETE",
      url: `/api/v1/sandboxes/${sbxIds[2]}`,
      cookies,
      headers: authHeaders,
    });
    expect(
      (
        await app.inject({
          method: "POST",
          url: `/api/v1/sandboxes/${sbxIds[0]}/clone`,
          cookies,
          headers: authHeaders,
          payload: { name: "h2-clone" },
        })
      ).statusCode,
    ).toBe(201);

    const usage = await app.inject({ method: "GET", url: "/api/v1/usage", cookies });
    expect(usage.statusCode).toBe(200);
    expect(usage.json().storage.totalUsedBytes).toBe(350);
    expect(usage.json().storage.sharedBaseBytes).toBe(5_000_000_000);

    // 6. Quota ladder persisted in real Postgres: 80 -> 95 -> 100 soft-block (zero deletion!).
    await reconcileUserQuota({ prisma }, { userId, usedBytes: 800n, quotaBytes: 1000n });
    await reconcileUserQuota({ prisma }, { userId, usedBytes: 950n, quotaBytes: 1000n });
    await reconcileUserQuota({ prisma }, { userId, usedBytes: 1000n, quotaBytes: 1000n });

    const alertsRes = await app.inject({ method: "GET", url: "/api/v1/quota/alerts", cookies });
    expect(alertsRes.statusCode).toBe(200);
    expect(alertsRes.json().alerts).toHaveLength(3);

    const blockedCp = await app.inject({
      method: "POST",
      url: `/api/v1/sandboxes/${sbxIds[0]}/checkpoints`,
      cookies,
      headers: authHeaders,
      payload: {},
    });
    expect(blockedCp.statusCode).toBe(507);
    expect(await prisma.sandboxRecord.count({ where: { ownerId: userId, deletedAt: null } })).toBe(3);

    // 7. Contract A.1 (Blobs), A.2 (Keys), A.3 (Signed Hooks).
    const payload = Buffer.from("encrypted-h2-blob");
    const blobId = createHash("sha256").update(payload).digest("hex");
    expect(
      (
        await app.inject({
          method: "PUT",
          url: `/v1/blobs/${blobId}`,
          headers: {
            Authorization: `Bearer ${CONTRACT_TOKEN}`,
            "X-Strata-Owner": userId,
            "Content-Type": "application/octet-stream",
          },
          payload,
        })
      ).statusCode,
    ).toBe(201);

    const keyRes = await app.inject({
      method: "POST",
      url: "/v1/keys:derive",
      headers: { Authorization: `Bearer ${CONTRACT_TOKEN}` },
      payload: { owner_id: userId, purpose: "owner", key_version: 1 },
    });
    expect(keyRes.statusCode).toBe(200);
    expect(keyRes.headers["cache-control"]).toBe("no-store");

    const nowTs = Math.floor(Date.now() / 1000);
    for (const event of ["pre_start", "post_stop"] as const) {
      const deliveryId = `dlv_${event}_${randomUUID()}`;
      const raw = JSON.stringify({
        event,
        sandbox_id: "sbx_hook_h2",
        owner_id: userId,
        name: "h2-a",
        username: "h2-tester",
        attempt: 1,
        delivery_id: deliveryId,
        ts: nowTs,
      });
      const sig = computeHookSignature(HOOK_SECRET, String(nowTs), Buffer.from(raw, "utf8"));
      const hookRes = await app.inject({
        method: "POST",
        url: "/internal/strata/hooks",
        headers: {
          "Content-Type": "application/json",
          "X-Strata-Timestamp": String(nowTs),
          "X-Strata-Signature": sig,
          "X-Strata-Event": event,
          "X-Strata-Delivery-ID": deliveryId,
        },
        payload: raw,
      });
      expect(hookRes.statusCode).toBe(200);
    }
    expect(hookEvents).toEqual(["pre_start:sbx_hook_h2", "post_stop:sbx_hook_h2"]);
  }, 15_000);
});
