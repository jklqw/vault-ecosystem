import Fastify from "fastify";
import { describe, expect, it, vi } from "vitest";
import { loadEnv } from "../config/env.js";
import {
  DriveKeyDerivationProvider,
  type KeyDerivationProvider,
} from "../services/key-provider.js";
import { strataKeysRoutes } from "./strata-keys.js";

const CONTRACT_TOKEN = "strata-key-bridge-token-12345";
const DRIVE_TOKEN = "drive-key-service-token-67890";

function makeApp(opts?: { contractToken?: string; provider?: KeyDerivationProvider }) {
  const app = Fastify();
  app.decorate(
    "env",
    loadEnv({
      DATABASE_URL: "postgresql://x",
      REDIS_URL: "redis://x",
      SESSION_SECRET: "a".repeat(32),
      RUNNER_SHARED_SECRET: "b".repeat(32),
      STRATA_CONTRACT_TOKEN: opts?.contractToken ?? CONTRACT_TOKEN,
    }),
  );
  return app
    .register(strataKeysRoutes, {
      ...(opts?.contractToken !== undefined ? { contractToken: opts.contractToken } : {}),
      ...(opts?.provider ? { provider: opts.provider } : {}),
    })
    .then(() => app);
}

describe("strataKeysRoutes (H017 — Contract A.2 bridge)", () => {
  it("derives key via DriveKeyDerivationProvider with Cache-Control: no-store", async () => {
    const derivedBase64 = Buffer.alloc(32, 0xab).toString("base64");
    const mockFetch: typeof globalThis.fetch = vi.fn(async (_url, init) => {
      const headers = (init?.headers ?? {}) as Record<string, string>;
      expect(headers.Authorization).toBe(`Bearer ${DRIVE_TOKEN}`);
      expect(JSON.parse(String(init?.body))).toEqual({
        owner_id: "u_alice",
        purpose: "owner",
        key_version: null,
      });
      return new Response(
        JSON.stringify({ key_id: "drive-v1-abcd1234", key_version: 1, key: derivedBase64 }),
        { status: 200, headers: { "Content-Type": "application/json" } },
      );
    });

    const provider = new DriveKeyDerivationProvider({
      driveApiUrl: "http://127.0.0.1:8000",
      driveServiceToken: DRIVE_TOKEN,
      fetchImpl: mockFetch,
    });
    const app = await makeApp({ provider });

    const res = await app.inject({
      method: "POST",
      url: "/v1/keys:derive",
      headers: { Authorization: `Bearer ${CONTRACT_TOKEN}` },
      payload: { owner_id: "u_alice", purpose: "owner", key_version: null },
    });

    expect(res.statusCode).toBe(200);
    expect(res.headers["cache-control"]).toBe("no-store");
    expect(res.json()).toEqual({
      key_id: "drive-v1-abcd1234",
      key_version: 1,
      key: derivedBase64,
    });
    await app.close();
  });

  it("fails closed with 401 on missing/wrong/unconfigured token", async () => {
    const app = await makeApp({ contractToken: "" });
    const r0 = await app.inject({
      method: "POST",
      url: "/v1/keys:derive",
      headers: { Authorization: "Bearer anything" },
      payload: { owner_id: "u_alice", purpose: "owner" },
    });
    expect(r0.statusCode).toBe(401);
    expect(r0.headers["cache-control"]).toBe("no-store");
    await app.close();

    const app2 = await makeApp();
    expect(
      (await app2.inject({ method: "POST", url: "/v1/keys:derive", payload: { owner_id: "u_alice" } }))
        .statusCode,
    ).toBe(401);
    expect(
      (
        await app2.inject({
          method: "POST",
          url: "/v1/keys:derive",
          headers: { Authorization: "Bearer wrong" },
          payload: { owner_id: "u_alice" },
        })
      ).statusCode,
    ).toBe(401);
    await app2.close();
  });

  it("rejects invalid owner_id, disallowed purpose, and invalid key_version with 400", async () => {
    const app = await makeApp({
      provider: { deriveKey: vi.fn() },
    });
    const headers = { Authorization: `Bearer ${CONTRACT_TOKEN}` };

    for (const payload of [
      { owner_id: "../admin", purpose: "owner" },
      { owner_id: "u_alice", purpose: "invalid" },
      { owner_id: "u_alice", purpose: "owner", key_version: 0 },
    ]) {
      const res = await app.inject({ method: "POST", url: "/v1/keys:derive", headers, payload });
      expect(res.statusCode).toBe(400);
    }
    await app.close();
  });

  it("returns 503 when upstream provider is unconfigured or unreachable", async () => {
    const appUnconf = await makeApp();
    const rUnconf = await appUnconf.inject({
      method: "POST",
      url: "/v1/keys:derive",
      headers: { Authorization: `Bearer ${CONTRACT_TOKEN}` },
      payload: { owner_id: "u_alice", purpose: "owner" },
    });
    expect(rUnconf.statusCode).toBe(503);
    expect(rUnconf.json().code).toBe("key_provider_unconfigured");
    await appUnconf.close();

    const downProvider = new DriveKeyDerivationProvider({
      driveApiUrl: "http://127.0.0.1:8000",
      driveServiceToken: DRIVE_TOKEN,
      fetchImpl: async () => {
        throw new Error("ECONNREFUSED");
      },
    });
    const appDown = await makeApp({ provider: downProvider });
    const rDown = await appDown.inject({
      method: "POST",
      url: "/v1/keys:derive",
      headers: { Authorization: `Bearer ${CONTRACT_TOKEN}` },
      payload: { owner_id: "u_alice", purpose: "owner" },
    });
    expect(rDown.statusCode).toBe(503);
    expect(rDown.json().code).toBe("key_provider_unavailable");
    await appDown.close();
  });
});
