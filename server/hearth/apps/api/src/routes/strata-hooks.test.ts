import Fastify from "fastify";
import { describe, expect, it, vi } from "vitest";
import { loadEnv } from "../config/env.js";
import {
  InMemoryReplayGuard,
  computeHookSignature,
  createDatabaseStrataHookHandler,
  strataHooksRoutes,
  type StrataHookHandler,
} from "./strata-hooks.js";

const SECRET = "strata-hook-hmac-secret-test-123456";
const FIXED_NOW = 1_750_000_000;

function makeApp(opts?: {
  secret?: string;
  handler?: StrataHookHandler;
  nowSecondsFn?: () => number;
}) {
  const app = Fastify();
  app.decorate(
    "env",
    loadEnv({
      DATABASE_URL: "postgresql://x",
      REDIS_URL: "redis://x",
      SESSION_SECRET: "a".repeat(32),
      RUNNER_SHARED_SECRET: "b".repeat(32),
      STRATA_HOOK_SECRET: opts?.secret ?? SECRET,
    }),
  );
  return app
    .register(strataHooksRoutes, {
      ...(opts?.secret !== undefined ? { secret: opts.secret } : {}),
      ...(opts?.handler ? { handler: opts.handler } : {}),
      replayGuard: new InMemoryReplayGuard(600_000, () => FIXED_NOW * 1000),
      nowSecondsFn: opts?.nowSecondsFn ?? (() => FIXED_NOW),
    })
    .then(() => app);
}

function signPayload(payloadObj: Record<string, unknown>, ts = FIXED_NOW, secret = SECRET) {
  const raw = JSON.stringify(payloadObj);
  const sig = computeHookSignature(secret, String(ts), Buffer.from(raw, "utf8"));
  return {
    raw,
    headers: {
      "Content-Type": "application/json",
      "X-Strata-Timestamp": String(ts),
      "X-Strata-Signature": sig,
      "X-Strata-Event": String(payloadObj.event ?? ""),
      ...(payloadObj.delivery_id ? { "X-Strata-Delivery-ID": String(payloadObj.delivery_id) } : {}),
    },
  };
}

const basePayload = {
  event: "pre_start",
  sandbox_id: "sbx_01",
  owner_id: "u_alice",
  name: "dev-box",
  username: "alice",
  attempt: 1,
  delivery_id: "dlv_01",
  ts: FIXED_NOW,
};

