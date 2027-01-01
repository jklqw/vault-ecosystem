import type { DriveSyncClient, StrataHomeClient } from "./clients.js";
import type { ConflictRecord } from "./conflict.js";
import { flushSandboxHome } from "./flush.js";
import { hydrateSandboxHome } from "./hydrate.js";
import type { SandboxSyncLock } from "./lock.js";
import type { SyncSecurityLimits } from "./security.js";
import type { SyncStateRepository } from "./state.js";

export interface LiveHomeSyncerOptions {
  sandboxId: string;
  ownerId: string;
  drive: DriveSyncClient;
  strata: StrataHomeClient;
  lock: SandboxSyncLock;
  stateRepo: SyncStateRepository;
  debounceMs?: number | undefined;
  drivePollIntervalMs?: number | undefined;
  backoffBaseMs?: number | undefined;
  backoffMaxMs?: number | undefined;
  resolveConflicts?: boolean | undefined;
  limits?: SyncSecurityLimits | undefined;
  onConflict?: ((record: ConflictRecord) => void | Promise<void>) | undefined;
  onError?: ((source: "sse" | "flush" | "poll" | "resync", err: unknown) => void) | undefined;
  onFlush?: ((result: Awaited<ReturnType<typeof flushSandboxHome>>) => void) | undefined;
  onHydrate?: ((result: Awaited<ReturnType<typeof hydrateSandboxHome>>) => void) | undefined;
  onResync?: (() => void | Promise<void>) | undefined;
}

function abortableSleep(ms: number, signal: AbortSignal): Promise<void> {
  if (signal.aborted || ms <= 0) {
    return Promise.resolve();
  }
  return new Promise((resolve) => {
    const onAbort = () => {
      clearTimeout(timer);
      resolve();
    };
    const timer = setTimeout(() => {
      signal.removeEventListener("abort", onAbort);
      resolve();
    }, ms);
    signal.addEventListener("abort", onAbort, { once: true });
  });
}

/**
 * Live incremental two-way Home syncer watching:
 *   1. Strata `/v1/sandboxes/{id}/home/events` SSE (debounced push + `resync_required` full reconcile).
 *   2. Drive `/v1/sandbox-homes/{id}/sync/changes` (periodic pull when remote version advances).
 *
 * Cleanly cancels all timers and streams on `stop()` / `AbortSignal`.
 */
export class LiveHomeSyncer {
  private readonly opts: LiveHomeSyncerOptions;
  private controller?: AbortController | undefined;
  private sseLoopPromise?: Promise<void> | undefined;
  private pollLoopPromise?: Promise<void> | undefined;
  private debounceTimer?: ReturnType<typeof setTimeout> | undefined;
  private inFlightSync?: Promise<void> | undefined;

  constructor(opts: LiveHomeSyncerOptions) {
    this.opts = opts;
  }

  isRunning(): boolean {
    return this.controller !== undefined;
  }

  start(externalSignal?: AbortSignal): void {
    if (this.controller) {
      return;
    }
    const controller = new AbortController();
    this.controller = controller;

    const onExternalAbort = () => controller.abort();
    if (externalSignal) {
      if (externalSignal.aborted) {
        controller.abort();
      } else {
        externalSignal.addEventListener("abort", onExternalAbort, { once: true });
      }
    }

    const cleanup = () => {
      if (externalSignal) {
        externalSignal.removeEventListener("abort", onExternalAbort);
      }
    };

    this.sseLoopPromise = this.runSseLoop(controller.signal).finally(cleanup);
    this.pollLoopPromise = this.runDrivePollLoop(controller.signal);
  }

  async stop(): Promise<void> {
    if (this.debounceTimer) {
      clearTimeout(this.debounceTimer);
      this.debounceTimer = undefined;
    }
    this.controller?.abort();
    const pending: Array<Promise<void>> = [];
    if (this.sseLoopPromise) pending.push(this.sseLoopPromise);
    if (this.pollLoopPromise) pending.push(this.pollLoopPromise);
    if (this.inFlightSync) pending.push(this.inFlightSync);
    await Promise.allSettled(pending);
    this.controller = undefined;
    this.sseLoopPromise = undefined;
    this.pollLoopPromise = undefined;
    this.inFlightSync = undefined;
  }

