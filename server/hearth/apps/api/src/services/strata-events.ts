import type { FastifyBaseLogger } from "fastify";
import type { StrataEvent } from "@hearth/strata-client";
import type { AbusePolicyHandler } from "./abuse-policy.js";

export interface StrataEventStreamSource {
  streamEvents(params?: {
    owner?: string | undefined;
    sandboxId?: string | undefined;
    lastEventId?: string | undefined;
    signal?: AbortSignal | undefined;
  }): AsyncGenerator<StrataEvent>;
}

export interface StrataEventRepository {
  updateSandboxState(strataSandboxId: string, state: string, event: StrataEvent): Promise<void>;
  recordOOMEvent(strataSandboxId: string, event: StrataEvent): Promise<void>;
  recordQuotaThreshold(ownerId: string, event: StrataEvent): Promise<void>;
  createAbuseIncident(input: {
    ownerId: string;
    strataSandboxId?: string | undefined;
    signal: string;
    evidence: unknown;
    throttled: boolean;
  }): Promise<void>;
}

export interface StrataEventPublisher {
  publish(channel: string, message: string): Promise<void>;
}

export interface StrataEventConsumerOptions {
  client: StrataEventStreamSource;
  repo: StrataEventRepository;
  publisher: StrataEventPublisher;
  abusePolicy?: AbusePolicyHandler | undefined;
  logger?: Pick<FastifyBaseLogger, "debug" | "info" | "warn" | "error"> | undefined;
  owner?: string | undefined;
  sandboxId?: string | undefined;
  initialLastEventId?: string | undefined;
  onEventId?: ((id: string) => void | Promise<void>) | undefined;
  backoffBaseMs?: number | undefined;
  backoffMaxMs?: number | undefined;
  jitterFn?: (() => number) | undefined;
}

const DEFAULT_BACKOFF_BASE_MS = 250;
const DEFAULT_BACKOFF_MAX_MS = 15_000;

