import { PrismaClient } from "@prisma/client";
import { Redis } from "ioredis";
import { describe, expect, it, vi } from "vitest";
import { createHearthMetrics, PROMETHEUS_CONTENT_TYPE } from "@ide/contracts";
import { buildApp } from "../app.js";
import { loadEnv } from "../config/env.js";

describe("API ops endpoints (/healthz, /readyz, /metrics) (H053)", () => {
  it("exposes /healthz, /readyz, /api/v1/health, and Prometheus /metrics with optional bearer auth", async () => {
    const env = loadEnv({
      ...process.env,
      METRICS_TOKEN: "metrics-secret-token-h053",
    });
    const metrics = createHearthMetrics();
    metrics.recordSandboxWake("leader", 0.75);
    const mockPrisma = {
      $queryRaw: vi.fn(async () => [{ "?column?": 1 }]),
    } as unknown as PrismaClient;
    const mockRedis = {
      ping: vi.fn(async () => "PONG"),
    } as unknown as Redis;

    const app = await buildApp({ env, prisma: mockPrisma, redis: mockRedis, metrics });
    try {
      const h1 = await app.inject({ method: "GET", url: "/api/v1/health" });
      expect(h1.statusCode).toBe(200);

      const hz = await app.inject({ method: "GET", url: "/healthz" });
      expect(hz.statusCode).toBe(200);
      expect(hz.json().status).toBe("ok");
      expect(hz.json().service).toBe("api");

      const rz = await app.inject({ method: "GET", url: "/readyz" });
      expect(rz.statusCode).toBe(200);
      expect(rz.json().status).toBe("ready");
      expect(rz.json().checks.postgres).toBe("ok");
      expect(rz.json().checks.redis).toBe("ok");

      // Missing/invalid bearer -> 401
      const unauth = await app.inject({ method: "GET", url: "/metrics" });
      expect(unauth.statusCode).toBe(401);
      const badAuth = await app.inject({
        method: "GET",
        url: "/metrics",
        headers: { authorization: "Bearer wrong" },
      });
      expect(badAuth.statusCode).toBe(401);

      // Valid bearer -> 200 text/plain; version=0.0.4
      const ok = await app.inject({
        method: "GET",
        url: "/metrics",
        headers: { authorization: "Bearer metrics-secret-token-h053" },
      });
      expect(ok.statusCode).toBe(200);
      expect(ok.headers["content-type"]).toBe(PROMETHEUS_CONTENT_TYPE);
      expect(ok.body).toContain("# TYPE hearth_http_requests_total counter");
      expect(ok.body).toContain('hearth_http_requests_total{method="GET",service="api",status="200"}');
      expect(ok.body).toContain('hearth_sandbox_wake_total{outcome="leader"} 1');
      expect(ok.body).toContain('hearth_sandbox_wake_duration_seconds_bucket{le="1"} 1');
    } finally {
      await app.close();
    }
  });
});
