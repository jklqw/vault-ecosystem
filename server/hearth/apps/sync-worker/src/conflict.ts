import { randomBytes } from "node:crypto";
import type {
  DriveCommitOp,
  DriveSyncChange,
  DriveSyncClient,
  StrataHomeClient,
} from "./clients.js";
import { SyncClientError } from "./clients.js";
import { assertSafeSyncPath, type SyncSecurityLimits } from "./security.js";

export type ConflictKind = "both_modified" | "modify_vs_delete";

export interface ConflictRecord {
  kind: ConflictKind;
  originalPath: string;
  conflictPath: string;
  driveVersion: number;
  detectedAt: string;
  note: string;
}

export interface LocalSyncChange {
  path: string;
  op: "upsert" | "delete";
  data?: Buffer | undefined;
  sha256?: string | undefined;
  sizeBytes: number;
}

export interface ResolveConflictParams {
  drive: DriveSyncClient;
  strata: StrataHomeClient;
  sandboxId: string;
  ownerId: string;
  baseVersion: number;
  localChanges: LocalSyncChange[];
  now?: (() => Date) | undefined;
  shortId?: string | undefined;
  onConflict?: ((record: ConflictRecord) => void | Promise<void>) | undefined;
  maxRetries?: number | undefined;
  limits?: SyncSecurityLimits | undefined;
}

export interface ResolveConflictResult {
  version: number;
  upserted: number;
  deleted: number;
  pulled: number;
  committed: boolean;
  conflicts: ConflictRecord[];
}

function pad2(n: number): string {
  return String(n).padStart(2, "0");
}

function formatUtcTimestamp(date: Date): string {
  return (
    `${date.getUTCFullYear()}${pad2(date.getUTCMonth() + 1)}${pad2(date.getUTCDate())}` +
    `-${pad2(date.getUTCHours())}${pad2(date.getUTCMinutes())}${pad2(date.getUTCSeconds())}`
  );
}

/**
 * Generates a deterministic conflict-copy relative path that preserves
 * directory structure, dotfiles, no-extension names, and file extensions.
 *
 * Examples:
 * - `src/app.ts` -> `src/app.conflict-20261225-160000-a1b2.ts`
 * - `.bashrc` -> `.bashrc.conflict-20261225-160000-a1b2`
 * - `Makefile` -> `Makefile.conflict-20261225-160000-a1b2`
 * - `.vscode/settings.json` -> `.vscode/settings.conflict-20261225-160000-a1b2.json`
 */
export function formatConflictCopyPath(
  relPath: string,
  timestamp: Date = new Date(),
  shortId?: string,
): string {
  const id = (shortId ?? randomBytes(2).toString("hex"))
    .toLowerCase()
    .replace(/[^a-z0-9]/g, "")
    .slice(0, 8) || "copy";
  const stamp = formatUtcTimestamp(timestamp);
  const marker = `.conflict-${stamp}-${id}`;

  const lastSlash = relPath.lastIndexOf("/");
  const dir = lastSlash >= 0 ? relPath.slice(0, lastSlash + 1) : "";
  const base = lastSlash >= 0 ? relPath.slice(lastSlash + 1) : relPath;

  const lastDot = base.lastIndexOf(".");
  if (lastDot <= 0) {
    return `${dir}${base}${marker}`;
  }
  const stem = base.slice(0, lastDot);
  const ext = base.slice(lastDot);
  return `${dir}${stem}${marker}${ext}`;
}

async function fetchRemoteDeltas(
  drive: DriveSyncClient,
  sandboxId: string,
  ownerId: string,
  baseVersion: number,
): Promise<{
  currentVersion: number;
  changedSinceBase: Map<string, DriveSyncChange>;
}> {
  const changedSinceBase = new Map<string, DriveSyncChange>();
  let cursor = 0;
  let currentVersion = baseVersion;

  for (;;) {
    const page = await drive.getChanges(sandboxId, ownerId, cursor, 200);
    currentVersion = Math.max(currentVersion, page.current_version);
    for (const ch of page.changes) {
      if (ch.version > baseVersion) {
        changedSinceBase.set(ch.path, ch);
      }
    }
    if (!page.next_cursor) break;
    const nextNum = Number(page.next_cursor);
    if (!Number.isFinite(nextNum) || nextNum <= cursor) break;
    cursor = nextNum;
  }

  return { currentVersion, changedSinceBase };
}

