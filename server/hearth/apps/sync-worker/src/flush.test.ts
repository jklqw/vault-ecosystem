import { createHash } from "node:crypto";
import { describe, expect, it, vi } from "vitest";
import { SyncClientError, type DriveSyncClient, type StrataHomeClient } from "./clients.js";
import { flushSandboxHome } from "./flush.js";
import { InMemorySandboxSyncLock } from "./lock.js";
import { InMemorySyncStateRepository } from "./state.js";

function sha(buf: Buffer): string {
  return createHash("sha256").update(buf).digest("hex");
}

describe("flushSandboxHome (H028 — post_stop durability)", () => {
  it("uploads changed files, skips symlinks, commits deletions atomically, and advances version", async () => {
    const sameContent = Buffer.from("unchanged");
    const newContent = Buffer.from("print('updated')\n");

    const drive = {
      getChanges: vi.fn(async () => ({
        current_version: 2,
        changes: [
          { seq: 1, version: 1, op: "upsert", path: "same.txt", size_bytes: sameContent.length, sha256: sha(sameContent) },
          { seq: 2, version: 2, op: "upsert", path: "deleted.txt", size_bytes: 5, sha256: sha(Buffer.from("12345")) },
        ],
        next_cursor: null,
      })),
      downloadFile: vi.fn(),
      uploadFile: vi.fn(async () => {}),
      commitChanges: vi.fn(async () => ({ version: 3, applied: 2 })),
    } as unknown as DriveSyncClient;

    const strata = {
      listTree: vi.fn(async () => [
        { path: "same.txt", type: "file", size: sameContent.length, sha256: sha(sameContent) },
        { path: "app.py", type: "file", size: newContent.length },
        { path: "escape-link", type: "symlink" },
      ]),
      getFile: vi.fn(async () => newContent),
      putFile: vi.fn(),
      deleteFile: vi.fn(),
      streamHomeEvents: vi.fn(),
    } as unknown as StrataHomeClient;

    const lock = new InMemorySandboxSyncLock();
    const stateRepo = new InMemorySyncStateRepository();
    await stateRepo.upsert("sbx_1", { driveBaseVersion: "2", status: "idle" });

    const res = await flushSandboxHome(
      { drive, strata, lock, stateRepo },
      { sandboxId: "sbx_1", ownerId: "u_1" },
    );

    expect(res).toEqual({
      sandboxId: "sbx_1",
      baseVersion: 2,
      version: 3,
      upserted: 1,
      deleted: 1,
      committed: true,
    });
    expect(drive.uploadFile).toHaveBeenCalledTimes(1);
    expect(drive.uploadFile).toHaveBeenCalledWith("sbx_1", "u_1", "app.py", newContent);
    expect(drive.commitChanges).toHaveBeenCalledWith("sbx_1", "u_1", 2, [
      { op: "upsert", path: "app.py", size_bytes: newContent.length, sha256: sha(newContent) },
      { op: "delete", path: "deleted.txt", size_bytes: 0 },
    ]);
    expect((await stateRepo.get("sbx_1"))?.driveBaseVersion).toBe("3");
  });

  it("performs no-op flush without calling commitChanges when nothing changed", async () => {
    const content = Buffer.from("ok");
    const drive = {
      getChanges: vi.fn(async () => ({
        current_version: 1,
        changes: [
          { seq: 1, version: 1, op: "upsert", path: "a.txt", size_bytes: content.length, sha256: sha(content) },
        ],
        next_cursor: null,
      })),
      uploadFile: vi.fn(),
      commitChanges: vi.fn(),
      downloadFile: vi.fn(),
    } as unknown as DriveSyncClient;
    const strata = {
      listTree: vi.fn(async () => [{ path: "a.txt", type: "file", size: content.length, sha256: sha(content) }]),
      getFile: vi.fn(),
      putFile: vi.fn(),
      deleteFile: vi.fn(),
      streamHomeEvents: vi.fn(),
    } as unknown as StrataHomeClient;

    const stateRepo = new InMemorySyncStateRepository();
    await stateRepo.upsert("sbx_noop", { driveBaseVersion: "1", status: "idle" });

    const res = await flushSandboxHome(
      { drive, strata, lock: new InMemorySandboxSyncLock(), stateRepo },
      { sandboxId: "sbx_noop", ownerId: "u_1" },
    );
    expect(res.committed).toBe(false);
    expect(drive.commitChanges).not.toHaveBeenCalled();
    expect((await stateRepo.get("sbx_noop"))?.status).toBe("idle");
  });

  it.each([
    [507, "quota_exceeded"],
    [409, "version_conflict"],
  ] as const)("throws on Drive %i %s so post_stop never evicts unsaved data", async (status, code) => {
    const drive = {
      getChanges: vi.fn(async () => ({ current_version: 0, changes: [], next_cursor: null })),
      uploadFile: vi.fn(async () => {}),
      commitChanges: vi.fn(async () => {
        throw new SyncClientError(status, code, "commit rejected");
      }),
      downloadFile: vi.fn(),
    } as unknown as DriveSyncClient;
    const strata = {
      listTree: vi.fn(async () => [{ path: "work.txt", type: "file", size: 4 }]),
      getFile: vi.fn(async () => Buffer.from("data")),
      putFile: vi.fn(),
      deleteFile: vi.fn(),
      streamHomeEvents: vi.fn(),
    } as unknown as StrataHomeClient;

    const lock = new InMemorySandboxSyncLock();
    const stateRepo = new InMemorySyncStateRepository();

    await expect(
      flushSandboxHome({ drive, strata, lock, stateRepo }, { sandboxId: "sbx_fail", ownerId: "u_1" }),
    ).rejects.toMatchObject({ status, code });

    expect((await stateRepo.get("sbx_fail"))?.status).toBe("error");
    expect(await lock.acquire("sbx_fail", 1_000)).not.toBeNull();
  });
});
