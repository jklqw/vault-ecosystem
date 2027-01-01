import { describe, expect, it, vi } from "vitest";
import type { DriveSyncClient, StrataHomeClient } from "./clients.js";
import { hydrateSandboxHome } from "./hydrate.js";
import { InMemorySandboxSyncLock } from "./lock.js";
import { InMemorySyncStateRepository } from "./state.js";

describe("hydrateSandboxHome (H027 — pre_start hydration)", () => {
  it("handles brand-new empty sandbox cleanly at version 0", async () => {
    const drive = {
      getChanges: vi.fn(async () => ({ current_version: 0, changes: [], next_cursor: null })),
      downloadFile: vi.fn(),
      uploadFile: vi.fn(),
      commitChanges: vi.fn(),
    } as unknown as DriveSyncClient;
    const strata = {
      listTree: vi.fn(),
      getFile: vi.fn(),
      putFile: vi.fn(),
      deleteFile: vi.fn(),
      streamHomeEvents: vi.fn(),
    } as unknown as StrataHomeClient;
    const lock = new InMemorySandboxSyncLock();
    const stateRepo = new InMemorySyncStateRepository();

    const res = await hydrateSandboxHome(
      { drive, strata, lock, stateRepo },
      { sandboxId: "sbx_new", ownerId: "u_1" },
    );

    expect(res).toEqual({
      sandboxId: "sbx_new",
      baseVersion: 0,
      currentVersion: 0,
      upserted: 0,
      deleted: 0,
    });
    const state = await stateRepo.get("sbx_new");
    expect(state?.status).toBe("idle");
    expect(state?.driveBaseVersion).toBe("0");
    expect(state?.lastHydratedAt).not.toBeNull();
  });

  it("applies incremental deltas from version N -> M, collapses edits, and deletes files", async () => {
    const files = new Map<string, Buffer>([
      ["src/app.ts", Buffer.from("console.log('v2')")],
    ]);
    const drive = {
      getChanges: vi
        .fn()
        .mockResolvedValueOnce({
          current_version: 3,
          changes: [
            { seq: 1, version: 1, op: "upsert", path: "old.txt", size_bytes: 1, sha256: "a".repeat(64) },
            { seq: 2, version: 2, op: "upsert", path: "src/app.ts", size_bytes: 10, sha256: "b".repeat(64) },
          ],
          next_cursor: "2",
        })
        .mockResolvedValueOnce({
          current_version: 3,
          changes: [
            { seq: 3, version: 3, op: "upsert", path: "src/app.ts", size_bytes: 17, sha256: "c".repeat(64) },
            { seq: 4, version: 3, op: "delete", path: "obsolete.md", size_bytes: 0, sha256: null },
          ],
          next_cursor: null,
        }),
      downloadFile: vi.fn(async (_s, _o, p: string) => files.get(p)!),
      uploadFile: vi.fn(),
      commitChanges: vi.fn(),
    } as unknown as DriveSyncClient;

    const putFile = vi.fn(async () => {});
    const deleteFile = vi.fn(async () => {});
    const strata = {
      putFile,
      deleteFile,
      listTree: vi.fn(),
      getFile: vi.fn(),
      streamHomeEvents: vi.fn(),
    } as unknown as StrataHomeClient;

    const lock = new InMemorySandboxSyncLock();
    const stateRepo = new InMemorySyncStateRepository();
    await stateRepo.upsert("sbx_1", { driveBaseVersion: "1", status: "idle" });

    const res = await hydrateSandboxHome(
      { drive, strata, lock, stateRepo },
      { sandboxId: "sbx_1", ownerId: "u_1" },
    );

    expect(res).toEqual({
      sandboxId: "sbx_1",
      baseVersion: 1,
      currentVersion: 3,
      upserted: 1,
      deleted: 1,
    });
    expect(putFile).toHaveBeenCalledTimes(1);
    expect(putFile).toHaveBeenCalledWith("sbx_1", "src/app.ts", files.get("src/app.ts"));
    expect(deleteFile).toHaveBeenCalledWith("sbx_1", "obsolete.md");
    expect((await stateRepo.get("sbx_1"))?.driveBaseVersion).toBe("3");
  });

  it("marks error state, redacts bearer tokens, and releases lock on failure", async () => {
    const drive = {
      getChanges: vi.fn(async () => {
        throw new Error("upstream failed with Bearer secret-tok-123");
      }),
      downloadFile: vi.fn(),
      uploadFile: vi.fn(),
      commitChanges: vi.fn(),
    } as unknown as DriveSyncClient;
    const strata = {
      putFile: vi.fn(),
      deleteFile: vi.fn(),
      listTree: vi.fn(),
      getFile: vi.fn(),
      streamHomeEvents: vi.fn(),
    } as unknown as StrataHomeClient;
    const lock = new InMemorySandboxSyncLock();
    const stateRepo = new InMemorySyncStateRepository();

    await expect(
      hydrateSandboxHome({ drive, strata, lock, stateRepo }, { sandboxId: "sbx_err", ownerId: "u_1" }),
    ).rejects.toThrow("upstream failed");

    const state = await stateRepo.get("sbx_err");
    expect(state?.status).toBe("error");
    expect(state?.lastError).not.toContain("secret-tok-123");
    expect(state?.lastError).toContain("[redacted]");

    // Lock was cleanly released.
    const tok = await lock.acquire("sbx_err", 1_000);
    expect(tok).not.toBeNull();
  });
});
