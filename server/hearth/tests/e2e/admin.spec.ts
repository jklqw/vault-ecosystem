import { expect, test } from "@playwright/test";

const API_ORIGIN = process.env.NEXT_PUBLIC_API_URL ?? "http://localhost:3001";

function buildHostTelemetry(cpuPct = 34.5, ramPct = 61.2) {
  return {
    collectedAt: new Date().toISOString(),
    hostname: "hearth-node-01",
    platform: "linux",
    arch: "x64",
    nodeVersion: "v24.20.0",
    cpu: {
      cores: 8,
      usagePct: cpuPct,
      sampleSource: "proc_stat_delta",
      loadAvg: { m1: 1.24, m5: 0.98, m15: 0.77 },
    },
    memory: {
      totalBytes: 16 * 1024 ** 3,
      usedBytes: Math.round(16 * 1024 ** 3 * (ramPct / 100)),
      availableBytes: Math.round(16 * 1024 ** 3 * ((100 - ramPct) / 100)),
      cachedBytes: 2 * 1024 ** 3,
      swapTotalBytes: 4 * 1024 ** 3,
      swapUsedBytes: 256 * 1024 ** 2,
      usedPct: ramPct,
      source: "proc_meminfo",
    },
    disks: [
      {
        path: "/",
        ok: true,
        totalBytes: 200 * 1024 ** 3,
        usedBytes: 90 * 1024 ** 3,
        freeBytes: 110 * 1024 ** 3,
        usedPct: 45.0,
      },
    ],
    process: {
      pid: 4242,
      uptimeSeconds: 7320,
      rssBytes: 120 * 1024 ** 2,
      heapUsedBytes: 64 * 1024 ** 2,
      heapTotalBytes: 96 * 1024 ** 2,
      externalBytes: 4 * 1024 ** 2,
    },
  };
}

test("non-admin receives graceful 403 access gate on /admin and no Admin nav link", async ({
  page,
}) => {
  await page.route(`${API_ORIGIN}/**`, async (route) => {
    const url = new URL(route.request().url());
    const json = (status: number, body: unknown) =>
      route.fulfill({ status, contentType: "application/json", body: JSON.stringify(body) });

    if (url.pathname === "/api/v1/auth/me") {
      return json(200, {
        id: "u-regular",
        email: "user@hearth.test",
        displayName: "Regular User",
        role: "USER",
        status: "active",
        createdAt: new Date().toISOString(),
      });
    }
    if (url.pathname === "/api/v1/quota/alerts") {
      return json(200, { alerts: [] });
    }
    if (url.pathname === "/api/v1/usage") {
      return json(200, {
        plan: { slug: "start", name: "Start", maxRunning: 1, maxStored: 3, driveQuotaBytes: 2e9, ramMb: 1024, cpuMillis: 500, cpuBurstMillis: 1000, idleStopSeconds: 1800, allowAlwaysOn: false },
        storage: { driveFilesBytes: 0, driveBlobsBytes: 0, driveBlobsCount: 0, homeBytes: 0, systemDiffBytes: 0, checkpointsUniqueBytes: 0, sharedBaseBytes: 0, totalUsedBytes: 0, quotaBytes: 2e9 },
        quota: { state: "ok", pct: 0, softBlocked: false },
        degraded: false,
        unavailableSources: [],
      });
    }
    if (url.pathname.startsWith("/api/v1/admin/")) {
      return json(403, { error: { code: "ADMIN_REQUIRED", message: "Administrator privileges required" } });
    }
    return json(200, {});
  });

  await page.goto("/admin");
  await expect(page.getByRole("heading", { name: "Admin access required" })).toBeVisible();
  await expect(page.getByRole("link", { name: "Back to Sandboxes" })).toBeVisible();
  await expect(page.getByRole("link", { name: "Admin", exact: true })).toHaveCount(0);
});

