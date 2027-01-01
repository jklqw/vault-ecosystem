import { createHash } from "node:crypto";
import { createServer, type IncomingMessage, type ServerResponse } from "node:http";
import type { AddressInfo } from "node:net";
import { Redis } from "ioredis";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import {
  HttpDriveSyncClient,
  HttpStrataHomeClient,
  type DriveSyncChange,
  type StrataHomeTreeEntry,
} from "./clients.js";
import type { ConflictRecord } from "./conflict.js";
import { flushSandboxHome } from "./flush.js";
import { hydrateSandboxHome } from "./hydrate.js";
import { LiveHomeSyncer } from "./live-sync.js";
import { RedisSandboxSyncLock } from "./lock.js";
import { InMemorySyncStateRepository } from "./state.js";

function sha256(buf: Buffer): string {
  return createHash("sha256").update(buf).digest("hex");
}

async function readBody(req: IncomingMessage): Promise<Buffer> {
  const chunks: Buffer[] = [];
  for await (const chunk of req) {
    chunks.push(Buffer.isBuffer(chunk) ? chunk : Buffer.from(chunk));
  }
  return Buffer.concat(chunks);
}

function sendJson(res: ServerResponse, status: number, body: unknown): void {
  const payload = Buffer.from(JSON.stringify(body));
  res.writeHead(status, {
    "Content-Type": "application/json",
    "Content-Length": String(payload.length),
  });
  res.end(payload);
}

async function waitFor(predicate: () => boolean, timeoutMs = 4_000): Promise<void> {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    if (predicate()) return;
    await new Promise((r) => setTimeout(r, 25));
  }
  throw new Error(`Timed out after ${timeoutMs}ms waiting for condition`);
}

