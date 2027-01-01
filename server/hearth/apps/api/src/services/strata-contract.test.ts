import { createServer, type IncomingMessage, type Server, type ServerResponse } from "node:http";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { afterAll, beforeAll, beforeEach, describe, expect, it, vi } from "vitest";
import type { Sandbox, StrataEvent } from "@hearth/strata-client";
import { HearthStrataClient, checkStrataHealth } from "./strata-client.js";
import {
  StrataEventConsumer,
  type StrataEventPublisher,
  type StrataEventRepository,
} from "./strata-events.js";

const VALID_TOKEN = "fake-strata-bearer-token-9f2a7c";

interface FakeStrataState {
  sandboxes: Map<string, Sandbox>;
  events: Array<Required<Pick<StrataEvent, "id" | "type">> & StrataEvent>;
  simulateCapacityExceeded: boolean;
  simulateRateLimited: boolean;
  dropFirstSseAfterCount: number | null;
  sseConnections: number;
  seenLastEventIds: Array<string | undefined>;
}

function readJsonBody(req: IncomingMessage): Promise<Record<string, unknown>> {
  return new Promise((resolve, reject) => {
    const chunks: Buffer[] = [];
    req.on("data", (c: Buffer) => chunks.push(c));
    req.on("end", () => {
      if (chunks.length === 0) {
        resolve({});
        return;
      }
      try {
        resolve(JSON.parse(Buffer.concat(chunks).toString("utf8")) as Record<string, unknown>);
      } catch (err) {
        reject(err);
      }
    });
    req.on("error", reject);
  });
}

function sendJson(
  res: ServerResponse,
  status: number,
  body: unknown,
  extraHeaders?: Record<string, string>,
): void {
  res.writeHead(status, { "Content-Type": "application/json", ...extraHeaders });
  res.end(JSON.stringify(body));
}

