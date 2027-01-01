import type { DriveSyncChange, DriveSyncClient, StrataHomeClient } from "./clients.js";
import type { SandboxSyncLock } from "./lock.js";
import {
  assertFileCountWithinLimit,
  assertFileSizeWithinLimit,
  assertSafeSyncPath,
  assertTotalBytesWithinLimit,
  type SyncSecurityLimits,
} from "./security.js";
import type { SyncStateRepository } from "./state.js";

export interface HydrateDeps {
  drive: DriveSyncClient;
  strata: StrataHomeClient;
  lock: SandboxSyncLock;
  stateRepo: SyncStateRepository;
  lockTtlMs?: number | undefined;
  lockWaitMs?: number | undefined;
  limits?: SyncSecurityLimits | undefined;
}

export interface HydrateResult {
  sandboxId: string;
  baseVersion: number;
  currentVersion: number;
  upserted: number;
  deleted: number;
}

function redactError(err: unknown): string {
  const msg = err instanceof Error ? err.message : String(err);
  return msg.replace(/Bearer\s+\S+/gi, "Bearer [redacted]").slice(0, 500);
}

/**
 * Hydrates a sandbox's `/home/<username>` from Drive `sandbox_home` on `pre_start`.
 * Acquires the per-sandbox lock, applies collapsed deltas strictly newer than
 * `driveBaseVersion`, and persists state only after all ops succeed.
 */
export async function hydrateSandboxHome(
  deps: HydrateDeps,
  params: { sandboxId: string; ownerId: string; full?: boolean | undefined },
): Promise<HydrateResult> {
  return deps.lock.withLock(
    params.sandboxId,
    async () => {
      const prior = await deps.stateRepo.get(params.sandboxId);
      const baseVersion = params.full ? 0 : Number(prior?.driveBaseVersion ?? "0") || 0;

      await deps.stateRepo.upsert(params.sandboxId, {
        status: "hydrating",
        lastError: null,
      });

      try {
        const latestByPath = new Map<string, DriveSyncChange>();
        let cursor = 0;
        let currentVersion = baseVersion;

        for (;;) {
          const page = await deps.drive.getChanges(params.sandboxId, params.ownerId, cursor, 200);
          currentVersion = Math.max(currentVersion, page.current_version);
          for (const change of page.changes) {
            if (params.full || change.version > baseVersion) {
              latestByPath.set(change.path, change);
            }
          }
          if (!page.next_cursor) {
            break;
          }
          const nextNum = Number(page.next_cursor);
          if (!Number.isFinite(nextNum) || nextNum <= cursor) {
            break;
          }
          cursor = nextNum;
        }

        // Validate all paths and metadata limits BEFORE mutating Strata.
        assertFileCountWithinLimit(latestByPath.size, deps.limits);
        let plannedBytes = 0;
        for (const [relPath, change] of latestByPath.entries()) {
          assertSafeSyncPath(relPath, deps.limits);
          if (change.op !== "delete") {
            assertFileSizeWithinLimit(relPath, change.size_bytes, deps.limits);
            plannedBytes += change.size_bytes;
          }
        }
        assertTotalBytesWithinLimit(plannedBytes, deps.limits);

        let upserted = 0;
        let deleted = 0;
        let actualBytes = 0;

        for (const [relPath, change] of latestByPath.entries()) {
          if (change.op === "delete") {
            await deps.strata.deleteFile(params.sandboxId, relPath);
            deleted += 1;
          } else {
            const data = await deps.drive.downloadFile(params.sandboxId, params.ownerId, relPath);
            assertFileSizeWithinLimit(relPath, data.length, deps.limits);
            actualBytes += data.length;
            assertTotalBytesWithinLimit(actualBytes, deps.limits);
            await deps.strata.putFile(params.sandboxId, relPath, data);
            upserted += 1;
          }
        }

        await deps.stateRepo.upsert(params.sandboxId, {
          driveBaseVersion: String(currentVersion),
          lastHydratedAt: new Date(),
          status: "idle",
          lastError: null,
        });

        return {
          sandboxId: params.sandboxId,
          baseVersion,
          currentVersion,
          upserted,
          deleted,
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