function startFakeDriveServer(serviceToken: string) {
  let version = 0;
  let seq = 0;
  const committedFiles = new Map<string, Buffer>();
  const stagedFiles = new Map<string, Buffer>();
  const history: DriveSyncChange[] = [];
  let injectCommitError: { status: number; code: string; message: string } | null = null;

  const server = createServer(async (req, res) => {
    const url = new URL(req.url ?? "/", "http://127.0.0.1");
    if (req.headers.authorization !== `Bearer ${serviceToken}`) {
      sendJson(res, 401, { code: "unauthorized", message: "bad token" });
      return;
    }

    const changesMatch = /^\/v1\/sandbox-homes\/[^/]+\/sync\/changes$/.exec(url.pathname);
    if (changesMatch && req.method === "GET") {
      const cursor = Number(url.searchParams.get("cursor") ?? "0");
      const limit = Number(url.searchParams.get("limit") ?? "200");
      const slice = history.filter((c) => c.seq > cursor).slice(0, limit);
      const last = slice.at(-1);
      const hasMore = history.some((c) => c.seq > (last?.seq ?? cursor));
      sendJson(res, 200, {
        current_version: version,
        changes: slice,
        next_cursor: hasMore && last ? String(last.seq) : null,
      });
      return;
    }

    const fileMatch = /^\/v1\/sandbox-homes\/[^/]+\/sync\/files\/(.+)$/.exec(url.pathname);
    if (fileMatch) {
      const relPath = fileMatch[1]!
        .split("/")
        .map((seg) => decodeURIComponent(seg))
        .join("/");
      if (req.method === "GET") {
        const buf = committedFiles.get(relPath);
        if (!buf) {
          sendJson(res, 404, { code: "not_found", message: relPath });
          return;
        }
        res.writeHead(200, { "Content-Type": "application/octet-stream" });
        res.end(buf);
        return;
      }
      if (req.method === "PUT") {
        const body = await readBody(req);
        stagedFiles.set(relPath, body);
        sendJson(res, 200, { ok: true, size_bytes: body.length });
        return;
      }
    }

    const commitMatch = /^\/v1\/sandbox-homes\/[^/]+\/sync\/commit$/.exec(url.pathname);
    if (commitMatch && req.method === "POST") {
      if (injectCommitError) {
        sendJson(res, injectCommitError.status, {
          code: injectCommitError.code,
          message: injectCommitError.message,
        });
        return;
      }
      const raw = await readBody(req);
      const body = JSON.parse(raw.toString("utf8")) as {
        base_version: number;
        ops: Array<{ op: "upsert" | "delete"; path: string; size_bytes: number; sha256?: string | null }>;
      };
      if (body.base_version !== version) {
        sendJson(res, 409, {
          code: "version_conflict",
          message: "stale base_version",
          current_version: version,
        });
        return;
      }
      version += 1;
      for (const op of body.ops) {
        seq += 1;
        if (op.op === "delete") {
          committedFiles.delete(op.path);
          stagedFiles.delete(op.path);
          history.push({
            seq,
            version,
            op: "delete",
            path: op.path,
            size_bytes: 0,
            sha256: null,
          });
        } else {
          const buf = stagedFiles.get(op.path) ?? committedFiles.get(op.path);
          if (!buf) {
            sendJson(res, 400, { code: "missing_upload", message: op.path });
            return;
          }
          committedFiles.set(op.path, Buffer.from(buf));
          stagedFiles.delete(op.path);
          history.push({
            seq,
            version,
            op: "upsert",
            path: op.path,
            size_bytes: buf.length,
            sha256: sha256(buf),
          });
        }
      }
      sendJson(res, 200, { version, applied: body.ops.length });
      return;
    }

    sendJson(res, 404, { code: "not_found", message: url.pathname });
  });

  function remoteUpsert(path: string, data: Buffer) {
    version += 1;
    seq += 1;
    committedFiles.set(path, Buffer.from(data));
    history.push({
      seq,
      version,
      op: "upsert",
      path,
      size_bytes: data.length,
      sha256: sha256(data),
    });
  }

  return new Promise<{
    baseUrl: string;
    committedFiles: Map<string, Buffer>;
    getVersion: () => number;
    remoteUpsert: (path: string, data: Buffer) => void;
    setCommitError: (err: { status: number; code: string; message: string } | null) => void;
    close: () => Promise<void>;
  }>((resolve) => {
    server.listen(0, "127.0.0.1", () => {
      const addr = server.address() as AddressInfo;
      resolve({
        baseUrl: `http://127.0.0.1:${addr.port}`,
        committedFiles,
        getVersion: () => version,
        remoteUpsert,
        setCommitError: (err) => {
          injectCommitError = err;
        },
        close: () =>
          new Promise<void>((done) => {
            server.close(() => done());
          }),
      });
    });
  });
}