function createFakeStrataHandler(state: FakeStrataState) {
  let seq = 0;

  return async (req: IncomingMessage, res: ServerResponse): Promise<void> => {
    const url = new URL(req.url ?? "/", "http://127.0.0.1");
    const path = url.pathname;
    const method = req.method ?? "GET";

    if (method === "GET" && path === "/healthz") {
      sendJson(res, 200, { status: "ok", version: "0.1.0-fake" });
      return;
    }

    if (method === "GET" && path === "/readyz") {
      sendJson(res, 200, { status: "ok", version: "0.1.0-fake" });
      return;
    }

    // All /v1/* endpoints require bearer auth.
    const auth = req.headers.authorization;
    if (auth !== `Bearer ${VALID_TOKEN}`) {
      sendJson(res, 401, {
        code: "unauthorized",
        message: "invalid or missing bearer token",
        request_id: "req_fake_unauth",
      });
      return;
    }

    if (method === "GET" && path === "/v1/host") {
      if (state.simulateRateLimited) {
        sendJson(
          res,
          429,
          {
            code: "rate_limited",
            message: "rate limit exceeded",
            request_id: "req_fake_rl",
          },
          { "Retry-After": "15" },
        );
        return;
      }
      sendJson(res, 200, {
        hostname: "fake-strata-host",
        kernel: "6.11.0-fake",
        arch: "x86_64",
        driver: "overlayfs",
        quota_mode: "project",
        data_dir: "/var/lib/strata",
        cpu_cores: 8,
        memory_total_mb: 32768,
        disk_total_mb: 512000,
        disk_free_mb: 400000,
        checks_passed: true,
      });
      return;
    }

    if (method === "GET" && path === "/v1/events") {
      state.sseConnections += 1;
      const lastEventId =
        typeof req.headers["last-event-id"] === "string"
          ? req.headers["last-event-id"]
          : undefined;
      state.seenLastEventIds.push(lastEventId);

      res.writeHead(200, {
        "Content-Type": "text/event-stream",
        "Cache-Control": "no-cache",
        Connection: "keep-alive",
      });

      const lastNum = lastEventId !== undefined ? Number(lastEventId) : 0;
      const isFirstDropConn =
        state.sseConnections === 1 && state.dropFirstSseAfterCount !== null;

      let sent = 0;
      for (const ev of state.events) {
        const evNum = Number(ev.id);
        // On reconnect, deliberately replay lastEventId once to verify client dedup.
        const include = isFirstDropConn
          ? evNum > 0
          : evNum >= lastNum && lastNum > 0
            ? true
            : evNum > lastNum;
        if (!include) continue;

        res.write(`id: ${ev.id}\ndata: ${JSON.stringify(ev)}\n\n`);
        sent += 1;
        if (isFirstDropConn && sent >= state.dropFirstSseAfterCount!) {
          res.end();
          return;
        }
      }

      if (isFirstDropConn) {
        res.end();
        return;
      }

      // Keep stream open until client aborts.
      const keepAlive = setInterval(() => {
        if (!res.writableEnded) {
          res.write(": ping\n\n");
        }
      }, 10_000);
      req.on("close", () => {
        clearInterval(keepAlive);
      });
      return;
    }

    if (method === "POST" && path === "/v1/sandboxes") {
      const body = await readJsonBody(req);
      seq += 1;
      const now = new Date().toISOString();
      const sbx: Sandbox = {
        id: `sbx_${seq}`,
        owner_id: String(body.owner_id ?? "owner_1"),
        name: String(body.name ?? `sbx-${seq}`),
        username: String(body.username ?? "dev"),
        uid: 1000,
        image: String(body.image ?? "ubuntu:24.04"),
        limits: {
          memory_mb: 1024,
          cpu_millis: 500,
          pids: 512,
          disk_mb: 2048,
        },
        idle_policy: {
          stop_after_s: 1800,
          freeze_after_s: 2100,
          evict_after_s: 86400,
        },
        checkpoint_policy: {
          keep_last_auto: 3,
        },
        state: "stopped",
        keep_alive: Boolean(body.keep_alive),
        created_at: now,
        updated_at: now,
      };
      state.sandboxes.set(sbx.id, sbx);
      sendJson(res, 201, sbx);
      return;
    }

    const actionMatch = /^\/v1\/sandboxes\/([^/:]+):(start|stop|pause|resume|evict|hydrate)$/.exec(
      path,
    );
    if (method === "POST" && actionMatch) {
      const id = decodeURIComponent(actionMatch[1]!);
      const action = actionMatch[2]!;
      const sbx = state.sandboxes.get(id);
      if (!sbx) {
        sendJson(res, 404, { code: "not_found", message: "sandbox not found" });
        return;
      }

      if (action === "start" && state.simulateCapacityExceeded) {
        sendJson(
          res,
          409,
          {
            code: "capacity_exceeded",
            message: "insufficient host memory",
            request_id: "req_fake_cap",
            details: { resource: "memory_mb", candidates: ["sbx_idle_a", "sbx_idle_b"] },
          },
          { "Retry-After": "45" },
        );
        return;
      }

      const nextState: Record<string, string> = {
        start: "running",
        stop: "stopped",
        pause: "paused",
        resume: "running",
        evict: "cold",
        hydrate: "stopped",
      };
      sbx.state = nextState[action]!;
      sbx.updated_at = new Date().toISOString();
      sendJson(res, 200, sbx);
      return;
    }

    const subMatch = /^\/v1\/sandboxes\/([^/]+)\/(stats|usage|oom)$/.exec(path);
    if (method === "GET" && subMatch) {
      const id = decodeURIComponent(subMatch[1]!);
      const kind = subMatch[2]!;
      const sbx = state.sandboxes.get(id);
      if (!sbx) {
        sendJson(res, 404, { code: "not_found", message: "sandbox not found" });
        return;
      }

      if (kind === "stats") {
        sendJson(res, 200, {
          sandbox_id: id,
          latest: {
            timestamp: new Date().toISOString(),
            sandbox_id: id,
            owner_id: sbx.owner_id,
            state: sbx.state,
            uptime_s: 42,
            mem_current_bytes: 128 * 1024 * 1024,
            mem_peak_bytes: 192 * 1024 * 1024,
            mem_limit_bytes: 1024 * 1024 * 1024,
            cpu_percent: 3.5,
            cpu_throttled_usec: 0,
            io_read_bps: 0,
            io_write_bps: 0,
            pids_current: 12,
            net_rx_bps: 0,
            net_tx_bps: 0,
            disk_home_bytes: 4096,
            disk_system_bytes: 8192,
            disk_limit_bytes: 2 * 1024 * 1024 * 1024,
          },
        });
        return;
      }

      if (kind === "usage") {
        sendJson(res, 200, {
          sandbox_id: id,
          owner_id: sbx.owner_id,
          state: sbx.state,
          home_bytes: 4096,
          system_diff_bytes: 8192,
          checkpoints_unique_bytes: 16384,
          shared_base_bytes: 500_000_000,
        });
        return;
      }

      sendJson(res, 200, { sandbox_id: id, events: [] });
      return;
    }

    const sbxMatch = /^\/v1\/sandboxes\/([^/]+)$/.exec(path);
    if (sbxMatch) {
      const id = decodeURIComponent(sbxMatch[1]!);
      const sbx = state.sandboxes.get(id);
      if (!sbx) {
        sendJson(res, 404, { code: "not_found", message: "sandbox not found" });
        return;
      }
      if (method === "GET") {
        sendJson(res, 200, sbx);
        return;
      }
      if (method === "PATCH") {
        const body = await readJsonBody(req);
        if (typeof body.name === "string") sbx.name = body.name;
        if (typeof body.keep_alive === "boolean") sbx.keep_alive = body.keep_alive;
        sbx.updated_at = new Date().toISOString();
        sendJson(res, 200, sbx);
        return;
      }
      if (method === "DELETE") {
        sbx.state = "deleted";
        sbx.deleted_at = new Date().toISOString();
        state.sandboxes.delete(id);
        sendJson(res, 200, sbx);
        return;
      }
    }

    sendJson(res, 404, { code: "not_found", message: `no route for ${method} ${path}` });
  };
}

