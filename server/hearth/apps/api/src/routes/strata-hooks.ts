import { createHash, createHmac, timingSafeEqual } from "node:crypto";
import type { FastifyInstance } from "fastify";
import { z } from "zod";

const MAX_TIMESTAMP_SKEW_SECONDS = 300; // ±5 minutes per Strata Contract A.3
const DEFAULT_REPLAY_WINDOW_MS = 10 * 60 * 1000; // ≥10 min per Strata Contract A.3
const SIGNATURE_RE = /^sha256=([0-9a-f]{64})$/;
const TIMESTAMP_RE = /^\d+$/;

export const StrataHookPayloadSchema = z.object({
  event: z.enum(["pre_start", "post_stop"]),
  sandbox_id: z.string().min(1).max(128),
  owner_id: z.string().min(1).max(128),
  name: z.string().min(1).max(150),
  username: z.string().min(1).max(64),
  attempt: z.number().int().min(1),
  delivery_id: z.string().min(1).max(128).optional(),
  ts: z.number().int(),
});

export type StrataHookPayload = z.infer<typeof StrataHookPayloadSchema>;

export interface StrataHookHandler {
  onPreStart(payload: StrataHookPayload): Promise<void>;
  onPostStop(payload: StrataHookPayload): Promise<void>;
}

export function createDatabaseStrataHookHandler(prisma: {
  sandboxRecord: {
    findFirst: (args: {
      where: { strataSandboxId: string; ownerId: string; deletedAt: null };
    }) => Promise<{ id: string } | null>;
    update: (args: {
      where: { id: string };
      data: { lastActivityAt?: Date; state?: string };
    }) => Promise<unknown>;
  };
  auditEvent: {
    create: (args: {
      data: {
        action: string;
        outcome: string;
        userId?: string | null;
        metadata?: Record<string, unknown>;
      };
    }) => Promise<unknown>;
  };
}): StrataHookHandler {
  async function recordHook(payload: StrataHookPayload, nextState?: string): Promise<void> {
    const now = new Date();
    const record = await prisma.sandboxRecord.findFirst({
      where: {
        strataSandboxId: payload.sandbox_id,
        ownerId: payload.owner_id,
        deletedAt: null,
      },
    });
    if (record) {
      await prisma.sandboxRecord.update({
        where: { id: record.id },
        data: {
          lastActivityAt: now,
          ...(nextState ? { state: nextState } : {}),
        },
      });
    }
    await prisma.auditEvent.create({
      data: {
        action: `strata.hook.${payload.event}`,
        outcome: "success",
        userId: payload.owner_id,
        metadata: {
          sandboxId: payload.sandbox_id,
          sandboxRecordId: record?.id ?? null,
          attempt: payload.attempt,
          ...(payload.delivery_id ? { deliveryId: payload.delivery_id } : {}),
        },
      },
    });
  }

  return {
    async onPreStart(payload) {
      await recordHook(payload, "starting");
    },
    async onPostStop(payload) {
      await recordHook(payload, "stopped");
    },
  };
}

/**
 * Convenience adapter connecting A.3 `pre_start` / `post_stop` hooks to
 * `sync-worker`'s `hydrateSandboxHome` and `flushSandboxHome` (H028).
 */
export function createHomeSyncHookHandler(callbacks: {
  hydrate: (params: { sandboxId: string; ownerId: string }) => Promise<unknown>;
  flush: (params: { sandboxId: string; ownerId: string }) => Promise<unknown>;
}): StrataHookHandler {
  return {
    async onPreStart(payload) {
      await callbacks.hydrate({ sandboxId: payload.sandbox_id, ownerId: payload.owner_id });
    },
    async onPostStop(payload) {
      await callbacks.flush({ sandboxId: payload.sandbox_id, ownerId: payload.owner_id });
    },
  };
}

export interface DeliveryReplayGuard {
  has(deliveryId: string): boolean | Promise<boolean>;
  record(deliveryId: string): void | Promise<void>;
}

export interface RedisReplayClient {
  exists(key: string): Promise<number>;
  set(key: string, value: string, expiryMode: "EX", ttlSeconds: number, mode: "NX"): Promise<string | null>;
}

/**
 * Multi-replica Redis-backed replay guard (`SET hearth:hook-delivery:<sha256> 1 EX 600 NX`).
 * Falls back automatically to `InMemoryReplayGuard` if Redis errors or is unavailable.
 */
export class RedisDeliveryReplayGuard implements DeliveryReplayGuard {
  private readonly redis: RedisReplayClient;
  private readonly ttlSeconds: number;
  private readonly fallback: InMemoryReplayGuard;
  private readonly onFallback?: ((reason: string) => void) | undefined;