/**
 * Resolves a Drive `409 version_conflict` without ever silently overwriting
 * or discarding user edits:
 *
 * - **both_modified**: Drive's authoritative version is pulled to `<path>` in
 *   Strata, while the sandbox's local content is preserved as a conflict copy
 *   in BOTH Strata and Drive.
 * - **modify_vs_delete** (Drive deleted, sandbox modified): sandbox content is
 *   saved as a conflict copy in both Strata and Drive, and the original path is
 *   removed from Strata.
 * - **modify_vs_delete** (sandbox deleted, Drive modified): Drive's modified
 *   file is restored in Strata rather than silently deleted.
 *
 * Non-conflicting remote changes are pulled to Strata, and non-conflicting
 * local changes are re-committed against the latest Drive `current_version`.
 */
export async function resolveSyncConflict(
  params: ResolveConflictParams,
): Promise<ResolveConflictResult> {
  const maxRetries = params.maxRetries ?? 3;
  const nowFn = params.now ?? (() => new Date());

  for (let attempt = 0; attempt < maxRetries; attempt += 1) {
    const { currentVersion, changedSinceBase } = await fetchRemoteDeltas(
      params.drive,
      params.sandboxId,
      params.ownerId,
      params.baseVersion,
    );

    const detectedAt = nowFn();
    const detectedIso = detectedAt.toISOString();
    const conflicts: ConflictRecord[] = [];
    const opsToCommit: DriveCommitOp[] = [];
    const driveUploads: Array<{ path: string; data: Buffer }> = [];
    const strataPuts: Array<{ path: string; data: Buffer }> = [];
    const strataDeletes: string[] = [];
    const handledPaths = new Set<string>();
    let upserted = 0;
    let deleted = 0;
    let pulled = 0;

    for (const local of params.localChanges) {
      assertSafeSyncPath(local.path, params.limits);
      handledPaths.add(local.path);
      const remote = changedSinceBase.get(local.path);

      if (!remote) {
        if (local.op === "delete") {
          opsToCommit.push({ op: "delete", path: local.path, size_bytes: 0 });
          deleted += 1;
        } else {
          if (!local.data) {
            throw new Error(`Missing local buffer for upsert path: ${local.path}`);
          }
          driveUploads.push({ path: local.path, data: local.data });
          opsToCommit.push({
            op: "upsert",
            path: local.path,
            size_bytes: local.sizeBytes,
            sha256: local.sha256,
          });
          upserted += 1;
        }
        continue;
      }

      if (local.op === "upsert" && remote.op === "upsert") {
        // Identical content on both sides -> already converged.
        if (
          local.sha256 &&
          remote.sha256 &&
          local.sha256 === remote.sha256 &&
          local.sizeBytes === remote.size_bytes
        ) {
          continue;
        }

        if (!local.data) {
          throw new Error(`Missing local buffer for conflict path: ${local.path}`);
        }

        const remoteData = await params.drive.downloadFile(
          params.sandboxId,
          params.ownerId,
          local.path,
        );
        const conflictPath = formatConflictCopyPath(local.path, detectedAt, params.shortId);

        strataPuts.push({ path: local.path, data: remoteData });
        strataPuts.push({ path: conflictPath, data: local.data });
        driveUploads.push({ path: conflictPath, data: local.data });
        opsToCommit.push({
          op: "upsert",
          path: conflictPath,
          size_bytes: local.sizeBytes,
          sha256: local.sha256,
        });
        pulled += 1;
        upserted += 1;

        conflicts.push({
          kind: "both_modified",
          originalPath: local.path,
          conflictPath,
          driveVersion: currentVersion,
          detectedAt: detectedIso,
          note: "Both Drive and sandbox modified this file; Drive version kept at original path and sandbox version saved as conflict copy.",
        });
        continue;
      }

      if (local.op === "upsert" && remote.op === "delete") {
        if (!local.data) {
          throw new Error(`Missing local buffer for conflict path: ${local.path}`);
        }
        const conflictPath = formatConflictCopyPath(local.path, detectedAt, params.shortId);

        strataDeletes.push(local.path);
        strataPuts.push({ path: conflictPath, data: local.data });
        driveUploads.push({ path: conflictPath, data: local.data });
        opsToCommit.push({
          op: "upsert",
          path: conflictPath,
          size_bytes: local.sizeBytes,
          sha256: local.sha256,
        });
        upserted += 1;

        conflicts.push({
          kind: "modify_vs_delete",
          originalPath: local.path,
          conflictPath,
          driveVersion: currentVersion,
          detectedAt: detectedIso,
          note: "Drive deleted this file while sandbox modified it; sandbox version preserved as conflict copy.",
        });
        continue;
      }

      if (local.op === "delete" && remote.op === "upsert") {
        // Restore Drive's modified version into Strata instead of silently deleting it.
        const remoteData = await params.drive.downloadFile(
          params.sandboxId,
          params.ownerId,
          local.path,
        );
        strataPuts.push({ path: local.path, data: remoteData });
        pulled += 1;

        conflicts.push({
          kind: "modify_vs_delete",
          originalPath: local.path,
          conflictPath: local.path,
          driveVersion: currentVersion,
          detectedAt: detectedIso,
          note: "Sandbox deleted this file while Drive modified it; Drive version restored to prevent data loss.",
        });
        continue;
      }

      // Both deleted -> converged.
    }

    // Apply non-conflicting remote deltas into Strata.
    for (const [remotePath, remote] of changedSinceBase.entries()) {
      assertSafeSyncPath(remotePath, params.limits);
      if (handledPaths.has(remotePath)) continue;
      if (remote.op === "delete") {
        strataDeletes.push(remotePath);
      } else {
        const remoteData = await params.drive.downloadFile(
          params.sandboxId,
          params.ownerId,
          remotePath,
        );
        strataPuts.push({ path: remotePath, data: remoteData });
        pulled += 1;
      }
    }

    // Upload new/conflict files to Drive first, then commit atomically against currentVersion.
    for (const upload of driveUploads) {
      await params.drive.uploadFile(params.sandboxId, params.ownerId, upload.path, upload.data);
    }

    let finalVersion = currentVersion;
    let committed = false;
    if (opsToCommit.length > 0) {
      try {
        const commitRes = await params.drive.commitChanges(
          params.sandboxId,
          params.ownerId,
          currentVersion,
          opsToCommit,
        );
        finalVersion = commitRes.version;
        committed = true;
      } catch (err) {
        if (
          err instanceof SyncClientError &&
          err.status === 409 &&
          err.code === "version_conflict" &&
          attempt + 1 < maxRetries
        ) {
          continue;
        }
        throw err;
      }
    }

    // Only mutate Strata after Drive commit succeeded (or when no Drive commit needed).
    for (const item of strataPuts) {
      await params.strata.putFile(params.sandboxId, item.path, item.data);
    }
    for (const delPath of strataDeletes) {
      await params.strata.deleteFile(params.sandboxId, delPath);
    }

    if (params.onConflict) {
      for (const rec of conflicts) {
        await params.onConflict(rec);
      }
    }

    return {
      version: finalVersion,
      upserted,
      deleted,
      pulled,
      committed,
      conflicts,
    };
  }

  throw new SyncClientError(
    409,
    "version_conflict",
    `Failed to resolve sync conflict after ${maxRetries} attempts`,
  );
}
