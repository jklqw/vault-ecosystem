import { createHash } from "node:crypto";
import type { DriveCommitOp, DriveSyncClient, StrataHomeClient } from "./clients.js";
import { SyncClientError } from "./clients.js";
import {
  resolveSyncConflict,
  type ConflictRecord,
  type LocalSyncChange,
} from "./conflict.js";
import type { SandboxSyncLock } from "./lock.js";
import {
  assertFileCountWithinLimit,
  assertFileSizeWithinLimit,
  assertSafeSyncPath,
  assertTotalBytesWithinLimit,
  isSymlinkEntry,
  type SyncSecurityLimits,
} from "./security.js";
import type { SyncStateRepository } from "./state.js";

export interface SkippedSyncEntry {
  path: string;
  reason: "symlink" | "special";
}

export interface FlushDeps {
  drive: DriveSyncClient;
  strata: StrataHomeClient;
  lock: SandboxSyncLock;
  stateRepo: SyncStateRepository;
  lockTtlMs?: number | undefined;
  lockWaitMs?: number | undefined;
  resolveConflicts?: boolean | undefined;
  onConflict?: ((record: ConflictRecord) => void | Promise<void>) | undefined;
  onSkippedEntry?: ((entry: SkippedSyncEntry) => void) | undefined;
  limits?: SyncSecurityLimits | undefined;
  now?: (() => Date) | undefined;
  shortId?: string | undefined;
}

export interface FlushResult {
  sandboxId: string;
  baseVersion: number;
  version: number;
  upserted: number;
  deleted: number;
  committed: boolean;
  conflicts?: ConflictRecord[] | undefined;
}

function sha256Hex(data: Buffer): string {
  return createHash("sha256").update(data).digest("hex");
}

function redactError(err: unknown): string {
  const msg = err instanceof Error ? err.message : String(err);
  return msg.replace(/Bearer\s+\S+/gi, "Bearer [redacted]").slice(0, 500);
}

async function buildDriveSnapshot(
  drive: DriveSyncClient,
  sandboxId: string,
  ownerId: string,
  baseVersion: number,
): Promise<{
  version: number;
  baselineFiles: Map<string, { sha256: string | null; sizeBytes: number }>;
}> {
  const baselineFiles = new Map<string, { sha256: string | null; sizeBytes: number }>();
  let cursor = 0;
  let version = 0;

  for (;;) {
    const page = await drive.getChanges(sandboxId, ownerId, cursor, 200);
    version = Math.max(version, page.current_version);
    for (const ch of page.changes) {
      if (ch.version > baseVersion) {
        continue;
      }
      if (ch.op === "delete") {
        baselineFiles.delete(ch.path);
      } else {
        baselineFiles.set(ch.path, { sha256: ch.sha256, sizeBytes: ch.size_bytes });
      }
    }
    if (!page.next_cursor) break;
    const nextNum = Number(page.next_cursor);
    if (!Number.isFinite(nextNum) || nextNum <= cursor) break;
    cursor = nextNum;
  }

  return { version, baselineFiles };
}

/**
 * Flushes final sandbox `/home/<username>` changes to Drive on `post_stop`.
 *
 * Durability invariant: Throws on ANY Drive error (`409 version_conflict`,
 * `507 quota_exceeded`, `5xx`, etc.) after setting `status = "error"` and
 * releasing the lock, so Strata's `post_stop` hook returns non-2xx and
 * NEVER evicts unsaved Home data.
 */
