import { createHash } from "node:crypto";
import { describe, expect, it, vi } from "vitest";
import type { DriveSyncClient, StrataHomeClient, StrataHomeEvent } from "./clients.js";
import { LiveHomeSyncer } from "./live-sync.js";
import { InMemorySandboxSyncLock } from "./lock.js";
import { InMemorySyncStateRepository } from "./state.js";

function sha(buf: Buffer): string {
  return createHash("sha256").update(buf).digest("hex");
}

function makeEventStream(events: StrataHomeEvent[], signal?: AbortSignal): AsyncGenerator<StrataHomeEvent> {
  let idx = 0;
  return {
    async next() {
      if (signal?.aborted) {
        return { done: true as const, value: undefined };
      }
      if (idx < events.length) {
        const value = events[idx++]!;
        return { done: false as const, value };
      }
      await new Promise<void>((resolve) => {
        if (!signal || signal.aborted) {
          resolve();
          return;
        }
        signal.addEventListener("abort", () => resolve(), { once: true });
      });
      return { done: true as const, value: undefined };
    },
    async return() {
      return { done: true as const, value: undefined };
    },
    async throw(err: unknown) {
      throw err;
    },
    [Symbol.asyncIterator]() {
      return this;
    },
  } as AsyncGenerator<StrataHomeEvent>;
}

describe("LiveHomeSyncer (H029)", () => {
  it("debounces a burst of 5 local edits into a single Drive flush", async () => {
    const fileBuf = Buffer.from("burst-final");
    const commitChanges = vi.fn(async () => ({ version: 1, applied: 1 }));
    const drive = {
      getChanges: vi.fn(async () => ({ current_version: 0, changes: [], next_cursor: null })),
      uploadFile: vi.fn(async () => {}),
      downloadFile: vi.fn(),
      commitChanges,
    } as unknown as DriveSyncClient;

    const strata = {
      listTree: vi.fn(async () => [{ path: "main.ts", type: "file", size: fileBuf.length }]),
      getFile: vi.fn(async () => fileBuf),
      putFile: vi.fn(),
      deleteFile: vi.fn(),
      streamHomeEvents: vi.fn((_id: string, signal?: AbortSignal) =>
        makeEventStream(
          Array.from({ length: 5 }, (_, i) => ({ type: "modified", path: "main.ts", id: String(i) })),
          signal,
        ),
      ),
    } as unknown as StrataHomeClient;

    const flushes: number[] = [];
    const syncer = new LiveHomeSyncer({
      sandboxId: "sbx_live",
      ownerId: "u_1",
      drive,
      strata,
      lock: new InMemorySandboxSyncLock(),
      stateRepo: new InMemorySyncStateRepository(),
      debounceMs: 60,
      drivePollIntervalMs: 60_000,
      onFlush: (r) => flushes.push(r.version),
    });

    syncer.start();
    await vi.waitFor(() => expect(flushes).toEqual([1]), { timeout: 2_000 });
    await syncer.stop();

    expect(commitChanges).toHaveBeenCalledTimes(1);
    expect(syncer.isRunning()).toBe(false);
  });

  it("pulls Drive-side updates when remote version advances", async () => {
    const remoteFile = Buffer.from("from-drive");
    const drive = {
      getChanges: vi.fn(async () => ({
        current_version: 2,
        changes: [
          { seq: 1, version: 2, op: "upsert", path: "README.md", size_bytes: remoteFile.length, sha256: sha(remoteFile) },
        ],
        next_cursor: null,
      })),
      downloadFile: vi.fn(async () => remoteFile),
      uploadFile: vi.fn(),
      commitChanges: vi.fn(),
    } as unknown as DriveSyncClient;

    const putFile = vi.fn(async () => {});
    const strata = {
      listTree: vi.fn(async () => []),
      getFile: vi.fn(),
      putFile,
      deleteFile: vi.fn(),
      streamHomeEvents: vi.fn((_id: string, signal?: AbortSignal) => makeEventStream([], signal)),
    } as unknown as StrataHomeClient;

    const stateRepo = new InMemorySyncStateRepository();
    await stateRepo.upsert("sbx_pull", { driveBaseVersion: "1", status: "idle" });

    let pulled = false;
    const syncer = new LiveHomeSyncer({
      sandboxId: "sbx_pull",
      ownerId: "u_1",
      drive,
      strata,
      lock: new InMemorySandboxSyncLock(),
      stateRepo,
      drivePollIntervalMs: 30,
      onHydrate: () => {
        pulled = true;
      },
    });

    syncer.start();
    await vi.waitFor(() => expect(pulled).toBe(true), { timeout: 2_000 });
    await syncer.stop();

    expect(putFile).toHaveBeenCalledWith("sbx_pull", "README.md", remoteFile);
    expect((await stateRepo.get("sbx_pull"))?.driveBaseVersion).toBe("2");
  });

  it("triggers full reconcile on resync_required overflow and shuts down promptly", async () => {
    let resynced = false;
    const drive = {
      getChanges: vi.fn(async () => ({ current_version: 1, changes: [], next_cursor: null })),
      downloadFile: vi.fn(),
      uploadFile: vi.fn(),
      commitChanges: vi.fn(),
    } as unknown as DriveSyncClient;

    const strata = {
      listTree: vi.fn(async () => []),
      getFile: vi.fn(),
      putFile: vi.fn(),
      deleteFile: vi.fn(),
      streamHomeEvents: vi.fn((_id: string, signal?: AbortSignal) =>
        makeEventStream([{ type: "resync_required" }], signal),
      ),
    } as unknown as StrataHomeClient;

    const syncer = new LiveHomeSyncer({
      sandboxId: "sbx_ovf",
      ownerId: "u_1",
      drive,
      strata,
      lock: new InMemorySandboxSyncLock(),
      stateRepo: new InMemorySyncStateRepository(),
      drivePollIntervalMs: 60_000,
      onResync: () => {
        resynced = true;
      },
    });

    const ac = new AbortController();
    syncer.start(ac.signal);
    await vi.waitFor(() => expect(resynced).toBe(true), { timeout: 2_000 });

    const t0 = Date.now();
    ac.abort();
    await syncer.stop();
    expect(Date.now() - t0).toBeLessThan(500);
    expect(syncer.isRunning()).toBe(false);
  });
});