export function computeBackoffMs(
  attempt: number,
  baseMs = DEFAULT_BACKOFF_BASE_MS,
  maxMs = DEFAULT_BACKOFF_MAX_MS,
  jitterFn: () => number = Math.random,
): number {
  const exp = Math.min(maxMs, baseMs * 2 ** Math.max(0, attempt));
  const jitter = Math.min(1, Math.max(0, jitterFn()));
  return Math.max(0, Math.round(exp * (0.5 + jitter * 0.5)));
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

function payloadRecord(event: StrataEvent): Record<string, unknown> {
  return event.payload && typeof event.payload === "object"
    ? (event.payload as Record<string, unknown>)
    : {};
}

export async function dispatchStrataEvent(
  event: StrataEvent,
  repo: StrataEventRepository,
  publisher: StrataEventPublisher,
  logger?: Pick<FastifyBaseLogger, "debug" | "info" | "warn" | "error">,
  abusePolicy?: AbusePolicyHandler,
): Promise<void> {
  const payload = payloadRecord(event);
  const serialized = JSON.stringify(event);

  switch (event.type) {
    case "sandbox.state_changed": {
      const sandboxId = event.sandbox_id ?? (typeof payload.sandbox_id === "string" ? payload.sandbox_id : undefined);
      const state = typeof payload.state === "string" ? payload.state : typeof payload.to === "string" ? payload.to : undefined;
      if (!sandboxId || !state) {
        logger?.warn({ eventId: event.id, type: event.type }, "ignoring malformed state_changed event");
        return;
      }
      await repo.updateSandboxState(sandboxId, state, event);
      await publisher.publish(`sandbox:${sandboxId}`, serialized);
      return;
    }

    case "sandbox.oom": {
      const sandboxId = event.sandbox_id ?? (typeof payload.sandbox_id === "string" ? payload.sandbox_id : undefined);
      if (!sandboxId) {
        logger?.warn({ eventId: event.id, type: event.type }, "ignoring malformed oom event");
        return;
      }
      await repo.recordOOMEvent(sandboxId, event);
      await publisher.publish(`sandbox:${sandboxId}`, serialized);
      return;
    }

    case "quota.disk_threshold": {
      const ownerId = event.owner_id ?? (typeof payload.owner_id === "string" ? payload.owner_id : undefined);
      if (!ownerId) {
        logger?.warn({ eventId: event.id, type: event.type }, "ignoring malformed quota event");
        return;
      }
      await repo.recordQuotaThreshold(ownerId, event);
      await publisher.publish(`quota:${ownerId}`, serialized);
      return;
    }

    case "abuse.suspect": {
      const ownerId = event.owner_id ?? (typeof payload.owner_id === "string" ? payload.owner_id : undefined);
      const signal = typeof payload.signal === "string" ? payload.signal : "unknown";
      if (!ownerId) {
        logger?.warn({ eventId: event.id, type: event.type }, "ignoring malformed abuse event");
        return;
      }
      const sandboxId = event.sandbox_id ?? (typeof payload.sandbox_id === "string" ? payload.sandbox_id : undefined);
      if (abusePolicy) {
        await abusePolicy.handleAbuseSuspect({
          ownerId,
          strataSandboxId: sandboxId,
          signal,
          evidence: payload.evidence ?? payload,
          throttled: Boolean(payload.throttled),
        });
      } else {
        await repo.createAbuseIncident({
          ownerId,
          strataSandboxId: sandboxId,
          signal,
          evidence: payload.evidence ?? payload,
          throttled: Boolean(payload.throttled),
        });
      }
      await publisher.publish(`abuse:${ownerId}`, serialized);
      if (sandboxId) {
        await publisher.publish(`sandbox:${sandboxId}`, serialized);
      }
      return;
    }

    default:
      logger?.debug({ eventId: event.id, type: event.type }, "ignoring unhandled strata event type");
  }
}

export class StrataEventConsumer {
  private readonly opts: StrataEventConsumerOptions;
  private lastEventId?: string | undefined;
  private controller?: AbortController | undefined;
  private loopPromise?: Promise<void> | undefined;
  private readonly seenIds = new Set<string>();
  private readonly seenOrder: string[] = [];
  private readonly maxSeenIds = 1_000;

  constructor(opts: StrataEventConsumerOptions) {
    this.opts = opts;
    this.lastEventId = opts.initialLastEventId;
  }

  getLastEventId(): string | undefined {
    return this.lastEventId;
  }

  isRunning(): boolean {
    return this.loopPromise !== undefined;
  }

  start(externalSignal?: AbortSignal): void {
    if (this.loopPromise) {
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

    this.loopPromise = this.runLoop(controller.signal).finally(() => {
      if (externalSignal) {
        externalSignal.removeEventListener("abort", onExternalAbort);
      }
      this.controller = undefined;
      this.loopPromise = undefined;
    });
  }

  async stop(): Promise<void> {
    this.controller?.abort();
    if (this.loopPromise) {
      await this.loopPromise;
    }
  }

  private rememberId(id: string): boolean {
    if (this.seenIds.has(id)) {
      return false;
    }
    this.seenIds.add(id);
    this.seenOrder.push(id);
    if (this.seenOrder.length > this.maxSeenIds) {
      const oldest = this.seenOrder.shift();
      if (oldest !== undefined) {
        this.seenIds.delete(oldest);
      }
    }
    return true;
  }

  private async runLoop(signal: AbortSignal): Promise<void> {
    const baseMs = this.opts.backoffBaseMs ?? DEFAULT_BACKOFF_BASE_MS;
    const maxMs = this.opts.backoffMaxMs ?? DEFAULT_BACKOFF_MAX_MS;
    const jitterFn = this.opts.jitterFn ?? Math.random;
    let attempt = 0;

    while (!signal.aborted) {
      try {
        const stream = this.opts.client.streamEvents({
          owner: this.opts.owner,
          sandboxId: this.opts.sandboxId,
          lastEventId: this.lastEventId,
          signal,
        });

        let receivedAny = false;
        for await (const event of stream) {
          if (signal.aborted) break;
          receivedAny = true;
          attempt = 0;

          if (event.id) {
            if (!this.rememberId(event.id)) {
              continue;
            }
          }

          await dispatchStrataEvent(
            event,
            this.opts.repo,
            this.opts.publisher,
            this.opts.logger,
            this.opts.abusePolicy,
          );

          if (event.id) {
            this.lastEventId = event.id;
            await this.opts.onEventId?.(event.id);
          }
        }

        if (signal.aborted) break;
        if (!receivedAny) {
          attempt += 1;
        }
      } catch (err) {
        if (signal.aborted) break;
        attempt += 1;
        this.opts.logger?.warn(
          {
            err: err instanceof Error ? err.message : String(err),
            attempt,
            lastEventId: this.lastEventId,
          },
          "strata SSE stream interrupted; scheduling reconnect",
        );
      }

      if (signal.aborted) break;
      const delay = computeBackoffMs(Math.max(0, attempt - 1), baseMs, maxMs, jitterFn);
      await abortableSleep(delay, signal);
    }
  }
}
