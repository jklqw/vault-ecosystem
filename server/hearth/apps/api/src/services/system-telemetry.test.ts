import { randomUUID } from "node:crypto";
import { createServer, type Server } from "node:http";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { createPrismaClient, type PrismaClient } from "@ide/database";
import { Redis } from "ioredis";
import { buildApp } from "../app.js";
import { loadEnv } from "../config/env.js";
import { createSession, SESSION_COOKIE } from "../services/sessions.js";
import {
  collectDatabaseTelemetry,
  collectHostTelemetry,
  collectRedisTelemetry,
  computeCpuDeltaPct,
  parseKeyPrometheusMetrics,
  parseProcMeminfo,
  parseProcStatCpuLine,
  parseRedisInfoNumeric,
  parseStoragePathsEnv,
  probeHttpService,
} from "./system-telemetry.js";

const env = loadEnv();
const prisma: PrismaClient = createPrismaClient();
const redis = new Redis(env.REDIS_URL, { maxRetriesPerRequest: 2 });

async function startMockProbeServer(
  mode: "healthy" | "degraded" | "slow",
): Promise<{ server: Server; url: string }> {
  const server = createServer((req, res) => {
    if (mode === "slow") {
      setTimeout(() => {
        res.statusCode = 200;
        res.end("ok");
      }, 2_500).unref();
      return;
    }
    if (req.url === "/healthz" || req.url === "/health") {
      res.statusCode = 200;
      res.end(JSON.stringify({ ok: true }));
      return;
    }
    if (req.url === "/readyz") {
      res.statusCode = mode === "healthy" ? 200 : 503;
      res.end(JSON.stringify({ ready: mode === "healthy" }));
      return;
    }
    if (req.url === "/metrics") {
      res.statusCode = 200;
      res.setHeader("Content-Type", "text/plain; version=0.0.4");
      res.end(
        [
          "# HELP hearth_http_requests_total Requests",
          'hearth_http_requests_total{service="sync",method="GET",status="200"} 12',
          'hearth_http_requests_total{service="sync",method="POST",status="500"} 3',
          "process_resident_memory_bytes 1048576",
          'secret_token_do_not_expose{token="supersecretvalue"} 999',
        ].join("\n"),
      );
      return;
    }
    res.statusCode = 404;
    res.end("not found");
  });

  await new Promise<void>((resolve) => server.listen(0, "127.0.0.1", () => resolve()));
  const addr = server.address();
  const port = typeof addr === "object" && addr ? addr.port : 0;
  return { server, url: `http://127.0.0.1:${port}` };
}