function startFakeStrataServer() {
  const files = new Map<string, Buffer>();
  const extraEntries: StrataHomeTreeEntry[] = [];
  const sseClients = new Set<ServerResponse>();
  let eventId = 0;

  const server = createServer(async (req, res) => {
    const url = new URL(req.url ?? "/", "http://127.0.0.1");

    const treeMatch = /^\/v1\/sandboxes\/[^/]+\/home\/tree$/.exec(url.pathname);
    if (treeMatch && req.method === "GET") {
      const entries: StrataHomeTreeEntry[] = [
        ...[...files.entries()].map(([path, buf]) => ({
          path,
          type: "file",
          mode: 0o100644,
          size: buf.length,
          sha256: sha256(buf),
        })),
        ...extraEntries,
      ];
      sendJson(res, 200, { entries, next_cursor: "" });
      return;
    }

    const eventsMatch = /^\/v1\/sandboxes\/[^/]+\/home\/events$/.exec(url.pathname);
    if (eventsMatch && req.method === "GET") {
      res.writeHead(200, {
        "Content-Type": "text/event-stream",
        "Cache-Control": "no-cache",
        Connection: "keep-alive",
      });
      res.flushHeaders();
      sseClients.add(res);
      req.on("close", () => {
        sseClients.delete(res);
      });
      return;
    }

    const fileMatch = /^\/v1\/sandboxes\/[^/]+\/home\/files\/(.+)$/.exec(url.pathname);
    if (fileMatch) {
      const relPath = fileMatch[1]!
        .split("/")
        .map((seg) => decodeURIComponent(seg))
        .join("/");
      if (req.method === "GET") {
        const buf = files.get(relPath);
        if (!buf) {
          sendJson(res, 404, { code: "not_found", message: relPath });
          return;
        }
        res.writeHead(200, { "Content-Type": "application/octet-stream" });
        res.end(buf);
        return;
      }
      if (req.method === "PUT") {
        const body = await readBody(req);
        files.set(relPath, body);
        sendJson(res, 200, { ok: true });
        return;
      }
      if (req.method === "DELETE") {
        files.delete(relPath);
        res.writeHead(204);
        res.end();
        return;
      }
    }

    sendJson(res, 404, { code: "not_found", message: url.pathname });
  });

  function emitEvent(type: string, data: Record<string, unknown> = {}) {
    eventId += 1;
    const frame = `id: ${eventId}\nevent: ${type}\ndata: ${JSON.stringify({ type, ...data })}\n\n`;
    for (const client of sseClients) {
      client.write(frame);
    }
  }

  return new Promise<{
    baseUrl: string;
    files: Map<string, Buffer>;
    extraEntries: StrataHomeTreeEntry[];
    getSseClientCount: () => number;
    emitEvent: (type: string, data?: Record<string, unknown>) => void;
    close: () => Promise<void>;
  }>((resolve) => {
    server.listen(0, "127.0.0.1", () => {
      const addr = server.address() as AddressInfo;
      resolve({
        baseUrl: `http://127.0.0.1:${addr.port}`,
        files,
        extraEntries,
        getSseClientCount: () => sseClients.size,
        emitEvent,
        close: () =>
          new Promise<void>((done) => {
            for (const client of sseClients) {
              client.end();
            }
            sseClients.clear();
            server.close(() => done());
          }),
      });
    });
  });
}