  private scheduleFlush(signal: AbortSignal): void {
    if (signal.aborted) return;
    if (this.debounceTimer) {
      clearTimeout(this.debounceTimer);
    }
    const debounceMs = this.opts.debounceMs ?? 500;
    this.debounceTimer = setTimeout(() => {
      this.debounceTimer = undefined;
      if (signal.aborted) return;
      this.trackSync(async () => {
        try {
          const res = await flushSandboxHome(
            {
              drive: this.opts.drive,
              strata: this.opts.strata,
              lock: this.opts.lock,
              stateRepo: this.opts.stateRepo,
              resolveConflicts: this.opts.resolveConflicts ?? true,
              onConflict: this.opts.onConflict,
              limits: this.opts.limits,
            },
            { sandboxId: this.opts.sandboxId, ownerId: this.opts.ownerId },
          );
          this.opts.onFlush?.(res);
        } catch (err) {
          this.opts.onError?.("flush", err);
        }
      });
    }, debounceMs);
  }

  private triggerFullResync(signal: AbortSignal): void {
    if (this.debounceTimer) {
      clearTimeout(this.debounceTimer);
      this.debounceTimer = undefined;
    }
    if (signal.aborted) return;
    this.trackSync(async () => {
      try {
        const res = await hydrateSandboxHome(
          {
            drive: this.opts.drive,
            strata: this.opts.strata,
            lock: this.opts.lock,
            stateRepo: this.opts.stateRepo,
            limits: this.opts.limits,
          },
          { sandboxId: this.opts.sandboxId, ownerId: this.opts.ownerId, full: true },
        );
        this.opts.onHydrate?.(res);
        await this.opts.onResync?.();
      } catch (err) {
        this.opts.onError?.("resync", err);
      }
    });
  }

  private trackSync(fn: () => Promise<void>): void {
    const prev = this.inFlightSync ?? Promise.resolve();
    const next = prev.then(fn, fn);
    this.inFlightSync = next;
    void next.finally(() => {
      if (this.inFlightSync === next) {
        this.inFlightSync = undefined;
      }
    });
  }

  private async runSseLoop(signal: AbortSignal): Promise<void> {
    const baseMs = this.opts.backoffBaseMs ?? 200;
    const maxMs = this.opts.backoffMaxMs ?? 10_000;
    let attempt = 0;

    while (!signal.aborted) {
      try {
        const stream = this.opts.strata.streamHomeEvents(this.opts.sandboxId, signal);
        for await (const ev of stream) {
          if (signal.aborted) break;
          attempt = 0;
          if (ev.type === "resync_required") {
            this.triggerFullResync(signal);
          } else {
            this.scheduleFlush(signal);
          }
        }
        if (signal.aborted) break;
        attempt += 1;
      } catch (err) {
        if (signal.aborted) break;
        attempt += 1;
        this.opts.onError?.("sse", err);
      }

      if (signal.aborted) break;
      const delay = Math.min(maxMs, baseMs * 2 ** Math.max(0, attempt - 1));
      await abortableSleep(delay, signal);
    }
  }

  private async runDrivePollLoop(signal: AbortSignal): Promise<void> {
    const intervalMs = this.opts.drivePollIntervalMs ?? 5_000;

    while (!signal.aborted) {
      await abortableSleep(intervalMs, signal);
      if (signal.aborted) break;

      try {
        const prior = await this.opts.stateRepo.get(this.opts.sandboxId);
        const localVersion = Number(prior?.driveBaseVersion ?? "0") || 0;
        const page = await this.opts.drive.getChanges(this.opts.sandboxId, this.opts.ownerId, 0, 1);
        if (page.current_version > localVersion && !signal.aborted) {
          const res = await hydrateSandboxHome(
            {
              drive: this.opts.drive,
              strata: this.opts.strata,
              lock: this.opts.lock,
              stateRepo: this.opts.stateRepo,
              limits: this.opts.limits,
            },
            { sandboxId: this.opts.sandboxId, ownerId: this.opts.ownerId },
          );
          this.opts.onHydrate?.(res);
        }
      } catch (err) {
        if (signal.aborted) break;
        this.opts.onError?.("poll", err);
      }
    }
  }
}