export async function flushSandboxHome(
  deps: FlushDeps,
  params: { sandboxId: string; ownerId: string },
): Promise<FlushResult> {
  return deps.lock.withLock(
    params.sandboxId,
    async () => {
      const prior = await deps.stateRepo.get(params.sandboxId);
      const baseVersion = Number(prior?.driveBaseVersion ?? "0") || 0;

      await deps.stateRepo.upsert(params.sandboxId, {
        status: "flushing",
        lastError: null,
      });

      try {
        const snapshot = await buildDriveSnapshot(
          deps.drive,
          params.sandboxId,
          params.ownerId,
          baseVersion,
        );
        const strataEntries = await deps.strata.listTree(params.sandboxId);

        const seenPaths = new Set<string>();
        const toUpload: Array<{ path: string; data: Buffer; sha256: string; sizeBytes: number }> = [];
        const ops: DriveCommitOp[] = [];
        let upserted = 0;
        let deleted = 0;
        let fileCount = 0;
        let uploadTotalBytes = 0;

        for (const entry of strataEntries) {
          // Never follow symlinks (explicit type or POSIX mode bits).
          if (isSymlinkEntry(entry)) {
            deps.onSkippedEntry?.({ path: entry.path, reason: "symlink" });
            continue;
          }
          // Skip directories and special files.
          if (entry.type !== "file") {
            deps.onSkippedEntry?.({ path: entry.path, reason: "special" });
            continue;
          }
          assertSafeSyncPath(entry.path, deps.limits);
          fileCount += 1;
          assertFileCountWithinLimit(fileCount, deps.limits);
          if (entry.size !== undefined) {
            assertFileSizeWithinLimit(entry.path, entry.size, deps.limits);
          }
          seenPaths.add(entry.path);
          const driveEntry = snapshot.baselineFiles.get(entry.path);

          // Fast path when tree entry already carries matching sha256 + size.
          if (
            driveEntry &&
            entry.sha256 &&
            driveEntry.sha256 === entry.sha256 &&
            (entry.size === undefined || driveEntry.sizeBytes === entry.size)
          ) {
            continue;
          }

          const data = await deps.strata.getFile(params.sandboxId, entry.path);
          assertFileSizeWithinLimit(entry.path, data.length, deps.limits);
          const digest = sha256Hex(data);
          if (driveEntry && driveEntry.sha256 === digest && driveEntry.sizeBytes === data.length) {
            continue;
          }

          uploadTotalBytes += data.length;
          assertTotalBytesWithinLimit(uploadTotalBytes, deps.limits);

          toUpload.push({ path: entry.path, data, sha256: digest, sizeBytes: data.length });
          ops.push({
            op: "upsert",
            path: entry.path,
            size_bytes: data.length,
            sha256: digest,
          });
          upserted += 1;
        }

        for (const drivePath of snapshot.baselineFiles.keys()) {
          if (!seenPaths.has(drivePath)) {
            assertSafeSyncPath(drivePath, deps.limits);
            ops.push({ op: "delete", path: drivePath, size_bytes: 0 });
            deleted += 1;
          }
        }

        if (ops.length === 0) {
          await deps.stateRepo.upsert(params.sandboxId, {
            lastFlushedAt: new Date(),
            status: "idle",
            lastError: null,
          });
          return {
            sandboxId: params.sandboxId,
            baseVersion,
            version: baseVersion,
            upserted: 0,
            deleted: 0,
            committed: false,
          };
        }

        for (const item of toUpload) {
          await deps.drive.uploadFile(params.sandboxId, params.ownerId, item.path, item.data);
        }

        let commitVersion: number;
        let finalUpserted = upserted;
        let finalDeleted = deleted;
        let finalCommitted = true;
        let conflicts: ConflictRecord[] | undefined;

        try {
          const commitRes = await deps.drive.commitChanges(
            params.sandboxId,
            params.ownerId,
            baseVersion,
            ops,
          );
          commitVersion = commitRes.version;
        } catch (err) {
          if (
            deps.resolveConflicts &&
            err instanceof SyncClientError &&
            err.status === 409 &&
            err.code === "version_conflict"
          ) {
            const localChanges: LocalSyncChange[] = [
              ...toUpload.map((item) => ({
                path: item.path,
                op: "upsert" as const,
                data: item.data,
                sha256: item.sha256,
                sizeBytes: item.sizeBytes,
              })),
              ...ops
                .filter((op) => op.op === "delete")
                .map((op) => ({
                  path: op.path,
                  op: "delete" as const,
                  sizeBytes: 0,
                })),
            ];
            const resolved = await resolveSyncConflict({
              drive: deps.drive,
              strata: deps.strata,
              sandboxId: params.sandboxId,
              ownerId: params.ownerId,
              baseVersion,
              localChanges,
              now: deps.now,
              shortId: deps.shortId,
              onConflict: deps.onConflict,
              limits: deps.limits,
            });
            commitVersion = resolved.version;
            finalUpserted = resolved.upserted;
            finalDeleted = resolved.deleted;
            finalCommitted = resolved.committed;
            conflicts = resolved.conflicts;
          } else {
            throw err;
          }
        }

        await deps.stateRepo.upsert(params.sandboxId, {
          driveBaseVersion: String(commitVersion),
          lastFlushedAt: new Date(),
          status: "idle",
          lastError: null,
        });

        return {
          sandboxId: params.sandboxId,
          baseVersion,
          version: commitVersion,
          upserted: finalUpserted,
          deleted: finalDeleted,
          committed: finalCommitted,
          ...(conflicts !== undefined ? { conflicts } : {}),
        };
      } catch (err) {
        await deps.stateRepo.upsert(params.sandboxId, {
          status: "error",
          lastError: redactError(err),
        });
        throw err;
      }
    },
    { ttlMs: deps.lockTtlMs, waitMs: deps.lockWaitMs },
  );
}