  constructor(
    redis: RedisReplayClient,
    ttlMs = DEFAULT_REPLAY_WINDOW_MS,
    onFallback?: (reason: string) => void,
    nowFn: () => number = Date.now,
  ) {
    this.redis = redis;
    this.ttlSeconds = Math.max(1, Math.ceil(ttlMs / 1000));
    this.fallback = new InMemoryReplayGuard(ttlMs, nowFn);
    this.onFallback = onFallback;
  }

  private key(deliveryId: string): string {
    const digest = createHash("sha256").update(deliveryId, "utf8").digest("hex");
    return `hearth:hook-delivery:${digest}`;
  }

  async has(deliveryId: string): Promise<boolean> {
    if (this.fallback.has(deliveryId)) {
      return true;
    }
    try {
      const exists = await this.redis.exists(this.key(deliveryId));
      return exists > 0;
    } catch (err) {
      this.onFallback?.(err instanceof Error ? err.message : "redis_exists_failed");
      return this.fallback.has(deliveryId);
    }
  }

  async record(deliveryId: string): Promise<void> {
    try {
      await this.redis.set(this.key(deliveryId), "1", "EX", this.ttlSeconds, "NX");
    } catch (err) {
      this.onFallback?.(err instanceof Error ? err.message : "redis_set_failed");
      this.fallback.record(deliveryId);
    }
  }
}

export class InMemoryReplayGuard implements DeliveryReplayGuard {
  private readonly seen = new Map<string, number>();
  private readonly ttlMs: number;
  private readonly nowFn: () => number;

  constructor(ttlMs = DEFAULT_REPLAY_WINDOW_MS, nowFn: () => number = Date.now) {
    this.ttlMs = ttlMs;
    this.nowFn = nowFn;
  }

  private prune(now: number): void {
    for (const [id, expiresAt] of this.seen.entries()) {
      if (expiresAt <= now) {
        this.seen.delete(id);
      }
    }
  }

  has(deliveryId: string): boolean {
    const now = this.nowFn();
    this.prune(now);
    const expiresAt = this.seen.get(deliveryId);
    return expiresAt !== undefined && expiresAt > now;
  }

  record(deliveryId: string): void {
    const now = this.nowFn();
    this.prune(now);
    this.seen.set(deliveryId, now + this.ttlMs);
  }
}

export function computeHookSignature(secret: string, timestamp: string, rawBody: Buffer): string {
  const mac = createHmac("sha256", secret);
  mac.update(timestamp, "utf8");
  mac.update(".", "utf8");
  mac.update(rawBody);
  return `sha256=${mac.digest("hex")}`;
}

export function verifyHookSignature(
  secret: string,
  timestamp: string,
  rawBody: Buffer,
  signatureHeader: string,
): boolean {
  const match = SIGNATURE_RE.exec(signatureHeader);
  if (!match) {
    return false;
  }
  const expected = computeHookSignature(secret, timestamp, rawBody);
  const a = Buffer.from(expected, "utf8");
  const b = Buffer.from(signatureHeader, "utf8");
  return a.length === b.length && timingSafeEqual(a, b);
}

export interface StrataHooksRouteOptions {
  secret?: string | undefined;
  handler?: StrataHookHandler | undefined;
  replayGuard?: DeliveryReplayGuard | undefined;
  nowSecondsFn?: (() => number) | undefined;
}

const noopHandler: StrataHookHandler = {
  async onPreStart() {},
  async onPostStop() {},
};

/**
 * Strata Contract A.3 Signed Lifecycle Webhook Receiver (`POST /internal/strata/hooks`).
 *
 * Security invariants:
 * - Fail-closed (`503`) if `STRATA_HOOK_SECRET` is unset/empty.
 * - Verifies exact raw wire bytes using HMAC-SHA256(`secret`, `${ts}.${rawBody}`)
 *   and `crypto.timingSafeEqual`.
 * - Rejects timestamp skew > ±300s (`401`).
 * - Rejects `payload.ts !== Number(X-Strata-Timestamp)` (`401`).
 * - Rejects duplicate already-succeeded `delivery_id` within 10-minute window (`409`).
 * - Returns `503` if handler throws (ensuring Strata never evicts unsaved Home data).
 */