describe("Fake-Strata OpenAPI v1.0.0 contract harness (H006)", () => {
  let state: FakeStrataState;
  let server: Server;
  let baseUrl = "";
  let client: HearthStrataClient;

  beforeAll(async () => {
    state = {
      sandboxes: new Map(),
      events: [],
      simulateCapacityExceeded: false,
      simulateRateLimited: false,
      dropFirstSseAfterCount: null,
      sseConnections: 0,
      seenLastEventIds: [],
    };
    server = createServer((req, res) => {
      void createFakeStrataHandler(state)(req, res);
    });
    await new Promise<void>((resolve) => server.listen(0, "127.0.0.1", () => resolve()));
    const addr = server.address();
    if (!addr || typeof addr === "string") {
      throw new Error("expected TCP server address");
    }
    baseUrl = `http://127.0.0.1:${addr.port}`;
    client = new HearthStrataClient({ baseUrl, token: VALID_TOKEN });
  });

  afterAll(async () => {
    await new Promise<void>((resolve, reject) =>
      server.close((err) => (err ? reject(err) : resolve())),
    );
  });

  beforeEach(() => {
    state.sandboxes.clear();
    state.events = [];
    state.simulateCapacityExceeded = false;
    state.simulateRateLimited = false;
    state.dropFirstSseAfterCount = null;
    state.sseConnections = 0;
    state.seenLastEventIds = [];
  });

  it("enforces bearer auth (401 on missing/wrong token) while allowing health probes", async () => {
    const noAuth = new HearthStrataClient({ baseUrl });
    const badAuth = new HearthStrataClient({ baseUrl, token: "wrong-token-xyz" });

    expect((await checkStrataHealth(noAuth)).status).toBe("ok");
    await expect(noAuth.host()).rejects.toMatchObject({ statusCode: 401, code: "unauthorized" });
    await expect(badAuth.host()).rejects.toMatchObject({ statusCode: 401, code: "unauthorized" });
  });

  it("completes full sandbox lifecycle round-trip through HearthStrataClient", async () => {
    const host = await client.host();
    expect(host.driver).toBe("overlayfs");

    const created = await client.createSandbox({
      owner_id: "user_1",
      name: "devbox",
      username: "alice",
      image: "ubuntu:24.04",
    });
    expect(created.state).toBe("stopped");

    const fetched = await client.getSandbox(created.id);
    expect(fetched.id).toBe(created.id);

    const patched = await client.updateSandbox(created.id, { name: "devbox-2", keep_alive: true });
    expect(patched.name).toBe("devbox-2");
    expect(patched.keep_alive).toBe(true);

    expect((await client.startSandbox(created.id)).state).toBe("running");

    const stats = await client.getSandboxStats(created.id);
    expect(stats.latest?.state).toBe("running");

    const usage = await client.getSandboxUsage(created.id);
    expect(usage.shared_base_bytes).toBe(500_000_000);

    const oom = await client.listOOMEvents(created.id);
    expect(oom.events).toEqual([]);

    expect((await client.pauseSandbox(created.id)).state).toBe("paused");
    expect((await client.resumeSandbox(created.id)).state).toBe("running");
    expect((await client.stopSandbox(created.id)).state).toBe("stopped");
    expect((await client.evictSandbox(created.id)).state).toBe("cold");
    expect((await client.hydrateSandbox(created.id)).state).toBe("stopped");
    expect((await client.deleteSandbox(created.id)).state).toBe("deleted");
  });

  it("decodes 409 capacity_exceeded candidates and 429 rate_limited retryAfter", async () => {
    const sbx = await client.createSandbox({
      owner_id: "user_1",
      name: "big",
      username: "alice",
      image: "ubuntu:24.04",
    });

    state.simulateCapacityExceeded = true;
    await expect(client.startSandbox(sbx.id)).rejects.toMatchObject({
      statusCode: 409,
      code: "capacity_exceeded",
      details: {
        candidates: ["sbx_idle_a", "sbx_idle_b"],
        retryAfter: 45,
        requestId: "req_fake_cap",
        resource: "memory_mb",
      },
    });

    state.simulateRateLimited = true;
    await expect(client.host()).rejects.toMatchObject({
      statusCode: 429,
      code: "rate_limited",
      details: {
        retryAfter: 15,
        requestId: "req_fake_rl",
      },
    });
  });

  it("reconnects SSE stream with Last-Event-ID after server drop without duplicate dispatch", async () => {
    state.events = [
      {
        id: "1",
        type: "sandbox.state_changed",
        sandbox_id: "sbx_1",
        payload: { state: "starting" },
      },
      {
        id: "2",
        type: "sandbox.oom",
        sandbox_id: "sbx_1",
        payload: { oom_kill_count: 1 },
      },
      {
        id: "3",
        type: "quota.disk_threshold",
        owner_id: "user_1",
        payload: { threshold_pct: 95 },
      },
      {
        id: "4",
        type: "abuse.suspect",
        owner_id: "user_1",
        sandbox_id: "sbx_1",
        payload: { signal: "port_scan", throttled: false, evidence: { rate: 900 } },
      },
    ];
    state.dropFirstSseAfterCount = 2;

    const repo: StrataEventRepository = {
      updateSandboxState: vi.fn(async () => {}),
      recordOOMEvent: vi.fn(async () => {}),
      recordQuotaThreshold: vi.fn(async () => {}),
      createAbuseIncident: vi.fn(async () => {}),
    };
    const publisher: StrataEventPublisher = { publish: vi.fn(async () => {}) };
    const seenIds: string[] = [];

    const consumer = new StrataEventConsumer({
      client,
      repo,
      publisher,
      backoffBaseMs: 5,
      backoffMaxMs: 25,
      jitterFn: () => 0.5,
      onEventId: (id) => {
        seenIds.push(id);
      },
    });

    consumer.start();
    await vi.waitFor(() => expect(seenIds).toEqual(["1", "2", "3", "4"]), { timeout: 3_000 });
    await consumer.stop();

    expect(state.sseConnections).toBeGreaterThanOrEqual(2);
    expect(state.seenLastEventIds[0]).toBeUndefined();
    expect(state.seenLastEventIds[1]).toBe("2");
    expect(repo.updateSandboxState).toHaveBeenCalledTimes(1);
    expect(repo.recordOOMEvent).toHaveBeenCalledTimes(1);
    expect(repo.recordQuotaThreshold).toHaveBeenCalledTimes(1);
    expect(repo.createAbuseIncident).toHaveBeenCalledTimes(1);
  });

  it("communicates with Fake-Strata over a real Unix domain socket", async () => {
    const dir = mkdtempSync(join(tmpdir(), "hearth-sock-"));
    const sockPath = join(dir, "stratad.sock");
    const sockServer = createServer((req, res) => {
      void createFakeStrataHandler(state)(req, res);
    });
    await new Promise<void>((resolve) => sockServer.listen(sockPath, () => resolve()));

    try {
      const sockClient = new HearthStrataClient({ socketPath: sockPath, token: VALID_TOKEN });
      const health = await checkStrataHealth(sockClient);
      expect(health.status).toBe("ok");
      expect((await sockClient.host()).hostname).toBe("fake-strata-host");
    } finally {
      await new Promise<void>((resolve) => sockServer.close(() => resolve()));
      rmSync(dir, { recursive: true, force: true });
    }
  });
});