describe("system-telemetry & admin telemetry routes (H059)", () => {
  const createdUserIds: string[] = [];
  let userToken = "";
  let adminToken = "";
  let healthyMock: { server: Server; url: string };
  let degradedMock: { server: Server; url: string };
  let slowMock: { server: Server; url: string };
  let app: Awaited<ReturnType<typeof buildApp>>;

  beforeAll(async () => {
    healthyMock = await startMockProbeServer("healthy");
    degradedMock = await startMockProbeServer("degraded");
    slowMock = await startMockProbeServer("slow");

    const suffix = randomUUID().slice(0, 8);
    const regularUser = await prisma.user.create({
      data: {
        email: `tel-user-${suffix}@example.com`,
        emailNorm: `tel-user-${suffix}@example.com`,
        passwordHash: "!test",
        displayName: "Telemetry User",
        role: "USER",
      },
    });
    const adminUser = await prisma.user.create({
      data: {
        email: `tel-admin-${suffix}@example.com`,
        emailNorm: `tel-admin-${suffix}@example.com`,
        passwordHash: "!test",
        displayName: "Telemetry Admin",
        role: "ADMIN",
      },
    });
    createdUserIds.push(regularUser.id, adminUser.id);
    userToken = (await createSession(prisma, regularUser.id)).token;
    adminToken = (await createSession(prisma, adminUser.id)).token;

    app = await buildApp({
      env: {
        ...env,
        SYNC_WORKER_OPS_URL: healthyMock.url,
        SSH_GATEWAY_OPS_URL: degradedMock.url,
        PORT_PROXY_OPS_URL: slowMock.url,
        DRIVE_API_URL: healthyMock.url,
      },
      prisma,
      redis,
    });
    await app.ready();
  });

  afterAll(async () => {
    await app?.close();
    for (const s of [healthyMock?.server, degradedMock?.server, slowMock?.server]) {
      if (s) await new Promise<void>((resolve) => s.close(() => resolve()));
    }
    await prisma.auditEvent.deleteMany({ where: { userId: { in: createdUserIds } } });
    await prisma.user.deleteMany({ where: { id: { in: createdUserIds } } });
    await prisma.$disconnect();
    redis.disconnect();
  });

  it("parses /proc/stat CPU delta and /proc/meminfo accurately", () => {
    const s1 = parseProcStatCpuLine("cpu  100 0 50 850 0 0 0 0 0 0\ncpu0 100 0 50 850");
    const s2 = parseProcStatCpuLine("cpu  160 0 70 870 0 0 0 0 0 0");
    expect(s1).not.toBeNull();
    expect(s2).not.toBeNull();
    expect(computeCpuDeltaPct(s1, s2!)).toBe(80);
    expect(computeCpuDeltaPct(null, s2!)).toBeNull();

    const mem = parseProcMeminfo(
      [
        "MemTotal:        1000 kB",
        "MemFree:          100 kB",
        "MemAvailable:     400 kB",
        "Buffers:           50 kB",
        "Cached:           200 kB",
        "SReclaimable:      50 kB",
        "SwapTotal:        500 kB",
        "SwapFree:         300 kB",
      ].join("\n"),
    );
    expect(mem).toEqual({
      totalBytes: 1000 * 1024,
      usedBytes: 600 * 1024,
      availableBytes: 400 * 1024,
      cachedBytes: 300 * 1024,
      swapTotalBytes: 500 * 1024,
      swapUsedBytes: 200 * 1024,
      usedPct: 60,
    });
  });

  it("extracts only numeric Redis INFO fields and key Prometheus counters", () => {
    const parsed = parseRedisInfoNumeric(
      [
        "# Memory",
        "used_memory:123456",
        "used_memory_peak:654321",
        "requirepass:supersecretpassword",
        "maxmemory:0",
        "connected_clients:7",
        "total_commands_processed:42",
        "keyspace_hits:10",
        "keyspace_misses:2",
      ].join("\r\n"),
    );
    expect(parsed).toEqual({
      usedMemoryBytes: 123456,
      usedMemoryPeakBytes: 654321,
      maxMemoryBytes: 0,
      connectedClients: 7,
      totalCommandsProcessed: 42,
      keyspaceHits: 10,
      keyspaceMisses: 2,
    });
    expect(JSON.stringify(parsed)).not.toContain("supersecretpassword");

    const prom = parseKeyPrometheusMetrics(
      'hearth_http_requests_total{status="200"} 5\nhearth_http_requests_total{status="500"} 2\nsecret_var 99\n',
    );
    expect(prom).toEqual({ hearth_http_requests_total: 7 });
    expect(parseStoragePathsEnv("/tmp, /tmp, /")).toEqual(["/", "/tmp"]);
  });

  it("collects live host, Postgres, and Redis telemetry", async () => {
    const [host, db, rd] = await Promise.all([
      collectHostTelemetry({ storagePaths: ["/"] }),
      collectDatabaseTelemetry(prisma),
      collectRedisTelemetry(redis),
    ]);
    expect(host.cpu.cores).toBeGreaterThanOrEqual(1);
    expect(host.memory.totalBytes).toBeGreaterThan(0);
    expect(host.disks[0]?.ok).toBe(true);
    expect(host.disks[0]?.totalBytes).toBeGreaterThan(0);
    expect(host.process.rssBytes).toBeGreaterThan(0);

    expect(db.ok).toBe(true);
    expect(db.sizeBytes).toBeGreaterThan(0);
    expect(db.latencyMs).toBeGreaterThanOrEqual(0);

    expect(rd.ok).toBe(true);
    expect(rd.usedMemoryBytes).toBeGreaterThan(0);
  });

  it("probes HTTP services with bounded timeout", async () => {
    const ok = await probeHttpService({
      name: "sync-worker",
      baseUrl: healthyMock.url,
      metricsPath: "/metrics",
    });
    expect(ok.status).toBe("healthy");
    expect(ok.metrics.hearth_http_requests_total).toBe(15);
    expect(JSON.stringify(ok)).not.toContain("supersecretvalue");

    const deg = await probeHttpService({ name: "ssh-gateway", baseUrl: degradedMock.url });
    expect(deg.status).toBe("degraded");
    expect(deg.healthOk).toBe(true);
    expect(deg.readyOk).toBe(false);

    const timedOut = await probeHttpService(
      { name: "port-proxy", baseUrl: slowMock.url },
      { timeoutMs: 120 },
    );
    expect(timedOut.status).toBe("unreachable");
  });

  it("enforces RBAC and Cache-Control: no-store on telemetry endpoints", async () => {
    expect((await app.inject({ method: "GET", url: "/api/v1/admin/telemetry/system" })).statusCode).toBe(401);
    expect(
      (
        await app.inject({
          method: "GET",
          url: "/api/v1/admin/telemetry/services",
          cookies: { [SESSION_COOKIE]: userToken },
        })
      ).statusCode,
    ).toBe(403);

    const sys = await app.inject({
      method: "GET",
      url: "/api/v1/admin/telemetry/system",
      cookies: { [SESSION_COOKIE]: adminToken },
    });
    expect(sys.statusCode).toBe(200);
    expect(sys.headers["cache-control"]).toBe("no-store");
    expect(sys.json().database.ok).toBe(true);
    expect(sys.json().redis.ok).toBe(true);

    const svc = await app.inject({
      method: "GET",
      url: "/api/v1/admin/telemetry/services",
      cookies: { [SESSION_COOKIE]: adminToken },
    });
    expect(svc.statusCode).toBe(200);
    expect(svc.headers["cache-control"]).toBe("no-store");
    const byName = new Map<string, { status: string; metrics: Record<string, number> }>(
      (svc.json().services as Array<{ name: string; status: string; metrics: Record<string, number> }>).map(
        (s) => [s.name, s],
      ),
    );
    expect(byName.get("api")?.status).toBe("healthy");
    expect(byName.get("sync-worker")?.status).toBe("healthy");
    expect(byName.get("sync-worker")?.metrics.hearth_http_requests_total).toBe(15);
    expect(byName.get("ssh-gateway")?.status).toBe("degraded");
    expect(byName.get("port-proxy")?.status).toBe("unreachable");
    expect(byName.get("drive")?.status).toBe("healthy");
    expect(svc.body).not.toContain("supersecretvalue");
  });
});