export async function strataHooksRoutes(
  app: FastifyInstance,
  opts: StrataHooksRouteOptions = {},
): Promise<void> {
  const secret = opts.secret ?? app.env.STRATA_HOOK_SECRET;
  const handler =
    opts.handler ??
    app.strataHookHandler ??
    (app.hasDecorator("prisma") && app.prisma
      ? createDatabaseStrataHookHandler(app.prisma as unknown as Parameters<typeof createDatabaseStrataHookHandler>[0])
      : noopHandler);
  const replayGuard =
    opts.replayGuard ??
    (app.hasDecorator("redis") && app.redis
      ? new RedisDeliveryReplayGuard(app.redis, DEFAULT_REPLAY_WINDOW_MS, (reason) => {
          app.log.warn({ reason }, "hook replay guard falling back to in-memory store");
        })
      : new InMemoryReplayGuard());
  const nowSecondsFn = opts.nowSecondsFn ?? (() => Math.floor(Date.now() / 1000));

  // Preserve exact raw wire bytes for HMAC verification inside this plugin scope.
  app.addContentTypeParser("application/json", { parseAs: "buffer" }, (_req, body, done) => {
    done(null, body);
  });

  app.post("/internal/strata/hooks", async (request, reply) => {
    if (!secret || secret.trim().length === 0) {
      return reply.status(503).send({
        code: "hooks_unconfigured",
        message: "Strata hook secret is not configured",
      });
    }

    const tsHeader = request.headers["x-strata-timestamp"];
    const sigHeader = request.headers["x-strata-signature"];
    const deliveryHeader = request.headers["x-strata-delivery-id"];
    const eventHeader = request.headers["x-strata-event"];

    if (typeof tsHeader !== "string" || !TIMESTAMP_RE.test(tsHeader)) {
      return reply.status(401).send({ code: "invalid_timestamp", message: "Invalid timestamp header" });
    }
    if (typeof sigHeader !== "string" || !SIGNATURE_RE.test(sigHeader)) {
      return reply.status(401).send({ code: "invalid_signature", message: "Invalid signature header" });
    }

    const tsSeconds = Number(tsHeader);
    const nowSeconds = nowSecondsFn();
    if (!Number.isSafeInteger(tsSeconds) || Math.abs(nowSeconds - tsSeconds) > MAX_TIMESTAMP_SKEW_SECONDS) {
      return reply.status(401).send({
        code: "timestamp_out_of_window",
        message: "Timestamp outside 5-minute replay window",
      });
    }

    const rawBody = Buffer.isBuffer(request.body)
      ? request.body
      : Buffer.from(typeof request.body === "string" ? request.body : "", "utf8");

    if (!verifyHookSignature(secret, tsHeader, rawBody, sigHeader)) {
      return reply.status(401).send({ code: "invalid_signature", message: "Signature verification failed" });
    }

    let json: unknown;
    try {
      json = JSON.parse(rawBody.toString("utf8"));
    } catch {
      return reply.status(400).send({ code: "invalid_json", message: "Malformed JSON body" });
    }

    const parsed = StrataHookPayloadSchema.safeParse(json);
    if (!parsed.success) {
      return reply.status(400).send({ code: "invalid_payload", message: "Invalid hook payload" });
    }
    const payload = parsed.data;

    if (payload.ts !== tsSeconds) {
      return reply.status(401).send({
        code: "timestamp_mismatch",
        message: "Payload ts does not match X-Strata-Timestamp header",
      });
    }

    if (typeof eventHeader === "string" && eventHeader !== payload.event) {
      return reply.status(400).send({
        code: "event_mismatch",
        message: "X-Strata-Event does not match payload event",
      });
    }

    const deliveryId =
      payload.delivery_id ?? (typeof deliveryHeader === "string" ? deliveryHeader : undefined);
    if (
      payload.delivery_id &&
      typeof deliveryHeader === "string" &&
      deliveryHeader !== payload.delivery_id
    ) {
      return reply.status(400).send({
        code: "delivery_id_mismatch",
        message: "X-Strata-Delivery-ID does not match payload delivery_id",
      });
    }

    if (deliveryId && (await replayGuard.has(deliveryId))) {
      return reply.status(409).send({
        code: "duplicate_delivery",
        message: "Delivery ID already processed",
      });
    }

    try {
      if (payload.event === "pre_start") {
        await handler.onPreStart(payload);
      } else {
        await handler.onPostStop(payload);
      }
    } catch {
      // Do NOT record delivery_id on failure so Strata can retry post_stop safely.
      request.log.warn(
        { event: payload.event, sandboxId: payload.sandbox_id, attempt: payload.attempt },
        "strata hook handler failed",
      );
      return reply.status(503).send({
        code: "hook_handler_failed",
        message: "Lifecycle hook handler failed",
      });
    }

    if (deliveryId) {
      await replayGuard.record(deliveryId);
    }

    return reply.status(200).send({ ok: true, event: payload.event });
  });
}
