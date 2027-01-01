import { createHash } from "node:crypto";
import { describe, expect, it } from "vitest";
import {
  SyncClientError,
  type DriveCommitOp,
  type DriveSyncChange,
  type DriveSyncClient,
  type StrataHomeClient,
} from "./clients.js";
import {
  formatConflictCopyPath,
  resolveSyncConflict,
  type ConflictRecord,
} from "./conflict.js";
import { flushSandboxHome } from "./flush.js";
import { InMemorySandboxSyncLock } from "./lock.js";
import { InMemorySyncStateRepository } from "./state.js";

function sha256(buf: Buffer): string {
  return createHash("sha256").update(buf).digest("hex");
}

function createFakeDrive(initial: {
  version: number;
  files: Record<string, Buffer>;
  history: DriveSyncChange[];
}) {
  let version = initial.version;
  const committedFiles = new Map<string, Buffer>(
    Object.entries(initial.files).map(([k, v]) => [k, Buffer.from(v)]),
  );
  const stagedFiles = new Map<string, Buffer>();
  const history: DriveSyncChange[] = [...initial.history];
  let seq = history.length;

  const client: DriveSyncClient = {
    async getChanges(_sandboxId, _ownerId, cursor = 0, limit = 100) {
      const slice = history.filter((c) => c.seq > cursor).slice(0, limit);
      const last = slice.at(-1);
      const hasMore = history.some((c) => c.seq > (last?.seq ?? cursor));
      return {
        current_version: version,
        changes: slice,
        next_cursor: hasMore && last ? String(last.seq) : null,
      };
    },
    async downloadFile(_sandboxId, _ownerId, relPath) {
      const data = committedFiles.get(relPath);
      if (!data) throw new SyncClientError(404, "not_found", relPath);
      return Buffer.from(data);
    },
    async uploadFile(_sandboxId, _ownerId, relPath, data) {
      stagedFiles.set(relPath, Buffer.from(data));
    },
    async commitChanges(_sandboxId, _ownerId, baseVersion, ops: DriveCommitOp[]) {
      if (baseVersion !== version) {
        throw new SyncClientError(409, "version_conflict", "stale base_version", {
          currentVersion: version,
        });
      }
      version += 1;
      for (const op of ops) {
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
            throw new SyncClientError(400, "missing_upload", `missing staged file ${op.path}`);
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
      return { version, applied: ops.length };
    },
  };

  function remoteEdit(path: string, data: Buffer) {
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

  function remoteDelete(path: string) {
    version += 1;
    seq += 1;
    committedFiles.delete(path);
    history.push({
      seq,
      version,
      op: "delete",
      path,
      size_bytes: 0,
      sha256: null,
    });
  }

  return {
    client,
    committedFiles,
    getVersion: () => version,
    remoteEdit,
    remoteDelete,
  };
}

function createFakeStrata(initial: Record<string, Buffer>) {
  const files = new Map<string, Buffer>(
    Object.entries(initial).map(([k, v]) => [k, Buffer.from(v)]),
  );
  const client: StrataHomeClient = {
    async listTree() {
      return [...files.entries()].map(([path, buf]) => ({
        path,
        type: "file",
        size: buf.length,
        sha256: sha256(buf),
      }));
    },
    async getFile(_sandboxId, relPath) {
      const buf = files.get(relPath);
      if (!buf) throw new SyncClientError(404, "not_found", relPath);
      return Buffer.from(buf);
    },
    async putFile(_sandboxId, relPath, data) {
      files.set(relPath, Buffer.from(data));
    },
    async deleteFile(_sandboxId, relPath) {
      files.delete(relPath);
    },
    async *streamHomeEvents() {
      // unused
    },
  };
  return { client, files };
}

describe("formatConflictCopyPath", () => {
  const fixedDate = new Date("2026-12-25T16:00:00Z");

  it("preserves directory and extension for nested files", () => {
    expect(formatConflictCopyPath("src/app.ts", fixedDate, "a1b2")).toBe(
      "src/app.conflict-20261225-160000-a1b2.ts",
    );
  });

  it("handles dotfiles without extension", () => {
    expect(formatConflictCopyPath(".bashrc", fixedDate, "c3d4")).toBe(
      ".bashrc.conflict-20261225-160000-c3d4",
    );
  });

  it("handles files with no extension", () => {
    expect(formatConflictCopyPath("Makefile", fixedDate, "e5f6")).toBe(
      "Makefile.conflict-20261225-160000-e5f6",
    );
  });

  it("handles nested dotfiles with extension", () => {
    expect(formatConflictCopyPath(".vscode/settings.json", fixedDate, "1234")).toBe(
      ".vscode/settings.conflict-20261225-160000-1234.json",
    );
  });

  it("handles root dotfiles with secondary extension", () => {
    expect(formatConflictCopyPath(".env.local", fixedDate, "99aa")).toBe(
      ".env.conflict-20261225-160000-99aa.local",
    );
  });
});

describe("resolveSyncConflict", () => {
  const fixedDate = new Date("2026-12-25T16:00:00Z");

  it("preserves both versions on both_modified conflict (never silent overwrite)", async () => {
    const base = Buffer.from("v1 base");
    const drive = createFakeDrive({
      version: 1,
      files: { "src/app.ts": base },
      history: [{ seq: 1, version: 1, op: "upsert", path: "src/app.ts", size_bytes: base.length, sha256: sha256(base) }],
    });
    const remoteBytes = Buffer.from("v2 from Drive");
    drive.remoteEdit("src/app.ts", remoteBytes);
    const localBytes = Buffer.from("v2 from Sandbox");
    const strata = createFakeStrata({ "src/app.ts": localBytes });

    const records: ConflictRecord[] = [];
    const res = await resolveSyncConflict({
      drive: drive.client,
      strata: strata.client,
      sandboxId: "sbx-1",
      ownerId: "user-1",
      baseVersion: 1,
      localChanges: [
        { path: "src/app.ts", op: "upsert", data: localBytes, sha256: sha256(localBytes), sizeBytes: localBytes.length },
      ],
      now: () => fixedDate,
      shortId: "a1b2",
      onConflict: (r) => {
        records.push(r);
      },
    });

    const expectedConflictPath = "src/app.conflict-20261225-160000-a1b2.ts";
    expect(res.committed).toBe(true);
    expect(res.version).toBe(3);
    expect(res.conflicts).toHaveLength(1);
    expect(records[0]?.kind).toBe("both_modified");
    expect(records[0]?.conflictPath).toBe(expectedConflictPath);

    // Both Drive and Strata have Drive version at original path AND sandbox version at conflict path.
    expect(Buffer.compare(drive.committedFiles.get("src/app.ts")!, remoteBytes)).toBe(0);
    expect(Buffer.compare(drive.committedFiles.get(expectedConflictPath)!, localBytes)).toBe(0);
    expect(Buffer.compare(strata.files.get("src/app.ts")!, remoteBytes)).toBe(0);
    expect(Buffer.compare(strata.files.get(expectedConflictPath)!, localBytes)).toBe(0);
  });

  it("preserves local edit as conflict copy when Drive deleted the file", async () => {
    const base = Buffer.from("original");
    const drive = createFakeDrive({
      version: 1,
      files: { "notes.md": base },
      history: [{ seq: 1, version: 1, op: "upsert", path: "notes.md", size_bytes: base.length, sha256: sha256(base) }],
    });
    drive.remoteDelete("notes.md");

    const localBytes = Buffer.from("important local edit");
    const strata = createFakeStrata({ "notes.md": localBytes });
    const res = await resolveSyncConflict({
      drive: drive.client,
      strata: strata.client,
      sandboxId: "sbx-1",
      ownerId: "user-1",
      baseVersion: 1,
      localChanges: [
        { path: "notes.md", op: "upsert", data: localBytes, sha256: sha256(localBytes), sizeBytes: localBytes.length },
      ],
      now: () => fixedDate,
      shortId: "dead",
    });

    const conflictPath = "notes.conflict-20261225-160000-dead.md";
    expect(res.conflicts).toHaveLength(1);
    expect(res.conflicts[0]?.kind).toBe("modify_vs_delete");
    expect(drive.committedFiles.has("notes.md")).toBe(false);
    expect(strata.files.has("notes.md")).toBe(false);
    expect(Buffer.compare(drive.committedFiles.get(conflictPath)!, localBytes)).toBe(0);
    expect(Buffer.compare(strata.files.get(conflictPath)!, localBytes)).toBe(0);
  });

  it("restores Drive modified file when sandbox deleted it", async () => {
    const base = Buffer.from("original");
    const drive = createFakeDrive({
      version: 1,
      files: { "config.json": base },
      history: [{ seq: 1, version: 1, op: "upsert", path: "config.json", size_bytes: base.length, sha256: sha256(base) }],
    });
    const remoteBytes = Buffer.from('{"updated":true}');
    drive.remoteEdit("config.json", remoteBytes);

    const strata = createFakeStrata({});
    const res = await resolveSyncConflict({
      drive: drive.client,
      strata: strata.client,
      sandboxId: "sbx-1",
      ownerId: "user-1",
      baseVersion: 1,
      localChanges: [{ path: "config.json", op: "delete", sizeBytes: 0 }],
      now: () => fixedDate,
      shortId: "cafe",
    });

    expect(res.conflicts).toHaveLength(1);
    expect(res.conflicts[0]?.kind).toBe("modify_vs_delete");
    expect(Buffer.compare(strata.files.get("config.json")!, remoteBytes)).toBe(0);
    expect(Buffer.compare(drive.committedFiles.get("config.json")!, remoteBytes)).toBe(0);
  });

  it("flushSandboxHome resolves 409 when resolveConflicts is enabled and preserves non-conflicting files", async () => {
    const base = Buffer.from("base");
    const drive = createFakeDrive({
      version: 1,
      files: { "shared.txt": base },
      history: [{ seq: 1, version: 1, op: "upsert", path: "shared.txt", size_bytes: base.length, sha256: sha256(base) }],
    });
    const remoteShared = Buffer.from("remote shared");
    const remoteOnly = Buffer.from("remote only");
    drive.remoteEdit("shared.txt", remoteShared);
    drive.remoteEdit("remote.txt", remoteOnly);

    const localShared = Buffer.from("local shared");
    const localOnly = Buffer.from("local only");
    const strata = createFakeStrata({
      "shared.txt": localShared,
      "local.txt": localOnly,
    });
    const stateRepo = new InMemorySyncStateRepository();
    await stateRepo.upsert("sbx-1", { driveBaseVersion: "1", status: "idle" });

    const res = await flushSandboxHome(
      {
        drive: drive.client,
        strata: strata.client,
        lock: new InMemorySandboxSyncLock(),
        stateRepo,
        resolveConflicts: true,
        now: () => fixedDate,
        shortId: "f00d",
      },
      { sandboxId: "sbx-1", ownerId: "user-1" },
    );

    expect(res.committed).toBe(true);
    expect(res.conflicts).toHaveLength(1);
    const conflictPath = "shared.conflict-20261225-160000-f00d.txt";
    expect(Buffer.compare(drive.committedFiles.get("shared.txt")!, remoteShared)).toBe(0);
    expect(Buffer.compare(drive.committedFiles.get(conflictPath)!, localShared)).toBe(0);
    expect(Buffer.compare(drive.committedFiles.get("local.txt")!, localOnly)).toBe(0);
    expect(Buffer.compare(strata.files.get("remote.txt")!, remoteOnly)).toBe(0);
    expect(Buffer.compare(strata.files.get(conflictPath)!, localShared)).toBe(0);
    expect((await stateRepo.get("sbx-1"))?.driveBaseVersion).toBe(String(res.version));
  });
});
