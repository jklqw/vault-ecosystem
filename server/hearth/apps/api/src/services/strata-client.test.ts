import { mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { describe, expect, it, vi } from "vitest";
import { StrataError } from "@hearth/strata-client";
import {
  HearthStrataClient,
  checkStrataHealth,
  mapStrataError,
} from "./strata-client.js";

describe("HearthStrataClient", () => {
  it("requires baseUrl or socketPath", () => {
    expect(() => new HearthStrataClient({})).toThrow(
      "Strata client requires STRATA_BASE_URL or STRATA_SOCKET_PATH",
    );
  });

  it("loads bearer token from STRATA_TOKEN_FILE and never leaks it in errors or logs", async () => {
    const dir = mkdtempSync(join(tmpdir(), "hearth-strata-"));
    const tokenPath = join(dir, "token");
    const secret = "super-secret-strata-token-12345";
    writeFileSync(tokenPath, `${secret}\n`, "utf8");

    try {
      const warn = vi.fn();
      let seenAuth = "";
      const mockFetch: typeof globalThis.fetch = async (_url, init) => {
        const headers = (init?.headers ?? {}) as Record<string, string>;
        seenAuth = headers.Authorization ?? "";
        return new Response(
          JSON.stringify({
            code: "unauthorized",
            message: `bad token Bearer ${secret}`,
            request_id: "req_auth_1",
          }),
          { status: 401, headers: { "Content-Type": "application/json" } },
        );
      };

      const client = new HearthStrataClient({
        baseUrl: "http://127.0.0.1:8080",
        tokenFile: tokenPath,
        fetch: mockFetch,
        logger: { debug: vi.fn(), info: vi.fn(), warn, error: vi.fn() },
      });

      await expect(client.host()).rejects.toMatchObject({
        statusCode: 401,
        code: "unauthorized",
      });

      expect(seenAuth).toBe(`Bearer ${secret}`);
      const thrown = await client.host().catch((e: Error) => e.message);
      expect(thrown).not.toContain(secret);
      expect(thrown).toContain("[redacted]");
      expect(JSON.stringify(warn.mock.calls)).not.toContain(secret);
    } finally {
      rmSync(dir, { recursive: true, force: true });
    }
  });

  it("maps 409 capacity_exceeded (with candidates), 409 hydrate_required, and 429 rate_limited", () => {
    const cap = mapStrataError(
      new StrataError(
        409,
        {
          code: "capacity_exceeded",
          message: "host memory full",
          request_id: "req_cap",
          details: { resource: "memory_mb", candidates: ["sbx_old_1", "sbx_old_2"] },
        },
        30,
      ),
    );
    expect(cap.statusCode).toBe(409);
    expect(cap.code).toBe("capacity_exceeded");
    expect(cap.details).toEqual({
      candidates: ["sbx_old_1", "sbx_old_2"],
      retryAfter: 30,
      requestId: "req_cap",
      resource: "memory_mb",
    });

    const hyd = mapStrataError(
      new StrataError(409, {
        code: "hydrate_required",
        message: "sandbox is cold",
        request_id: "req_hyd",
      }),
    );
    expect(hyd.statusCode).toBe(409);
    expect(hyd.code).toBe("hydrate_required");

    const rl = mapStrataError(
      new StrataError(
        429,
        {
          code: "rate_limited",
          message: "slow down",
          request_id: "req_rl",
        },
        12,
      ),
    );
    expect(rl.statusCode).toBe(429);
    expect(rl.code).toBe("rate_limited");
    expect(rl.details).toEqual({ retryAfter: 12, requestId: "req_rl" });
  });

  it("maps abort/timeout errors to 504 strata_timeout", () => {
    const err = new DOMException("aborted", "TimeoutError");
    const mapped = mapStrataError(err);
    expect(mapped.statusCode).toBe(504);
    expect(mapped.code).toBe("strata_timeout");
  });
});

describe("checkStrataHealth", () => {
  it("reports unconfigured when client is undefined", async () => {
    expect(await checkStrataHealth(undefined)).toEqual({
      configured: false,
      status: "unconfigured",
    });
  });

  it("reports ok when both healthz and readyz pass", async () => {
    const client = {
      healthz: vi.fn(async () => ({ status: "ok", version: "0.1.0" })),
      readyz: vi.fn(async () => ({ status: "ok", version: "0.1.0" })),
    };
    const res = await checkStrataHealth(client);
    expect(res.configured).toBe(true);
    expect(res.status).toBe("ok");
    expect(res.healthz?.version).toBe("0.1.0");
  });

  it("reports degraded when readyz is not ready", async () => {
    const client = {
      healthz: vi.fn(async () => ({ status: "ok" })),
      readyz: vi.fn(async () => ({ status: "degraded" })),
    };
    const res = await checkStrataHealth(client);
    expect(res.status).toBe("degraded");
  });

  it("reports unreachable when request fails", async () => {
    const client = {
      healthz: vi.fn(async () => {
        throw new Error("ECONNREFUSED");
      }),
      readyz: vi.fn(async () => ({ status: "ok" })),
    };
    const res = await checkStrataHealth(client);
    expect(res.status).toBe("unreachable");
    expect(res.error).toBe("strata_unavailable");
  });
});
