import { describe, expect, it, vi } from "vitest";
import {
  HttpDriveSyncClient,
  HttpStrataHomeClient,
  SyncClientError,
  type DriveSyncClient,
  type StrataHomeClient,
} from "./clients.js";
import { flushSandboxHome } from "./flush.js";
import { hydrateSandboxHome } from "./hydrate.js";
import { InMemorySandboxSyncLock } from "./lock.js";
import {
  assertSafeSyncPath,
  isSymlinkEntry,
  SyncSecurityError,
} from "./security.js";
import { InMemorySyncStateRepository } from "./state.js";

describe("sync security guards (H031)", () => {
  it.each([
    "",
    "../etc/passwd",
    "a/../../b",
    "/etc/shadow",
    "a\\b",
    "C:\\Windows\\win.ini",
    "foo\0bar",
    "foo\nbar",
    "./dotfile",
    "a/./b",
    "a//b",
    "trailing/",
    "%2e%2e/secret",
    "%2E%2E/secret",
    "a%2f..%2fb",
    "a%5cb",
    "%252e%252e/double",
    "a".repeat(1025),
    Array.from({ length: 33 }, (_, i) => `d${i}`).join("/"),
  ])("rejects unsafe path: %j", (badPath) => {
    expect(() => assertSafeSyncPath(badPath)).toThrow(SyncSecurityError);
    try {
      assertSafeSyncPath(badPath);
    } catch (err) {
      expect(err).toBeInstanceOf(SyncSecurityError);
      expect((err as SyncSecurityError).code).toBe("PATH_INVALID");
    }
  });

  it.each([
    "src/app.ts",
    ".bashrc",
    ".vscode/settings.json",
    "Makefile",
    "a/b/c.tar.gz",
    "dir/my file (1).ts",
  ])("accepts safe path: %j", (goodPath) => {
    expect(assertSafeSyncPath(goodPath)).toBe(goodPath);
  });

  it("detects symlinks by type or POSIX mode bits", () => {
    expect(isSymlinkEntry({ type: "symlink" })).toBe(true);
    expect(isSymlinkEntry({ type: "file", mode: 0o120777 })).toBe(true);
    expect(isSymlinkEntry({ type: "file", mode: 0o100644 })).toBe(false);
    expect(isSymlinkEntry({ type: "dir", mode: 0o040755 })).toBe(false);
  });

  it("rejects traversal paths in hydrateSandboxHome before mutating Strata", async () => {
    const drive = {
      getChanges: vi.fn(async () => ({
        current_version: 1,
        changes: [
          { seq: 1, version: 1, op: "upsert", path: "ok.txt", size_bytes: 2, sha256: null },
          { seq: 2, version: 1, op: "upsert", path: "../etc/passwd", size_bytes: 5, sha256: null },
        ],
        next_cursor: null,
      })),
      downloadFile: vi.fn(async () => Buffer.from("ok")),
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

    await expect(
      hydrateSandboxHome({ drive, strata, lock, stateRepo }, { sandboxId: "sbx", ownerId: "u1" }),
    ).rejects.toMatchObject({ code: "PATH_INVALID" });

    expect(strata.putFile).not.toHaveBeenCalled();
    expect(drive.downloadFile).not.toHaveBeenCalled();
    expect((await stateRepo.get("sbx"))?.status).toBe("error");
    expect(await lock.acquire("sbx", 1000)).not.toBeNull();
  });

  it("enforces file size, file count, and total byte caps in hydrateSandboxHome", async () => {
    const makeDrive = (changes: Array<{ path: string; size_bytes: number }>, bodySize?: number) =>
      ({
        getChanges: vi.fn(async () => ({
          current_version: 1,
          changes: changes.map((c, idx) => ({
            seq: idx + 1,
            version: 1,
            op: "upsert",
            path: c.path,
            size_bytes: c.size_bytes,
            sha256: null,
          })),
          next_cursor: null,
        })),
        downloadFile: vi.fn(async () => Buffer.alloc(bodySize ?? 1)),
        uploadFile: vi.fn(),
        commitChanges: vi.fn(),
      }) as unknown as DriveSyncClient;
    const strata = {
      listTree: vi.fn(),
      getFile: vi.fn(),
      putFile: vi.fn(),
      deleteFile: vi.fn(),
      streamHomeEvents: vi.fn(),
    } as unknown as StrataHomeClient;

    // File too large by metadata
    await expect(
      hydrateSandboxHome(
        {
          drive: makeDrive([{ path: "big.bin", size_bytes: 2048 }]),
          strata,
          lock: new InMemorySandboxSyncLock(),
          stateRepo: new InMemorySyncStateRepository(),
          limits: { maxFileSizeBytes: 1024 },
        },
        { sandboxId: "s1", ownerId: "u1" },
      ),
    ).rejects.toMatchObject({ code: "FILE_TOO_LARGE" });

    // File too large by actual downloaded body (dishonest metadata)
    await expect(
      hydrateSandboxHome(
        {
          drive: makeDrive([{ path: "sneaky.bin", size_bytes: 10 }], 2048),
          strata,
          lock: new InMemorySandboxSyncLock(),
          stateRepo: new InMemorySyncStateRepository(),
          limits: { maxFileSizeBytes: 1024 },
        },
        { sandboxId: "s2", ownerId: "u1" },
      ),
    ).rejects.toMatchObject({ code: "FILE_TOO_LARGE" });

    // File count exceeded
    await expect(
      hydrateSandboxHome(
        {
          drive: makeDrive([
            { path: "a.txt", size_bytes: 1 },
            { path: "b.txt", size_bytes: 1 },
          ]),
          strata,
          lock: new InMemorySandboxSyncLock(),
          stateRepo: new InMemorySyncStateRepository(),
          limits: { maxFilesPerSync: 1 },
        },
        { sandboxId: "s3", ownerId: "u1" },
      ),
    ).rejects.toMatchObject({ code: "FILE_COUNT_EXCEEDED" });

    // Total bytes exceeded
    await expect(
      hydrateSandboxHome(
        {
          drive: makeDrive([
            { path: "a.txt", size_bytes: 60 },
            { path: "b.txt", size_bytes: 60 },
          ]),
          strata,
          lock: new InMemorySandboxSyncLock(),
          stateRepo: new InMemorySyncStateRepository(),
          limits: { maxTotalSyncBytes: 100 },
        },
        { sandboxId: "s4", ownerId: "u1" },
      ),
    ).rejects.toMatchObject({ code: "QUOTA_EXCEEDED" });

    expect(strata.putFile).not.toHaveBeenCalled();
  });

  it("never follows or uploads symlinks (by type or mode bit) during flushSandboxHome", async () => {
    const skipped: Array<{ path: string; reason: string }> = [];
    const drive = {
      getChanges: vi.fn(async () => ({ current_version: 0, changes: [], next_cursor: null })),
      downloadFile: vi.fn(),
      uploadFile: vi.fn(async () => {}),
      commitChanges: vi.fn(async () => ({ version: 1, applied: 1 })),
    } as unknown as DriveSyncClient;
    const strata = {
      listTree: vi.fn(async () => [
        { path: "link-by-type", type: "symlink" },
        { path: "link-by-mode", type: "file", mode: 0o120777 },
        { path: "safe.txt", type: "file", mode: 0o100644, size: 4 },
      ]),
      getFile: vi.fn(async (_id, relPath) => {
        if (relPath !== "safe.txt") throw new Error("must not read symlink!");
        return Buffer.from("safe");
      }),
      putFile: vi.fn(),
      deleteFile: vi.fn(),
      streamHomeEvents: vi.fn(),
    } as unknown as StrataHomeClient;

    const res = await flushSandboxHome(
      {
        drive,
        strata,
        lock: new InMemorySandboxSyncLock(),
        stateRepo: new InMemorySyncStateRepository(),
        onSkippedEntry: (e) => skipped.push(e),
      },
      { sandboxId: "sbx_sym", ownerId: "u1" },
    );

    expect(res.upserted).toBe(1);
    expect(strata.getFile).toHaveBeenCalledTimes(1);
    expect(strata.getFile).toHaveBeenCalledWith("sbx_sym", "safe.txt");
    expect(drive.uploadFile).toHaveBeenCalledTimes(1);
    expect(skipped).toEqual([
      { path: "link-by-type", reason: "symlink" },
      { path: "link-by-mode", reason: "symlink" },
    ]);
  });

  it("rejects traversal, oversized files, count limits, and 507 quota_exceeded in flushSandboxHome without partial uploads", async () => {
    const drive = {
      getChanges: vi.fn(async () => ({ current_version: 0, changes: [], next_cursor: null })),
      downloadFile: vi.fn(),
      uploadFile: vi.fn(async () => {}),
      commitChanges: vi.fn(async () => {
        throw new SyncClientError(507, "quota_exceeded", "over quota");
      }),
    } as unknown as DriveSyncClient;

    // Traversal
    await expect(
      flushSandboxHome(
        {
          drive,
          strata: {
            listTree: vi.fn(async () => [
              { path: "ok.txt", type: "file", size: 2 },
              { path: "%2e%2e/secret", type: "file", size: 5 },
            ]),
            getFile: vi.fn(async () => Buffer.from("ok")),
            putFile: vi.fn(),
            deleteFile: vi.fn(),
            streamHomeEvents: vi.fn(),
          } as unknown as StrataHomeClient,
          lock: new InMemorySandboxSyncLock(),
          stateRepo: new InMemorySyncStateRepository(),
        },
        { sandboxId: "f1", ownerId: "u1" },
      ),
    ).rejects.toMatchObject({ code: "PATH_INVALID" });
    expect(drive.uploadFile).not.toHaveBeenCalled();

    // Oversized file
    await expect(
      flushSandboxHome(
        {
          drive,
          strata: {
            listTree: vi.fn(async () => [{ path: "huge.bin", type: "file", size: 5000 }]),
            getFile: vi.fn(),
            putFile: vi.fn(),
            deleteFile: vi.fn(),
            streamHomeEvents: vi.fn(),
          } as unknown as StrataHomeClient,
          lock: new InMemorySandboxSyncLock(),
          stateRepo: new InMemorySyncStateRepository(),
          limits: { maxFileSizeBytes: 1024 },
        },
        { sandboxId: "f2", ownerId: "u1" },
      ),
    ).rejects.toMatchObject({ code: "FILE_TOO_LARGE" });

    // File count exceeded
    await expect(
      flushSandboxHome(
        {
          drive,
          strata: {
            listTree: vi.fn(async () => [
              { path: "a.txt", type: "file", size: 1 },
              { path: "b.txt", type: "file", size: 1 },
            ]),
            getFile: vi.fn(async () => Buffer.from("x")),
            putFile: vi.fn(),
            deleteFile: vi.fn(),
            streamHomeEvents: vi.fn(),
          } as unknown as StrataHomeClient,
          lock: new InMemorySandboxSyncLock(),
          stateRepo: new InMemorySyncStateRepository(),
          limits: { maxFilesPerSync: 1 },
        },
        { sandboxId: "f3", ownerId: "u1" },
      ),
    ).rejects.toMatchObject({ code: "FILE_COUNT_EXCEEDED" });

    // Total bytes exceeded before upload
    await expect(
      flushSandboxHome(
        {
          drive,
          strata: {
            listTree: vi.fn(async () => [
              { path: "a.txt", type: "file", size: 60 },
              { path: "b.txt", type: "file", size: 60 },
            ]),
            getFile: vi.fn(async () => Buffer.alloc(60)),
            putFile: vi.fn(),
            deleteFile: vi.fn(),
            streamHomeEvents: vi.fn(),
          } as unknown as StrataHomeClient,
          lock: new InMemorySandboxSyncLock(),
          stateRepo: new InMemorySyncStateRepository(),
          limits: { maxTotalSyncBytes: 100 },
        },
        { sandboxId: "f4", ownerId: "u1" },
      ),
    ).rejects.toMatchObject({ code: "QUOTA_EXCEEDED" });
    expect(drive.uploadFile).not.toHaveBeenCalled();

    // Upstream 507 quota_exceeded propagates cleanly and releases lock
    const lock = new InMemorySandboxSyncLock();
    const stateRepo = new InMemorySyncStateRepository();
    await expect(
      flushSandboxHome(
        {
          drive,
          strata: {
            listTree: vi.fn(async () => [{ path: "a.txt", type: "file", size: 2 }]),
            getFile: vi.fn(async () => Buffer.from("hi")),
            putFile: vi.fn(),
            deleteFile: vi.fn(),
            streamHomeEvents: vi.fn(),
          } as unknown as StrataHomeClient,
          lock,
          stateRepo,
        },
        { sandboxId: "f5", ownerId: "u1" },
      ),
    ).rejects.toMatchObject({ status: 507, code: "quota_exceeded" });
    expect((await stateRepo.get("f5"))?.status).toBe("error");
    expect(await lock.acquire("f5", 1000)).not.toBeNull();
  });

  it("blocks traversal paths in HttpDriveSyncClient and HttpStrataHomeClient before calling fetch", async () => {
    const mockFetch = vi.fn();
    const drive = new HttpDriveSyncClient({
      baseUrl: "http://127.0.0.1:9",
      serviceToken: "tok",
      fetchImpl: mockFetch,
    });
    const strata = new HttpStrataHomeClient({
      baseUrl: "http://127.0.0.1:9",
      fetchImpl: mockFetch,
    });

    await expect(drive.downloadFile("s1", "u1", "../secret")).rejects.toMatchObject({
      code: "PATH_INVALID",
    });
    await expect(drive.uploadFile("s1", "u1", "a\\b", Buffer.from("x"))).rejects.toMatchObject({
      code: "PATH_INVALID",
    });
    await expect(strata.getFile("s1", "/etc/passwd")).rejects.toMatchObject({
      code: "PATH_INVALID",
    });
    await expect(strata.putFile("s1", "x\0y", Buffer.from("x"))).rejects.toMatchObject({
      code: "PATH_INVALID",
    });
    await expect(strata.deleteFile("s1", "%2e%2e/foo")).rejects.toMatchObject({
      code: "PATH_INVALID",
    });
    expect(mockFetch).not.toHaveBeenCalled();
  });
});
