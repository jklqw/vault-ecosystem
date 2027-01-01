import { createHash } from "node:crypto";
import { createServer, type IncomingMessage, type Server, type ServerResponse } from "node:http";
import Fastify from "fastify";
import { afterAll, beforeAll, beforeEach, describe, expect, it } from "vitest";
import { loadEnv } from "../config/env.js";
import { strataBlobsRoutes } from "./strata-blobs.js";

const CONTRACT_TOKEN = "strata-contract-token-test-12345";
const DRIVE_TOKEN = "drive-service-token-test-67890";

function bid(seed: string): string {
  return createHash("sha256").update(seed).digest("hex");
}

function readRaw(req: IncomingMessage): Promise<Buffer> {
  return new Promise((resolve, reject) => {
    const chunks: Buffer[] = [];
    req.on("data", (c: Buffer) => chunks.push(c));
    req.on("end", () => resolve(Buffer.concat(chunks)));
    req.on("error", reject);
  });
}

describe("strataBlobsRoutes (H016 — Contract A.1 bridge)", () => {
  let driveServer: Server;
  let driveUrl = "";
  let driveStore: Map<string, Buffer>;
  let simulateQuota: boolean;
  let lastDriveAuth: string;

  beforeAll(async () => {
    driveStore = new Map();
    simulateQuota = false;
    lastDriveAuth = "";

    driveServer = createServer(async (req: IncomingMessage, res: ServerResponse) => {
      lastDriveAuth = req.headers.authorization ?? "";
      if (lastDriveAuth !== `Bearer ${DRIVE_TOKEN}`) {
        res.writeHead(401, { "Content-Type": "application/json" });
        res.end(JSON.stringify({ code: "unauthorized", message: "bad drive token" }));
        return;
      }
      const owner = String(req.headers["x-strata-owner"] ?? "");
      const url = new URL(req.url ?? "/", "http://127.0.0.1");
      const path = url.pathname;
      const method = req.method ?? "GET";

      if (method === "POST" && path === "/v1/blobs:check") {
        const body = JSON.parse((await readRaw(req)).toString("utf8")) as { ids: string[] };
        const missing = body.ids.filter((id) => !driveStore.has(`${owner}:${id}`));
        res.writeHead(200, { "Content-Type": "application/json" });
        res.end(JSON.stringify({ missing }));
        return;
      }

      if (method === "GET" && path === "/v1/blobs:usage") {
        let bytes = 0;
        let count = 0;
        for (const [k, v] of driveStore.entries()) {
          if (k.startsWith(`${owner}:`)) {
            bytes += v.length;
            count += 1;
          }
        }
        res.writeHead(200, { "Content-Type": "application/json" });
        res.end(JSON.stringify({ bytes, count }));
        return;
      }

      if (method === "GET" && path === "/v1/blobs") {
        const prefix = url.searchParams.get("prefix") ?? "";
        const ids = [...driveStore.keys()]
          .filter((k) => k.startsWith(`${owner}:`))
          .map((k) => k.slice(owner.length + 1))
          .filter((id) => id.startsWith(prefix))
          .sort();
        res.writeHead(200, { "Content-Type": "application/json" });
        res.end(JSON.stringify({ ids, next: "" }));
        return;
      }

      const m = /^\/v1\/blobs\/([0-9a-f]{64})$/.exec(path);
      if (m) {
        const key = `${owner}:${m[1]!}`;
        if (method === "HEAD") {
          const buf = driveStore.get(key);
          res.writeHead(buf ? 200 : 404, buf ? { "Content-Length": String(buf.length) } : {});
          res.end();
          return;
        }
        if (method === "GET") {
          const buf = driveStore.get(key);
          if (!buf) {
            res.writeHead(404, { "Content-Type": "application/json" });
            res.end(JSON.stringify({ code: "not_found", message: "missing" }));
            return;
          }
          res.writeHead(200, {
            "Content-Type": "application/octet-stream",
            "Content-Length": String(buf.length),
          });
          res.end(buf);
          return;
        }
        if (method === "PUT") {
          const buf = await readRaw(req);
          const existing = driveStore.get(key);
          if (existing) {
            if (existing.length === buf.length) {
              res.writeHead(200, { "Content-Type": "application/json" });
              res.end(JSON.stringify({ id: m[1], size_bytes: buf.length }));
              return;
            }
            res.writeHead(409, { "Content-Type": "application/json" });
            res.end(JSON.stringify({ code: "blob_size_conflict", message: "size mismatch" }));
            return;
          }
          if (simulateQuota) {
            res.writeHead(507, { "Content-Type": "application/json" });
            res.end(
              JSON.stringify({
                code: "quota_exceeded",
                message: "quota exceeded",
                used_bytes: 100,
                quota_bytes: 100,
              }),
            );
            return;
          }
          driveStore.set(key, buf);
          res.writeHead(201, { "Content-Type": "application/json" });
          res.end(JSON.stringify({ id: m[1], size_bytes: buf.length }));
          return;
        }
        if (method === "DELETE") {
          driveStore.delete(key);
          res.writeHead(204);
          res.end();
          return;
        }
      }

      res.writeHead(404);
      res.end();
    });

    await new Promise<void>((resolve) => driveServer.listen(0, "127.0.0.1", () => resolve()));
    const addr = driveServer.address();
    if (!addr || typeof addr === "string") throw new Error("expected TCP addr");
    driveUrl = `http://127.0.0.1:${addr.port}`;
  });

  afterAll(async () => {
    await new Promise<void>((resolve) => driveServer.close(() => resolve()));
  });

  beforeEach(() => {
    driveStore.clear();
    simulateQuota = false;
    lastDriveAuth = "";
  });

  function makeApp(opts?: { contractToken?: string; maxBlobBytes?: number }) {
    const app = Fastify();
    app.decorate(
      "env",
      loadEnv({
        DATABASE_URL: "postgresql://x",
        REDIS_URL: "redis://x",
        SESSION_SECRET: "a".repeat(32),
        RUNNER_SHARED_SECRET: "b".repeat(32),
        DRIVE_API_URL: driveUrl,
        DRIVE_SERVICE_TOKEN: DRIVE_TOKEN,
        STRATA_CONTRACT_TOKEN: opts?.contractToken ?? CONTRACT_TOKEN,
      }),
    );
    return app.register(strataBlobsRoutes, {
      ...(opts?.contractToken !== undefined ? { contractToken: opts.contractToken } : {}),
      ...(opts?.maxBlobBytes !== undefined ? { maxBlobBytes: opts.maxBlobBytes } : {}),
    }).then(() => app);
  }

  it("fails closed with 401 on missing/wrong/unconfigured STRATA_CONTRACT_TOKEN", async () => {
    const appUnconf = await makeApp({ contractToken: "" });
    const r0 = await appUnconf.inject({
      method: "GET",
      url: "/v1/blobs:usage",
      headers: { Authorization: "Bearer anything", "X-Strata-Owner": "u1" },
    });
    expect(r0.statusCode).toBe(401);
    await appUnconf.close();

    const app = await makeApp();
    expect(
      (await app.inject({ method: "GET", url: "/v1/blobs:usage", headers: { "X-Strata-Owner": "u1" } }))
        .statusCode,
    ).toBe(401);
    expect(
      (
        await app.inject({
          method: "GET",
          url: "/v1/blobs:usage",
          headers: { Authorization: "Bearer wrong", "X-Strata-Owner": "u1" },
        })
      ).statusCode,
    ).toBe(401);
    await app.close();
  });

  it("proxies all A.1 methods, preserves 409/413/507, and swaps service tokens", async () => {
    const app = await makeApp({ maxBlobBytes: 1024 });
    const headers = { Authorization: `Bearer ${CONTRACT_TOKEN}`, "X-Strata-Owner": "owner_1" };
    const id = bid("chunk-1");
    const payload = Buffer.from("encrypted-bytes-abc");

    const check1 = await app.inject({
      method: "POST",
      url: "/v1/blobs:check",
      headers: { ...headers, "Content-Type": "application/json" },
      payload: { ids: [id] },
    });
    expect(check1.statusCode).toBe(200);
    expect(check1.json()).toEqual({ missing: [id] });
    expect(lastDriveAuth).toBe(`Bearer ${DRIVE_TOKEN}`);

    const put = await app.inject({
      method: "PUT",
      url: `/v1/blobs/${id}`,
      headers: { ...headers, "Content-Type": "application/octet-stream" },
      payload,
    });
    expect(put.statusCode).toBe(201);

    // Idempotent PUT -> 200.
    const put2 = await app.inject({
      method: "PUT",
      url: `/v1/blobs/${id}`,
      headers: { ...headers, "Content-Type": "application/octet-stream" },
      payload,
    });
    expect(put2.statusCode).toBe(200);

    // Size conflict -> 409.
    const conflict = await app.inject({
      method: "PUT",
      url: `/v1/blobs/${id}`,
      headers: { ...headers, "Content-Type": "application/octet-stream" },
      payload: Buffer.concat([payload, Buffer.from("!")]),
    });
    expect(conflict.statusCode).toBe(409);
    expect(conflict.json().code).toBe("blob_size_conflict");

    // Oversized -> 413.
    const tooBig = await app.inject({
      method: "PUT",
      url: `/v1/blobs/${bid("big")}`,
      headers: { ...headers, "Content-Type": "application/octet-stream" },
      payload: Buffer.alloc(1025, 0x41),
    });
    expect(tooBig.statusCode).toBe(413);
    expect(tooBig.json().code).toBe("payload_too_large");

    // Quota -> 507.
    simulateQuota = true;
    const over = await app.inject({
      method: "PUT",
      url: `/v1/blobs/${bid("quota")}`,
      headers: { ...headers, "Content-Type": "application/octet-stream" },
      payload: Buffer.from("q"),
    });
    expect(over.statusCode).toBe(507);
    expect(over.json().code).toBe("quota_exceeded");
    simulateQuota = false;

    // HEAD, GET, LIST, USAGE, DELETE.
    expect((await app.inject({ method: "HEAD", url: `/v1/blobs/${id}`, headers })).statusCode).toBe(200);
    const got = await app.inject({ method: "GET", url: `/v1/blobs/${id}`, headers });
    expect(got.statusCode).toBe(200);
    expect(Buffer.compare(got.rawPayload, payload)).toBe(0);
    expect((await app.inject({ method: "GET", url: "/v1/blobs", headers })).json()).toEqual({
      ids: [id],
      next: "",
    });
    expect((await app.inject({ method: "GET", url: "/v1/blobs:usage", headers })).json()).toEqual({
      bytes: payload.length,
      count: 1,
    });
    expect((await app.inject({ method: "DELETE", url: `/v1/blobs/${id}`, headers })).statusCode).toBe(204);
    expect((await app.inject({ method: "HEAD", url: `/v1/blobs/${id}`, headers })).statusCode).toBe(404);

    await app.close();
  });
});