describe("Phase H3 E2E two-way Home Sync (H032)", () => {
  const redisUrl = process.env.REDIS_URL ?? "redis://127.0.0.1:6379";
  let redis: Redis;
  let driveServer: Awaited<ReturnType<typeof startFakeDriveServer>>;
  let strataServer: Awaited<ReturnType<typeof startFakeStrataServer>>;

  beforeAll(async () => {
    redis = new Redis(redisUrl, { maxRetriesPerRequest: 2 });
    await redis.ping();
    driveServer = await startFakeDriveServer("svc-test-token");
    strataServer = await startFakeStrataServer();
  });

  afterAll(async () => {
    await driveServer.close();
    await strataServer.close();
    await redis.quit();
  });

  it("runs hydrate -> live push -> live pull -> conflict copy -> overflow resync with real Redis lock", async () => {
    const sandboxId = "sbx-h3-e2e";
    const ownerId = "user-h3";
    const drive = new HttpDriveSyncClient({
      baseUrl: driveServer.baseUrl,
      serviceToken: "svc-test-token",
    });
    const strata = new HttpStrataHomeClient({
      baseUrl: strataServer.baseUrl,
    });
    const lock = new RedisSandboxSyncLock(redis);
    const stateRepo = new InMemorySyncStateRepository();

    // 1. pre_start hydrate (Drive -> Strata)
    const initialApp = Buffer.from("console.log('v1');\n");
    driveServer.remoteUpsert("src/app.ts", initialApp);
    const hydrated = await hydrateSandboxHome(
      { drive, strata, lock, stateRepo },
      { sandboxId, ownerId },
    );
    expect(hydrated.upserted).toBe(1);
    expect(hydrated.currentVersion).toBe(1);
    expect(Buffer.compare(strataServer.files.get("src/app.ts")!, initialApp)).toBe(0);

    // 2. Live syncer: debounced push + periodic pull + conflict resolution + resync_required
    const conflicts: ConflictRecord[] = [];
    let flushCount = 0;
    let resyncCount = 0;

    const syncer = new LiveHomeSyncer({
      sandboxId,
      ownerId,
      drive,
      strata,
      lock,
      stateRepo,
      debounceMs: 30,
      drivePollIntervalMs: 250,
      resolveConflicts: true,
      onConflict: (rec) => {
        conflicts.push(rec);
      },
      onFlush: () => {
        flushCount += 1;
      },
      onResync: () => {
        resyncCount += 1;
      },
    });
    syncer.start();
    await waitFor(() => strataServer.getSseClientCount() > 0);

    try {
      // Live sandbox edit -> debounced SSE push to Drive
      const localEdit = Buffer.from("console.log('v2-local');\n");
      strataServer.files.set("src/local.ts", localEdit);
      strataServer.emitEvent("file_changed", { path: "src/local.ts" });
      strataServer.emitEvent("file_changed", { path: "src/local.ts" });

      await waitFor(() => driveServer.committedFiles.has("src/local.ts"));
      expect(flushCount).toBe(1);
      expect(Buffer.compare(driveServer.committedFiles.get("src/local.ts")!, localEdit)).toBe(0);

      // Concurrent Drive-side edit -> periodic poll pull to Strata
      const remoteOnly = Buffer.from("# Remote README\n");
      driveServer.remoteUpsert("README.md", remoteOnly);
      await waitFor(() => strataServer.files.has("README.md"));
      expect(Buffer.compare(strataServer.files.get("README.md")!, remoteOnly)).toBe(0);

      // Deliberate both_modified conflict on src/app.ts before next poll catches up
      const remoteApp = Buffer.from("console.log('v2-drive');\n");
      const sandboxApp = Buffer.from("console.log('v2-sandbox');\n");
      driveServer.remoteUpsert("src/app.ts", remoteApp);
      strataServer.files.set("src/app.ts", sandboxApp);
      strataServer.emitEvent("file_changed", { path: "src/app.ts" });

      await waitFor(() => conflicts.length === 1);
      const rec = conflicts[0]!;
      expect(rec.kind).toBe("both_modified");
      expect(rec.originalPath).toBe("src/app.ts");
      expect(rec.conflictPath.startsWith("src/app.conflict-")).toBe(true);
      expect(rec.conflictPath.endsWith(".ts")).toBe(true);

      // Both Drive and Strata preserve BOTH versions with zero silent overwrite
      expect(Buffer.compare(driveServer.committedFiles.get("src/app.ts")!, remoteApp)).toBe(0);
      expect(Buffer.compare(driveServer.committedFiles.get(rec.conflictPath)!, sandboxApp)).toBe(0);
      expect(Buffer.compare(strataServer.files.get("src/app.ts")!, remoteApp)).toBe(0);
      expect(Buffer.compare(strataServer.files.get(rec.conflictPath)!, sandboxApp)).toBe(0);

      // Overflow resync_required -> full reconcile catches up
      strataServer.files.delete("README.md");
      strataServer.emitEvent("resync_required", { reason: "queue_overflow" });
      await waitFor(() => resyncCount === 1 && strataServer.files.has("README.md"));
      expect(Buffer.compare(strataServer.files.get("README.md")!, remoteOnly)).toBe(0);
    } finally {
      await syncer.stop();
    }
  });

  it("enforces post_stop durability (507/503 fail loudly) and recovers cleanly", async () => {
    const sandboxId = "sbx-h3-durable";
    const ownerId = "user-h3";
    const drive = new HttpDriveSyncClient({
      baseUrl: driveServer.baseUrl,
      serviceToken: "svc-test-token",
    });
    const strata = new HttpStrataHomeClient({ baseUrl: strataServer.baseUrl });
    const lock = new RedisSandboxSyncLock(redis);
    const stateRepo = new InMemorySyncStateRepository();
    const startVer = driveServer.getVersion();
    await stateRepo.upsert(sandboxId, { driveBaseVersion: String(startVer), status: "idle" });

    const unsaved = Buffer.from("must survive quota error\n");
    strataServer.files.set("important.txt", unsaved);

    // 507 quota_exceeded -> post_stop MUST fail so Strata refuses to evict
    driveServer.setCommitError({
      status: 507,
      code: "quota_exceeded",
      message: "Drive quota full",
    });
    await expect(
      flushSandboxHome({ drive, strata, lock, stateRepo }, { sandboxId, ownerId }),
    ).rejects.toMatchObject({ status: 507, code: "quota_exceeded" });
    expect((await stateRepo.get(sandboxId))?.status).toBe("error");
    expect((await stateRepo.get(sandboxId))?.driveBaseVersion).toBe(String(startVer));

    // 503 transient failure -> still fails loudly, lock released
    driveServer.setCommitError({
      status: 503,
      code: "service_unavailable",
      message: "Drive temporarily unavailable",
    });
    await expect(
      flushSandboxHome({ drive, strata, lock, stateRepo }, { sandboxId, ownerId }),
    ).rejects.toMatchObject({ status: 503 });
    expect(await lock.acquire(sandboxId, 1_000)).not.toBeNull();

    // Once Drive recovers, post_stop succeeds and persists data durably
    driveServer.setCommitError(null);
    const ok = await flushSandboxHome({ drive, strata, lock, stateRepo }, { sandboxId, ownerId });
    expect(ok.committed).toBe(true);
    expect(ok.version).toBe(startVer + 1);
    expect((await stateRepo.get(sandboxId))?.status).toBe("idle");
    expect(Buffer.compare(driveServer.committedFiles.get("important.txt")!, unsaved)).toBe(0);
  });

  it("skips symlinks while syncing legitimate files and rejects ../escape entries", async () => {
    const sandboxId = "sbx-h3-sec";
    const ownerId = "user-h3";
    const drive = new HttpDriveSyncClient({
      baseUrl: driveServer.baseUrl,
      serviceToken: "svc-test-token",
    });
    const strata = new HttpStrataHomeClient({ baseUrl: strataServer.baseUrl });
    const lock = new RedisSandboxSyncLock(redis);
    const stateRepo = new InMemorySyncStateRepository();
    await stateRepo.upsert(sandboxId, {
      driveBaseVersion: String(driveServer.getVersion()),
      status: "idle",
    });

    // Legitimate file + symlinks (type & POSIX mode bit)
    const skipped: string[] = [];
    strataServer.extraEntries.push(
      { path: "escape-link", type: "symlink" },
      { path: "mode-link", type: "file", mode: 0o120777 },
    );
    const safeBytes = Buffer.from("safe content\n");
    strataServer.files.set("safe.txt", safeBytes);

    const res = await flushSandboxHome(
      {
        drive,
        strata,
        lock,
        stateRepo,
        onSkippedEntry: (e) => skipped.push(e.path),
      },
      { sandboxId, ownerId },
    );
    expect(res.committed).toBe(true);
    expect(skipped).toEqual(["escape-link", "mode-link"]);
    expect(driveServer.committedFiles.has("escape-link")).toBe(false);
    expect(driveServer.committedFiles.has("mode-link")).toBe(false);
    expect(Buffer.compare(driveServer.committedFiles.get("safe.txt")!, safeBytes)).toBe(0);

    // Traversal entry -> rejected with PATH_INVALID
    strataServer.extraEntries.push({ path: "../escape", type: "file", mode: 0o100644, size: 5 });
    await expect(
      flushSandboxHome({ drive, strata, lock, stateRepo }, { sandboxId, ownerId }),
    ).rejects.toMatchObject({ code: "PATH_INVALID" });
    strataServer.extraEntries.length = 0;
  });
});
