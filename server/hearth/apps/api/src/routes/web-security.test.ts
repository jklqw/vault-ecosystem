import { randomUUID } from "node:crypto";
import type { FastifyInstance } from "fastify";
import { PrismaClient } from "@prisma/client";
import { Redis } from "ioredis";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { buildApp } from "../app.js";
import { loadEnv } from "../config/env.js";
import { CSRF_HEADER } from "../plugins/csrf.js";
// @ts-expect-error -- next.config.mjs is plain ESM config without .d.ts
import nextConfig from "../../../web/next.config.mjs";

function parseCookies(setCookie: string | string[] | undefined): Record<string, string> {
  const out: Record<string, string> = {};
  const list = Array.isArray(setCookie) ? setCookie : setCookie ? [setCookie] : [];
  for (const line of list) {
    const first = line.split(";")[0] ?? "";
    const eq = first.indexOf("=");
    if (eq > 0) {
      out[first.slice(0, eq).trim()] = first.slice(eq + 1).trim();
    }
  }
  return out;
}

describe("Web/API CSP, preview-origin isolation, CSRF, and rate limits (H052)", () => {
  let prisma: PrismaClient;
  let redis: Redis;
  let app: FastifyInstance;
  let userAId = "";
  let userBId = "";
  let userCId = "";

  async function register(prefix: string) {
    const email = `${prefix}-${randomUUID().slice(0, 8)}@hearth.test`;
    const res = await app.inject({
      method: "POST",
      url: "/api/v1/auth/register",
      payload: { email, password: "Str0ng!Password123", displayName: prefix },
    });
    expect(res.statusCode).toBe(201);
    const rawCookies = res.headers["set-cookie"];
    const cookies = parseCookies(rawCookies);
    const body = res.json() as { user: { id: string } };
    return {
      userId: body.user.id,
      rawCookies: Array.isArray(rawCookies) ? rawCookies : rawCookies ? [rawCookies] : [],
      cookieHeader: `webide_session=${cookies.webide_session}; webide_csrf=${cookies.webide_csrf}`,
      csrf: cookies.webide_csrf!,
    };
  }

  beforeAll(async () => {
    const env = loadEnv(process.env);
    prisma = new PrismaClient();
    redis = new Redis(env.REDIS_URL);
    app = await buildApp({
      env,
      prisma,
      redis,
      hearthMutationRateLimit: { max: 3, windowMs: 60_000 },
    });
  });

  afterAll(async () => {
    const ids = [userAId, userBId, userCId].filter(Boolean);
    if (ids.length > 0) {
      await prisma.auditEvent.deleteMany({ where: { userId: { in: ids } } });
      await prisma.user.deleteMany({ where: { id: { in: ids } } });
    }
    await app.close();
    await prisma.$disconnect();
    redis.disconnect();
  });

  it("emits strict security headers on API responses and Next.js config", async () => {
    const res = await app.inject({ method: "GET", url: "/api/v1/health" });
    expect(res.statusCode).toBe(200);
    expect(res.headers["x-content-type-options"]).toBe("nosniff");
    expect(res.headers["x-frame-options"]).toBe("DENY");
    expect(res.headers["referrer-policy"]).toBe("strict-origin-when-cross-origin");
    expect(res.headers["permissions-policy"]).toBe("camera=(), microphone=(), geolocation=()");
    const apiCsp = String(res.headers["content-security-policy"] ?? "");
    expect(apiCsp).toContain("default-src 'none'");
    expect(apiCsp).toContain("frame-ancestors 'none'");

    const prevApiUrl = process.env.NEXT_PUBLIC_API_URL;
    process.env.NEXT_PUBLIC_API_URL = "https://api.hearth.example";
    try {
      const rules = (await nextConfig.headers()) as Array<{
        headers: Array<{ key: string; value: string }>;
      }>;
      const map = new Map(rules[0]!.headers.map((h) => [h.key.toLowerCase(), h.value]));
      expect(map.get("x-content-type-options")).toBe("nosniff");
      expect(map.get("x-frame-options")).toBe("DENY");
      expect(map.get("referrer-policy")).toBe("strict-origin-when-cross-origin");
      expect(map.get("permissions-policy")).toBe("camera=(), microphone=(), geolocation=()");
      expect(map.get("cross-origin-opener-policy")).toBe("same-origin");
      const webCsp = map.get("content-security-policy") ?? "";
      expect(webCsp).toContain("worker-src 'self' blob:");
      expect(webCsp).toContain("frame-ancestors 'none'");
      expect(webCsp).toContain("object-src 'none'");
      expect(webCsp).toContain("https://api.hearth.example");
      expect(webCsp).toContain("wss://api.hearth.example");
    } finally {
      if (prevApiUrl === undefined) delete process.env.NEXT_PUBLIC_API_URL;
      else process.env.NEXT_PUBLIC_API_URL = prevApiUrl;
    }
  });

  it("isolates session and CSRF cookies from preview origins and rejects preview CORS", async () => {
    const userA = await register("sec-a");
    userAId = userA.userId;

    for (const line of userA.rawCookies) {
      expect(line.toLowerCase()).not.toContain("domain=");
      expect(line.toLowerCase()).toContain("httponly");
    }
    const csrfLine = userA.rawCookies.find((c) => c.startsWith("webide_csrf=")) ?? "";
    expect(csrfLine.toLowerCase()).toContain("samesite=strict");

    const previewOriginRes = await app.inject({
      method: "GET",
      url: "/api/v1/health",
      headers: { origin: "https://p3000-abc123.preview.localhost" },
    });
    expect(previewOriginRes.headers["access-control-allow-origin"]).toBeUndefined();
  });

  it("rejects Hearth mutations without X-CSRF-Token and enforces per-user sliding-window rate limits", async () => {
    const userB = await register("sec-b");
    userBId = userB.userId;

    const mutationTargets: Array<{
      method: "POST" | "PUT" | "PATCH" | "DELETE";
      url: string;
      payload?: Record<string, unknown>;
    }> = [
      { method: "POST", url: "/api/v1/sandboxes", payload: { name: "x" } },
      { method: "POST", url: "/api/v1/sandboxes/sbx-1/checkpoints", payload: {} },
      { method: "POST", url: "/api/v1/sandboxes/sbx-1/ports", payload: { port: 3000 } },
      { method: "PATCH", url: "/api/v1/sandboxes/sbx-1/ports/3000", payload: { isPublic: true } },
      { method: "POST", url: "/api/v1/ssh-keys", payload: { name: "k", publicKey: "invalid" } },
      { method: "PUT", url: "/api/v1/sandboxes/sbx-1/home/files?path=a.txt", payload: { content: "hi" } },
      { method: "POST", url: "/api/v1/sandboxes/sbx-1/exec", payload: { command: "ls" } },
      { method: "POST", url: "/api/v1/sandboxes/sbx-1/terminals", payload: {} },
    ];

    for (const target of mutationTargets) {
      const res = await app.inject({
        method: target.method,
        url: target.url,
        headers: { cookie: userB.cookieHeader },
        ...(target.payload !== undefined ? { payload: target.payload } : {}),
      });
      expect(res.statusCode).toBe(403);
      expect(res.json().error.code).toBe("CSRF_INVALID");
    }

    // With valid CSRF, userB gets max=3 mutations allowed, then 429 RATE_LIMITED
    const authedHeaders = { cookie: userB.cookieHeader, [CSRF_HEADER]: userB.csrf };
    for (let i = 0; i < 3; i++) {
      const res = await app.inject({
        method: "POST",
        url: `/api/v1/quota/alerts/missing-${i}/ack`,
        headers: authedHeaders,
      });
      expect(res.statusCode).toBe(404);
    }

    const limited = await app.inject({
      method: "POST",
      url: "/api/v1/quota/alerts/missing-over/ack",
      headers: authedHeaders,
    });
    expect(limited.statusCode).toBe(429);
    expect(limited.json().error.code).toBe("RATE_LIMITED");
    expect(Number(limited.headers["retry-after"])).toBeGreaterThanOrEqual(1);

    // Independent bucket for userC still passes through (404, not 429)
    const userC = await register("sec-c");
    userCId = userC.userId;
    const userCRes = await app.inject({
      method: "POST",
      url: "/api/v1/quota/alerts/missing-c/ack",
      headers: { cookie: userC.cookieHeader, [CSRF_HEADER]: userC.csrf },
    });
    expect(userCRes.statusCode).toBe(404);
  });
});
