import type { PrismaClient } from "@ide/database";

export type SyncStatus = "idle" | "hydrating" | "flushing" | "syncing" | "error";

export interface SyncStateRecord {
  sandboxId: string;
  driveBaseVersion: string;
  lastHydratedAt: Date | null;
  lastFlushedAt: Date | null;
  status: SyncStatus;
  lastError: string | null;
  updatedAt: Date;
}

export interface SyncStatePatch {
  driveBaseVersion?: string | undefined;
  lastHydratedAt?: Date | null | undefined;
  lastFlushedAt?: Date | null | undefined;
  status?: SyncStatus | undefined;
  lastError?: string | null | undefined;
}

export interface SyncStateRepository {
  get(sandboxId: string): Promise<SyncStateRecord | null>;
  upsert(sandboxId: string, patch: SyncStatePatch): Promise<SyncStateRecord>;
}

/**
 * Prisma-backed repository targeting `HomeSyncState`.
 */
export class PrismaSyncStateRepository implements SyncStateRepository {
  private readonly prisma: PrismaClient;

  constructor(prisma: PrismaClient) {
    this.prisma = prisma;
  }

  async get(sandboxId: string): Promise<SyncStateRecord | null> {
    const row = await this.prisma.homeSyncState.findUnique({ where: { sandboxId } });
    if (!row) return null;
    return {
      sandboxId: row.sandboxId,
      driveBaseVersion: row.driveBaseVersion,
      lastHydratedAt: row.lastHydratedAt,
      lastFlushedAt: row.lastFlushedAt,
      status: row.status as SyncStatus,
      lastError: row.lastError,
      updatedAt: row.updatedAt,
    };
  }

  async upsert(sandboxId: string, patch: SyncStatePatch): Promise<SyncStateRecord> {
    const row = await this.prisma.homeSyncState.upsert({
      where: { sandboxId },
      create: {
        sandboxId,
        driveBaseVersion: patch.driveBaseVersion ?? "0",
        lastHydratedAt: patch.lastHydratedAt ?? null,
        lastFlushedAt: patch.lastFlushedAt ?? null,
        status: patch.status ?? "idle",
        lastError: patch.lastError ?? null,
      },
      update: {
        ...(patch.driveBaseVersion !== undefined ? { driveBaseVersion: patch.driveBaseVersion } : {}),
        ...(patch.lastHydratedAt !== undefined ? { lastHydratedAt: patch.lastHydratedAt } : {}),
        ...(patch.lastFlushedAt !== undefined ? { lastFlushedAt: patch.lastFlushedAt } : {}),
        ...(patch.status !== undefined ? { status: patch.status } : {}),
        ...(patch.lastError !== undefined ? { lastError: patch.lastError } : {}),
      },
    });
    return {
      sandboxId: row.sandboxId,
      driveBaseVersion: row.driveBaseVersion,
      lastHydratedAt: row.lastHydratedAt,
      lastFlushedAt: row.lastFlushedAt,
      status: row.status as SyncStatus,
      lastError: row.lastError,
      updatedAt: row.updatedAt,
    };
  }
}

/** In-memory repository for fast unit tests. */
export class InMemorySyncStateRepository implements SyncStateRepository {
  private readonly store = new Map<string, SyncStateRecord>();

  async get(sandboxId: string): Promise<SyncStateRecord | null> {
    return this.store.get(sandboxId) ?? null;
  }

  async upsert(sandboxId: string, patch: SyncStatePatch): Promise<SyncStateRecord> {
    const cur = this.store.get(sandboxId);
    const next: SyncStateRecord = {
      sandboxId,
      driveBaseVersion: patch.driveBaseVersion ?? cur?.driveBaseVersion ?? "0",
      lastHydratedAt:
        patch.lastHydratedAt !== undefined ? patch.lastHydratedAt : (cur?.lastHydratedAt ?? null),
      lastFlushedAt:
        patch.lastFlushedAt !== undefined ? patch.lastFlushedAt : (cur?.lastFlushedAt ?? null),
      status: patch.status ?? cur?.status ?? "idle",
      lastError: patch.lastError !== undefined ? patch.lastError : (cur?.lastError ?? null),
      updatedAt: new Date(),
    };
    this.store.set(sandboxId, next);
    return next;
  }
}
