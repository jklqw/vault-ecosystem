import { randomUUID } from "node:crypto";
import { Writable } from "node:stream";
import Fastify from "fastify";
import pino from "pino";
import { Redis } from "ioredis";
import { PrismaClient } from "@prisma/client";
import { describe, expect, it, vi } from "vitest";
import { loadEnv } from "../config/env.js";
import { audit } from "./audit.js";
import { createPinoRedactConfig, redactAuditMetadata, REDACT_CENSOR } from "./redaction.js";
import {
  computeHookSignature,
  RedisDeliveryReplayGuard,
  strataHooksRoutes,
  type RedisReplayClient,
} from "../routes/strata-hooks.js";

describe("secret redaction and audit integrity (H051)", () => {
  it("redacts headers, tokens, secrets, private keys, and derived key material in Pino logs", () => {
    let rawOutput = "";
    const dest = new Writable({
      write(chunk: Buffer, _enc, cb) {
        rawOutput += chunk.toString("utf8");
        cb();
      },
    });
    const logger = pino({ redact: createPinoRedactConfig() }, dest);

    const canaryAuth = "Bearer super-secret-auth-9988";
    const canaryCookie = "webide_session=sess-secret-1122";
    const canaryCsrf = "csrf-secret-3344";
    const canarySig = "sha256=abcdef1234567890";
    const canaryPassword = "pw-secret-5566";
    const canaryToken = "tok-secret-7788";
    const canarySecret = "hmac-secret-9900";
    const canaryPrivKey = "PRIVATE-KEY-CANARY-1111";
    const canaryDerivedKey = "derived-32-byte-key-canary-2222";

    logger.info(
      {
        req: {
          headers: {
            authorization: canaryAuth,
            cookie: canaryCookie,
            "x-csrf-token": canaryCsrf,
            "x-strata-signature": canarySig,
          },
          body: {
            password: canaryPassword,
            token: canaryToken,
            secret: canarySecret,
            privateKey: canaryPrivKey,
            key: canaryDerivedKey,
          },
        },
        nested: {
          key: canaryDerivedKey,
          private_key: canaryPrivKey,
          token: canaryToken,
        },
        safeField: "visible-ok",
      },
      "security audit log check",
    );

    for (const canary of [
      canaryAuth,
      canaryCookie,
      canaryCsrf,
      canarySig,
      canaryPassword,
      canaryToken,
      canarySecret,
      canaryPrivKey,
      canaryDerivedKey,
    ]) {
      expect(rawOutput).not.toContain(canary);
    }
    expect(rawOutput).toContain(REDACT_CENSOR);
    expect(rawOutput).toContain("visible-ok");
  });

  it("redacts nested metadata, Bearer tokens, cookies, and PEM blocks before saving AuditEvent", async () => {
    let savedMeta: unknown;
    const mockPrisma = {
      auditEvent: {
        create: vi.fn(async ({ data }: { data: { metadataJson?: unknown } }) => {
          savedMeta = data.metadataJson;
          return data;
        }),
      },
    } as unknown as PrismaClient;

    const pem = "-----BEGIN PRIVATE KEY-----\nMIIEvAIBADANBg\n-----END PRIVATE KEY-----";
    await audit(mockPrisma, {
      action: "ssh_key.created",
      outcome: "success",
      userId: "u_alice",
      metadata: {
        keyId: "key_01",
        fingerprint: "SHA256:safeFingerprint",
        key: "raw-derived-key-secret",
        privateKey: "ssh-priv-secret",
        nested: [
          {
            authorization: "Bearer secret-tok-abc",
            detail: `Header Bearer inline-tok-xyz and webide_session=inline-sess and ${pem}`,
          },
        ],
      },
    });

    const serialized = JSON.stringify(savedMeta);
    expect(serialized).not.toContain("raw-derived-key-secret");
    expect(serialized).not.toContain("ssh-priv-secret");
    expect(serialized).not.toContain("secret-tok-abc");
    expect(serialized).not.toContain("inline-tok-xyz");
    expect(serialized).not.toContain("inline-sess");
    expect(serialized).not.toContain("MIIEvAIBADANBg");
    expect(serialized).toContain("key_01");
    expect(serialized).toContain("SHA256:safeFingerprint");
    expect(redactAuditMetadata(undefined)).toBeUndefined();
  });

  it("rejects duplicate hook delivery_id across replicas using live Redis 7", async () => {
    const env = loadEnv(process.env);
    const redisA = new Redis(env.REDIS_URL);
    const redisB = new Redis(env.REDIS_URL);
    const secret = "h051-redis-replay-secret-123456";
    const now = Math.floor(Date.now() / 1000);
    const deliveryId = `dlv-h051-${randomUUID()}`;

    const buildHookApp = async (redis: Redis) => {
      const app = Fastify();
      app.decorate("env", { ...env, STRATA_HOOK_SECRET: secret });
      app.decorate("redis", redis);
      await app.register(strataHooksRoutes, {
        secret,
        nowSecondsFn: () => now,
        handler: {
          onPreStart: async () => {},
          onPostStop: async () => {},
        },
      });
      return app;
    };

    const appA = await buildHookApp(redisA);
    const appB = await buildHookApp(redisB);

    const payload = JSON.stringify({
      event: "pre_start",
      sandbox_id: "sbx_h051",
      owner_id: "u_alice",
      name: "box",
      username: "alice",
      attempt: 1,
      delivery_id: deliveryId,
      ts: now,
    });
    const sig = computeHookSignature(secret, String(now), Buffer.from(payload, "utf8"));
    const headers = {
      "Content-Type": "application/json",
      "X-Strata-Timestamp": String(now),
      "X-Strata-Signature": sig,
      "X-Strata-Delivery-ID": deliveryId,
    };

    try {
      const first = await appA.inject({ method: "POST", url: "/internal/strata/hooks", headers, payload });
      expect(first.statusCode).toBe(200);

      // Replica B sees delivery_id via shared Redis -> 409 duplicate_delivery
      const replay = await appB.inject({ method: "POST", url: "/internal/strata/hooks", headers, payload });
      expect(replay.statusCode).toBe(409);
      expect(replay.json().code).toBe("duplicate_delivery");
    } finally {
      await appA.close();
      await appB.close();
      redisA.disconnect();
      redisB.disconnect();
    }
  });

  it("falls back to in-memory replay guard when Redis throws", async () => {
    const reasons: string[] = [];
    const brokenRedis: RedisReplayClient = {
      exists: vi.fn(async () => {
        throw new Error("ECONNREFUSED");
      }),
      set: vi.fn(async () => {
        throw new Error("ECONNREFUSED");
      }),
    };
    const guard = new RedisDeliveryReplayGuard(brokenRedis, 600_000, (r) => reasons.push(r));

    expect(await guard.has("dlv-fallback-1")).toBe(false);
    await guard.record("dlv-fallback-1");
    expect(await guard.has("dlv-fallback-1")).toBe(true);
    expect(reasons).toEqual(["ECONNREFUSED", "ECONNREFUSED"]);
  });
});
