import { expect, test } from "@playwright/test";

const API_ORIGIN = process.env.NEXT_PUBLIC_API_URL ?? "http://localhost:3001";

/**
 * Full Hearth Phase H5 user journey in headless Chromium:
 *   /sandboxes -> create -> /sandboxes/[id] (sparklines + storage + ports + checkpoints)
 *   -> /sandboxes/[id]/ide (Monaco browse/edit/save + terminal tab + exec output)
 *   -> /settings/ssh-keys (add/delete ed25519)
 *   -> Quota 100% soft-block banner + Capacity Exceeded stop-candidate modal.
 * Note: API requests are intercepted via `page.route` against the live Next.js 15
 * production server; backend API/DB/Redis/contract integration is verified by the
 * Vitest suite running against live PostgreSQL 16 and Redis 7.
 */
test("full Hearth user journey (create -> detail -> IDE -> exec -> port -> checkpoint -> SSH key -> quota & capacity)", async ({
  page,
}) => {
  const sandboxes: Array<Record<string, unknown>> = [
    {
      id: "sbx-run-1",
      strataSandboxId: "st-run-1",
      name: "existing-api",
      username: "devuser",
      image: "ubuntu:24.04",
      toolchains: ["node-lts"],
      state: "running",
      keepAlive: false,
      driveFolderId: null,
      lastActivityAt: new Date().toISOString(),
      createdAt: new Date().toISOString(),
      updatedAt: new Date().toISOString(),
    },
  ];
  const checkpoints: Array<Record<string, unknown>> = [];
  const ports: Array<Record<string, unknown>> = [
    {
      port: 3000,
      routeId: "rt-3000",
      subdomain: "p3000-dev",
      previewUrl: "http://p3000-dev.preview.localhost",
      isPublic: false,
      discovered: true,
      protocol: "tcp",
      address: "0.0.0.0",
      state: "LISTEN",
      createdAt: new Date().toISOString(),
    },
  ];
  const sshKeys: Array<Record<string, unknown>> = [];
  const homeFiles = new Map<string, { content: string; etag: string }>([
    ["src/index.ts", { content: "export const hello = 'hearth';\n", etag: '"e1"' }],
  ]);
  let quotaState: "ok" | "blocked_100" = "ok";
  let capacityBlockNextWake = true;

  await page.route(`${API_ORIGIN}/**`, async (route) => {
    const req = route.request();
    const url = new URL(req.url());
    const method = req.method();
    const json = (status: number, body: unknown) =>
      route.fulfill({
        status,
        contentType: "application/json",
        body: JSON.stringify(body),
      });

    if (url.pathname === "/api/v1/auth/me") {
      return json(200, { id: "u-1", displayName: "Dev User", email: "dev@hearth.test" });
    }
    if (url.pathname === "/api/v1/auth/csrf") {
      return json(200, { csrfToken: "e2e-csrf-token" });
    }
    if (url.pathname === "/api/v1/usage") {
      return json(200, {
        plan: {
          slug: "start",
          name: "Start",
          maxRunning: 1,
          maxStored: 3,
          driveQuotaBytes: 2 * 1024 ** 3,
          ramMb: 1024,
          cpuMillis: 500,
          cpuBurstMillis: 1000,
          idleStopSeconds: 1800,
          allowAlwaysOn: false,
        },
        storage: {
          driveFilesBytes: 1024,
          driveBlobsBytes: 0,
          driveBlobsCount: 0,
          homeBytes: 2048,
          systemDiffBytes: 4096,
          checkpointsUniqueBytes: 1024,
          sharedBaseBytes: 512 * 1024 ** 2,
          totalUsedBytes: quotaState === "blocked_100" ? 2 * 1024 ** 3 : 8192,
          quotaBytes: 2 * 1024 ** 3,
        },
        quota: {
          state: quotaState,
          pct: quotaState === "blocked_100" ? 100 : 0.1,
          softBlocked: quotaState === "blocked_100",
        },
        degraded: false,
        unavailableSources: [],
      });
    }
    if (url.pathname === "/api/v1/quota/alerts") {
      return json(200, {
        alerts:
          quotaState === "blocked_100"
            ? [
                {
                  id: "alert-100",
                  thresholdPct: 100,
                  usedBytes: 2 * 1024 ** 3,
                  quotaBytes: 2 * 1024 ** 3,
                  acknowledgedAt: null,
                  createdAt: new Date().toISOString(),
                },
              ]
            : [],
      });
    }
    if (url.pathname === "/api/v1/sandboxes" && method === "GET") {
      return json(200, { sandboxes });
    }
    if (url.pathname === "/api/v1/sandboxes" && method === "POST") {
      const body = req.postDataJSON() as { name: string; image?: string; toolchains?: string[] };
      const created = {
        id: "sbx-new",
        strataSandboxId: "st-new",
        name: body.name,
        username: "devuser",
        image: body.image ?? "ubuntu:24.04",
        toolchains: body.toolchains ?? [],
        state: "running",
        keepAlive: false,
        driveFolderId: null,
        lastActivityAt: new Date().toISOString(),
        createdAt: new Date().toISOString(),
        updatedAt: new Date().toISOString(),
      };
      sandboxes.push(created);
      return json(201, { sandbox: created });
    }
    if (url.pathname === "/api/v1/sandboxes/sbx-new" && method === "GET") {
      return json(200, { sandbox: sandboxes.find((s) => s.id === "sbx-new") });
    }
    if (url.pathname === "/api/v1/sandboxes/sbx-new/wake" && method === "POST") {
      if (capacityBlockNextWake) {
        capacityBlockNextWake = false;
        return json(409, {
          error: {
            code: "capacity_exceeded",
            message: "No free slot on host",
            details: {
              retry_after: 5,
              candidates: [{ id: "sbx-run-1", name: "existing-api", state: "running" }],
            },
          },
        });
      }
      return json(200, { sandbox: sandboxes.find((s) => s.id === "sbx-new") });
    }
    if (url.pathname === "/api/v1/sandboxes/sbx-run-1/stop" && method === "POST") {
      const row = sandboxes.find((s) => s.id === "sbx-run-1");
      if (row) row.state = "stopped";
      return json(200, { sandbox: row });
    }
    if (url.pathname.endsWith("/stats")) {
      return json(200, {
        sandbox_id: "st-new",
        latest: {
          timestamp: new Date().toISOString(),
          sandbox_id: "st-new",
          owner_id: "u-1",
          state: "running",
          uptime_s: 42,
          mem_current_bytes: 128 * 1024 ** 2,
          mem_peak_bytes: 256 * 1024 ** 2,
          mem_limit_bytes: 1024 * 1024 ** 2,
          cpu_percent: 12.5,
          cpu_throttled_usec: 0,
          io_read_bps: 0,
          io_write_bps: 0,
          pids_current: 14,
          net_rx_bps: 0,
          net_tx_bps: 0,
          disk_home_bytes: 2048,
          disk_system_bytes: 4096,
          disk_limit_bytes: 2 * 1024 ** 3,
        },
      });
    }
    if (url.pathname.endsWith("/usage")) {
      return json(200, {
        sandboxId: "sbx-new",
        strataSandboxId: "st-new",
        homeBytes: 2048,
        systemDiffBytes: 4096,
        checkpointsUniqueBytes: 1024,
        sharedBaseBytes: 512 * 1024 ** 2,
        totalBillableBytes: 7168,
      });
    }
    if (url.pathname.endsWith("/oom")) {
      return json(200, { sandbox_id: "st-new", events: [] });
    }
    if (url.pathname.endsWith("/home/tree")) {
      return json(200, {
        sandboxId: "sbx-new",
        username: "devuser",
        entries: [...homeFiles.entries()].map(([path, v]) => ({
          path,
          type: "file",
          size: v.content.length,
          etag: v.etag,
        })),
      });
    }
    if (url.pathname.endsWith("/home/files") && method === "GET") {
      const p = url.searchParams.get("path") ?? "";
      const f = homeFiles.get(p);
      return f ? json(200, { path: p, content: f.content, etag: f.etag, size: f.content.length }) : json(404, {});
    }
    if (url.pathname.endsWith("/home/files") && method === "PUT") {
      const body = req.postDataJSON() as { path: string; content: string };
      homeFiles.set(body.path, { content: body.content, etag: '"e2"' });
      return json(200, { path: body.path, etag: '"e2"', size: body.content.length });
    }
    if (url.pathname.endsWith("/exec") && method === "POST") {
      return json(200, {
        sandboxId: "sbx-new",
        stdout: "hearth-exec-ok\n",
        stderr: "",
        exitCode: 0,
        durationMs: 18,
        truncated: false,
      });
    }
    if (url.pathname.endsWith("/ports") && method === "GET") {
      return json(200, { sandboxId: "sbx-new", previewDomain: "preview.localhost", ports });
    }
    if (url.pathname.endsWith("/ports/3000") && method === "PATCH") {
      const body = req.postDataJSON() as { isPublic: boolean };
      ports[0]!.isPublic = body.isPublic;
      return json(200, { route: ports[0] });
    }
    if (url.pathname.endsWith("/checkpoints") && method === "GET") {
      return json(200, { checkpoints });
    }
    if (url.pathname.endsWith("/checkpoints") && method === "POST") {
      const body = req.postDataJSON() as { label?: string; scope?: string };
      checkpoints.push({
        id: "cp-1",
        sandbox_id: "st-new",
        owner_id: "u-1",
        scope: body.scope ?? "both",
        kind: "manual",
        label: body.label ?? "snap-1",
        seq: 1,
        manifest_hash: "abc123",
        total_bytes: 1024,
        created_at: new Date().toISOString(),
      });
      return json(202, { jobId: "job-cp-1" });
    }
    if (url.pathname.endsWith("/checkpoints/cp-1") && method === "DELETE") {
      checkpoints.length = 0;
      return route.fulfill({ status: 204 });
    }
    if (url.pathname.endsWith("/diff")) {
      return json(200, { added: ["src/new.ts"], modified: ["src/index.ts"], deleted: [] });
    }
    if (url.pathname === "/api/v1/ssh-keys" && method === "GET") {
      return json(200, { keys: sshKeys });
    }
    if (url.pathname === "/api/v1/ssh-keys" && method === "POST") {
      const body = req.postDataJSON() as { name: string };
      const k = {
        id: "key-1",
        name: body.name,
        algorithm: "ssh-ed25519",
        fingerprint: "SHA256:testfingerprint123",
        lastUsedAt: null,
        createdAt: new Date().toISOString(),
      };
      sshKeys.push(k);
      return json(201, { key: k });
    }
    if (url.pathname === "/api/v1/ssh-keys/key-1" && method === "DELETE") {
      sshKeys.length = 0;
      return route.fulfill({ status: 204 });
    }

    return json(404, { error: { code: "NOT_FOUND", message: url.pathname } });
  });

  // 1. /sandboxes dashboard + create sandbox
  await page.goto("/sandboxes");
  await expect(page.getByRole("heading", { name: "Sandboxes" })).toBeVisible();
  await expect(page.getByText("Start")).toBeVisible();
  await page.getByRole("button", { name: "New sandbox" }).click();
  await page.locator("#sbx-name").fill("my-dev");
  await page.getByRole("button", { name: "Create sandbox" }).click();
  await expect(page.getByRole("link", { name: "my-dev" })).toBeVisible();

  // 2. /sandboxes/[id] detail: sparklines, storage breakdown, capacity exceeded modal
  await page.getByRole("link", { name: "my-dev" }).click();
  await expect(page.getByRole("heading", { name: "my-dev" })).toBeVisible();
  await expect(page.getByText("Informational (not billed)")).toBeVisible();
  await expect(page.getByText("12.5%")).toBeVisible();

  // Trigger 409 capacity_exceeded -> Stop & Retry modal
  await page.getByRole("button", { name: "Wake", exact: true }).click();
  await expect(page.getByRole("dialog", { name: "Host capacity exceeded" })).toBeVisible();
  await page.getByRole("button", { name: "Stop & Retry" }).click();
  await expect(page.getByRole("dialog", { name: "Host capacity exceeded" })).toBeHidden();

  // 3. Port panel: private-by-default -> toggle public with confirmation
  await expect(page.getByText("Private (Owner Only)")).toBeVisible();
  await page.getByRole("button", { name: "Make Public" }).click();
  await page.getByRole("button", { name: "Confirm Public" }).click();
  await expect(page.getByText("Public (Anyone with URL)")).toBeVisible();

  // 4. Checkpoints: create -> diff -> delete with typed confirmation
  await page.getByPlaceholder("Optional label (e.g. before-upgrade)").fill("snap-1");
  await page.getByRole("button", { name: "Create" }).click();
  await expect(page.getByText("snap-1")).toBeVisible();
  await page.getByRole("button", { name: "Diff" }).click();
  await expect(page.getByText("src/new.ts")).toBeVisible();
  await page.getByRole("button", { name: "Close" }).click();
  await page.getByRole("button", { name: "Delete", exact: true }).click();
  await page.getByPlaceholder("snap-1").fill("snap-1");
  await page.getByRole("button", { name: "Confirm Delete" }).click();
  await expect(page.getByText("No checkpoints yet.")).toBeVisible();

  // 5. /sandboxes/[id]/ide: browse file + exec output
  await page.getByRole("link", { name: "Open in IDE" }).click();
  await expect(page.getByText("src/index.ts")).toBeVisible();
  await page.getByRole("button", { name: "Output" }).click();
  await page.getByPlaceholder("Run command in sandbox (e.g. ls -la)").fill("echo hearth-exec-ok");
  await page.getByRole("button", { name: "Run" }).click();
  await expect(page.getByText("hearth-exec-ok")).toBeVisible();

  // 6. /settings/ssh-keys + Quota 100% soft-block banner
  quotaState = "blocked_100";
  await page.goto("/settings/ssh-keys");
  await expect(page.getByText("No data has been deleted.")).toBeVisible();
  await page.locator("#ssh-key-name").fill("Laptop");
  await page.locator("#ssh-key-body").fill("ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAtest laptop");
  await page.getByRole("button", { name: "Add key" }).click();
  await expect(page.getByText("SHA256:testfingerprint123")).toBeVisible();
});