test("admin console renders telemetry, service health, fleet controls (with reason modal) and redacted audit log", async ({
  page,
}) => {
  const capturedForceStop: Array<{ reason?: string; csrf?: string }> = [];
  let sandboxes = [
    {
      id: "sbx-alpha",
      strataSandboxId: "st-alpha",
      name: "alpha-api",
      username: "alice",
      image: "ubuntu-24.04",
      state: "running",
      keepAlive: false,
      lastActivityAt: new Date().toISOString(),
      createdAt: new Date().toISOString(),
      updatedAt: new Date().toISOString(),
      owner: { id: "u-a", email: "alice@hearth.test", displayName: "Alice", role: "USER", planSlug: "pro", quotaState: "ok" },
      counts: { abuseIncidents: 0, portRoutes: 1 },
      metrics: {
        memoryBytes: 512 * 1024 ** 2,
        memoryLimitBytes: 2 * 1024 ** 3,
        cpuPercent: 48.2,
        diskBytes: 120 * 1024 ** 2,
        homeBytes: 40 * 1024 ** 2,
        systemDiffBytes: 60 * 1024 ** 2,
        checkpointsUniqueBytes: 20 * 1024 ** 2,
        sharedBaseBytes: 500 * 1024 ** 2,
      },
    },
    {
      id: "sbx-beta",
      strataSandboxId: "st-beta",
      name: "beta-worker",
      username: "bob",
      image: "ubuntu-24.04",
      state: "stopped",
      keepAlive: false,
      lastActivityAt: new Date().toISOString(),
      createdAt: new Date().toISOString(),
      updatedAt: new Date().toISOString(),
      owner: { id: "u-b", email: "bob@hearth.test", displayName: "Bob", role: "USER", planSlug: "start", quotaState: "warn_80" },
      counts: { abuseIncidents: 1, portRoutes: 0 },
      metrics: {
        memoryBytes: 0,
        memoryLimitBytes: 1024 ** 3,
        cpuPercent: 0,
        diskBytes: 300 * 1024 ** 2,
        homeBytes: 100 * 1024 ** 2,
        systemDiffBytes: 150 * 1024 ** 2,
        checkpointsUniqueBytes: 50 * 1024 ** 2,
        sharedBaseBytes: 500 * 1024 ** 2,
      },
    },
  ];

  await page.route(`${API_ORIGIN}/**`, async (route) => {
    const req = route.request();
    const url = new URL(req.url());
    const method = req.method();
    const json = (status: number, body: unknown) =>
      route.fulfill({ status, contentType: "application/json", body: JSON.stringify(body) });

    if (url.pathname === "/api/v1/auth/me") {
      return json(200, {
        id: "u-owner",
        email: "owner@hearth.test",
        displayName: "Platform Owner",
        role: "OWNER",
        status: "active",
        createdAt: new Date().toISOString(),
      });
    }
    if (url.pathname === "/api/v1/auth/csrf") {
      return json(200, { csrfToken: "admin-e2e-csrf" });
    }
    if (url.pathname === "/api/v1/quota/alerts") {
      return json(200, { alerts: [] });
    }
    if (url.pathname === "/api/v1/usage") {
      return json(200, {
        plan: { slug: "max", name: "Max", maxRunning: 10, maxStored: 50, driveQuotaBytes: 250e9, ramMb: 8192, cpuMillis: 4000, cpuBurstMillis: 4000, idleStopSeconds: 0, allowAlwaysOn: true },
        storage: { driveFilesBytes: 0, driveBlobsBytes: 0, driveBlobsCount: 0, homeBytes: 0, systemDiffBytes: 0, checkpointsUniqueBytes: 0, sharedBaseBytes: 0, totalUsedBytes: 0, quotaBytes: 250e9 },
        quota: { state: "ok", pct: 0, softBlocked: false },
        degraded: false,
        unavailableSources: [],
      });
    }
    if (url.pathname === "/api/v1/admin/overview") {
      return json(200, {
        generatedAt: new Date().toISOString(),
        users: { total: 4, active: 4, disabled: 0, byRole: { USER: 3, ADMIN: 0, OWNER: 1 } },
        sandboxes: { total: sandboxes.length, byState: { running: sandboxes.filter((s) => s.state === "running").length, stopped: sandboxes.filter((s) => s.state === "stopped").length } },
        workspaces: { total: 2 },
        storage: { source: "strata", billableBytes: 420 * 1024 ** 2, homeBytes: 140 * 1024 ** 2, systemDiffBytes: 210 * 1024 ** 2, checkpointsUniqueBytes: 70 * 1024 ** 2, sharedBaseBytes: 500 * 1024 ** 2 },
        quotaAlerts: { activeTotal: 1, byThreshold: { "80": 1, "95": 0, "100": 0 } },
        abuse: { openTotal: 1, byStatus: { open: 1, warned: 0, suspended: 0, resolved: 0 } },
        host: buildHostTelemetry(),
      });
    }
    if (url.pathname === "/api/v1/admin/telemetry/system") {
      return json(200, {
        host: buildHostTelemetry(34.5, 61.2),
        database: { ok: true, latencyMs: 1.8, sizeBytes: 42 * 1024 ** 2 },
        redis: { ok: true, latencyMs: 0.4, usedMemoryBytes: 8 * 1024 ** 2, usedMemoryPeakBytes: 12 * 1024 ** 2, maxMemoryBytes: 0, connectedClients: 5, totalCommandsProcessed: 1200, keyspaceHits: 90, keyspaceMisses: 10 },
      });
    }
    if (url.pathname === "/api/v1/admin/telemetry/services") {
      return json(200, {
        collectedAt: new Date().toISOString(),
        services: [
          { name: "api", configured: true, status: "healthy", healthOk: true, readyOk: true, latencyMs: 0, metrics: { hearth_http_requests_total: 42 } },
          { name: "sync-worker", configured: true, status: "healthy", healthOk: true, readyOk: true, latencyMs: 2.1, metrics: {} },
          { name: "ssh-gateway", configured: true, status: "degraded", healthOk: true, readyOk: false, latencyMs: 4.5, metrics: {} },
          { name: "port-proxy", configured: true, status: "healthy", healthOk: true, readyOk: true, latencyMs: 1.9, metrics: {} },
          { name: "strata", configured: true, status: "healthy", healthOk: true, readyOk: true, latencyMs: 1.2, metrics: {} },
          { name: "drive", configured: true, status: "healthy", healthOk: true, readyOk: true, latencyMs: 3.4, metrics: {} },
        ],
      });
    }
    if (url.pathname === "/api/v1/admin/sandboxes" && method === "GET") {
      const stateFilter = url.searchParams.get("state");
      const sortBy = url.searchParams.get("sortBy");
      let rows = [...sandboxes];
      if (stateFilter && stateFilter !== "all") {
        rows = rows.filter((s) => s.state === stateFilter);
      }
      if (sortBy === "diskBytes") {
        rows.sort((a, b) => b.metrics.diskBytes - a.metrics.diskBytes);
      }
      return json(200, { page: 1, limit: 15, total: rows.length, totalPages: 1, sandboxes: rows });
    }
    if (url.pathname === "/api/v1/admin/sandboxes/sbx-alpha/force-stop" && method === "POST") {
      const body = req.postDataJSON() as { reason?: string };
      capturedForceStop.push({
        reason: body?.reason,
        csrf: req.headers()["x-csrf-token"],
      });
      sandboxes = sandboxes.map((s) => (s.id === "sbx-alpha" ? { ...s, state: "stopped" } : s));
      return json(200, { id: "sbx-alpha", state: "stopped", previousState: "running", reason: body?.reason ?? "" });
    }
    if (url.pathname === "/api/v1/admin/audit-logs") {
      return json(200, {
        page: 1,
        limit: 20,
        total: 1,
        totalPages: 1,
        events: [
          {
            id: "aud-1",
            action: "admin.sandbox.force_stop",
            outcome: "success",
            userId: "u-owner",
            user: { id: "u-owner", email: "owner@hearth.test", displayName: "Platform Owner", role: "OWNER" },
            workspaceId: null,
            requestId: "req-1",
            metadata: { targetSandboxId: "sbx-alpha", token: "[REDACTED]", reason: "High CPU spike" },
            createdAt: new Date().toISOString(),
          },
        ],
      });
    }
    return json(200, {});
  });

  await page.goto("/admin");
  await expect(page.getByRole("link", { name: "Admin", exact: true })).toBeVisible();
  await expect(page.getByTestId("host-cpu-pct")).toHaveText("34.5%");
  await expect(page.getByTestId("host-ram-pct")).toHaveText("61.2%");
  await expect(page.getByTestId("service-card-strata")).toContainText("healthy");
  await expect(page.getByTestId("service-card-ssh-gateway")).toContainText("degraded");

  // Sort & filter fleet table.
  await page.getByLabel("Sort fleet by").selectOption("diskBytes");
  await expect(page.locator("tbody tr").first()).toContainText("beta-worker");
  await page.getByLabel("Filter by state").selectOption("running");
  await expect(page.locator("tbody tr")).toHaveCount(1);
  await expect(page.locator("tbody tr").first()).toContainText("alpha-api");

  // Force Stop modal requires non-empty reason and sends CSRF + reason.
  await page.getByRole("button", { name: "Force Stop" }).click();
  const confirmBtn = page.getByRole("button", { name: "Confirm Force Stop" });
  await expect(confirmBtn).toBeDisabled();
  await page.getByLabel("Reason (required)").fill("Runaway CPU spike");
  await expect(confirmBtn).toBeEnabled();
  await confirmBtn.click();

  await expect.poll(() => capturedForceStop.length).toBe(1);
  expect(capturedForceStop[0]).toEqual({
    reason: "Runaway CPU spike",
    csrf: "admin-e2e-csrf",
  });

  // Switch to Audit & Abuse tab and confirm redacted metadata renders safely.
  await page.getByRole("button", { name: "Audit & Abuse" }).click();
  await expect(page.getByText("admin.sandbox.force_stop")).toBeVisible();
  await expect(page.getByText("[REDACTED]")).toBeVisible();
  await expect(page.getByText("High CPU spike")).toBeVisible();
});