describe("strataHooksRoutes (H018 — Contract A.3 security)", () => {
  it("accepts valid signed pre_start and rejects duplicate delivery_id replay", async () => {
    const handler: StrataHookHandler = {
      onPreStart: vi.fn(async () => {}),
      onPostStop: vi.fn(async () => {}),
    };
    const app = await makeApp({ handler });
    const { raw, headers } = signPayload(basePayload);

    const ok = await app.inject({
      method: "POST",
      url: "/internal/strata/hooks",
      headers,
      payload: raw,
    });
    expect(ok.statusCode).toBe(200);
    expect(handler.onPreStart).toHaveBeenCalledTimes(1);

    // Replay with same delivery_id -> 409 duplicate_delivery.
    const replay = await app.inject({
      method: "POST",
      url: "/internal/strata/hooks",
      headers,
      payload: raw,
    });
    expect(replay.statusCode).toBe(409);
    expect(replay.json().code).toBe("duplicate_delivery");
    expect(handler.onPreStart).toHaveBeenCalledTimes(1);

    await app.close();
  });

  it("fails closed with 503 when STRATA_HOOK_SECRET is unset", async () => {
    const app = await makeApp({ secret: "" });
    const { raw, headers } = signPayload(basePayload);
    const res = await app.inject({
      method: "POST",
      url: "/internal/strata/hooks",
      headers,
      payload: raw,
    });
    expect(res.statusCode).toBe(503);
    expect(res.json().code).toBe("hooks_unconfigured");
    await app.close();
  });

  it("rejects missing signature, malformed header, wrong secret, and tampered body", async () => {
    const app = await makeApp();
    const { raw, headers } = signPayload(basePayload);

    // Missing signature.
    const { "X-Strata-Signature": _omit, ...noSig } = headers;
    expect(
      (await app.inject({ method: "POST", url: "/internal/strata/hooks", headers: noSig, payload: raw }))
        .statusCode,
    ).toBe(401);

    // Malformed signature.
    expect(
      (
        await app.inject({
          method: "POST",
          url: "/internal/strata/hooks",
          headers: { ...headers, "X-Strata-Signature": "md5=deadbeef" },
          payload: raw,
        })
      ).statusCode,
    ).toBe(401);

    // Wrong secret.
    const wrong = signPayload(basePayload, FIXED_NOW, "wrong-secret-abcdef");
    expect(
      (
        await app.inject({
          method: "POST",
          url: "/internal/strata/hooks",
          headers: wrong.headers,
          payload: wrong.raw,
        })
      ).statusCode,
    ).toBe(401);

    // Tampered body (even whitespace/field change invalidates HMAC).
    expect(
      (
        await app.inject({
          method: "POST",
          url: "/internal/strata/hooks",
          headers,
          payload: raw.replace("dev-box", "evil-bx"),
        })
      ).statusCode,
    ).toBe(401);

    await app.close();
  });

  it("rejects stale (>5 min old), future (>5 min ahead), and mismatched body ts", async () => {
    const app = await makeApp();

    const stale = signPayload({ ...basePayload, ts: FIXED_NOW - 301 }, FIXED_NOW - 301);
    expect(
      (
        await app.inject({
          method: "POST",
          url: "/internal/strata/hooks",
          headers: stale.headers,
          payload: stale.raw,
        })
      ).statusCode,
    ).toBe(401);

    const future = signPayload({ ...basePayload, ts: FIXED_NOW + 301 }, FIXED_NOW + 301);
    expect(
      (
        await app.inject({
          method: "POST",
          url: "/internal/strata/hooks",
          headers: future.headers,
          payload: future.raw,
        })
      ).statusCode,
    ).toBe(401);

    // Valid header ts, different body ts.
    const mismatch = signPayload({ ...basePayload, ts: FIXED_NOW - 10 }, FIXED_NOW);
    expect(
      (
        await app.inject({
          method: "POST",
          url: "/internal/strata/hooks",
          headers: mismatch.headers,
          payload: mismatch.raw,
        })
      ).statusCode,
    ).toBe(401);

    await app.close();
  });

  it("returns 503 when post_stop fails and allows subsequent retry with same delivery_id", async () => {
    let calls = 0;
    const handler: StrataHookHandler = {
      onPreStart: vi.fn(async () => {}),
      onPostStop: vi.fn(async () => {
        calls += 1;
        if (calls === 1) throw new Error("Drive flush failed");
      }),
    };
    const app = await makeApp({ handler });

    const attempt1 = signPayload({ ...basePayload, event: "post_stop", delivery_id: "dlv_stop", attempt: 1 });
    const r1 = await app.inject({
      method: "POST",
      url: "/internal/strata/hooks",
      headers: attempt1.headers,
      payload: attempt1.raw,
    });
    expect(r1.statusCode).toBe(503);
    expect(r1.json().code).toBe("hook_handler_failed");

    // Retry with same delivery_id and attempt=2 succeeds because attempt 1 failed.
    const attempt2 = signPayload({ ...basePayload, event: "post_stop", delivery_id: "dlv_stop", attempt: 2 });
    const r2 = await app.inject({
      method: "POST",
      url: "/internal/strata/hooks",
      headers: attempt2.headers,
      payload: attempt2.raw,
    });
    expect(r2.statusCode).toBe(200);
    expect(calls).toBe(2);

    await app.close();
  });

  it("wires createDatabaseStrataHookHandler to update sandbox state and record audit events", async () => {
    const update = vi.fn(async () => ({}));
    const createAudit = vi.fn(async () => ({}));
    const handler = createDatabaseStrataHookHandler({
      sandboxRecord: {
        findFirst: vi.fn(async () => ({ id: "rec_123" })),
        update,
      },
      auditEvent: {
        create: createAudit,
      },
    });

    await handler.onPreStart({ ...basePayload, event: "pre_start", delivery_id: "dlv_db_1" });
    expect(update).toHaveBeenCalledWith(
      expect.objectContaining({
        where: { id: "rec_123" },
        data: expect.objectContaining({ state: "starting" }),
      }),
    );
    expect(createAudit).toHaveBeenCalledWith(
      expect.objectContaining({
        data: expect.objectContaining({ action: "strata.hook.pre_start", outcome: "success" }),
      }),
    );

    await handler.onPostStop({ ...basePayload, event: "post_stop", delivery_id: "dlv_db_2" });
    expect(update).toHaveBeenCalledWith(
      expect.objectContaining({
        where: { id: "rec_123" },
        data: expect.objectContaining({ state: "stopped" }),
      }),
    );
    expect(createAudit).toHaveBeenCalledWith(
      expect.objectContaining({
        data: expect.objectContaining({ action: "strata.hook.post_stop", outcome: "success" }),
      }),
    );
  });
});
