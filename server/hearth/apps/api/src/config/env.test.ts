import { describe, expect, it } from "vitest";
import { loadEnv } from "./env.js";

const base = {
  DATABASE_URL: "postgresql://x",
  REDIS_URL: "redis://x",
  SESSION_SECRET: "a".repeat(32),
  RUNNER_SHARED_SECRET: "b".repeat(32),
};

describe("loadEnv", () => {
  it("applies defaults and marks non-production", () => {
    const env = loadEnv(base);
    expect(env.API_PORT).toBe(3001);
    expect(env.isProduction).toBe(false);
  });

  it("rejects missing required vars", () => {
    expect(() => loadEnv({})).toThrow(/DATABASE_URL/);
  });

  it("rejects short secrets", () => {
    expect(() => loadEnv({ ...base, SESSION_SECRET: "short" })).toThrow(
      /SESSION_SECRET/,
    );
  });

  it("refuses placeholder secrets in production", () => {
    expect(() =>
      loadEnv({
        ...base,
        NODE_ENV: "production",
        SESSION_SECRET: "change-me-generate-with-openssl-rand-hex-32",
      }),
    ).toThrow(/placeholder/);
  });

  it("accepts empty optional Strata env vars and parses configured timeout", () => {
    const env = loadEnv({
      ...base,
      STRATA_BASE_URL: "",
      STRATA_SOCKET_PATH: "",
      STRATA_TOKEN_FILE: "",
      STRATA_REQUEST_TIMEOUT_MS: "5000",
    });
    expect(env.STRATA_BASE_URL).toBeUndefined();
    expect(env.STRATA_SOCKET_PATH).toBeUndefined();
    expect(env.STRATA_TOKEN_FILE).toBeUndefined();
    expect(env.STRATA_REQUEST_TIMEOUT_MS).toBe(5000);
  });
});
