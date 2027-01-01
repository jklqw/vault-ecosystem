import { expect, test } from "@playwright/test";

const API_ORIGIN = process.env.NEXT_PUBLIC_API_URL ?? "http://localhost:3001";
const BUILDER_ORIGIN = process.env.NEXT_PUBLIC_TEMPLATE_BUILDER_URL ?? "http://127.0.0.1:4100";

function makeUsage(planSlug = "start", planName = "Start") {
  return {
    plan: {
      slug: planSlug,
      name: planName,
      maxRunning: 2,
      maxStored: 6,
      driveQuotaBytes: 10e9,
      ramMb: 2048,
      cpuMillis: 1000,
      cpuBurstMillis: 2000,
      idleStopSeconds: 1800,
      allowAlwaysOn: false,
    },
    storage: {
      driveFilesBytes: 0,
      driveBlobsBytes: 0,
      driveBlobsCount: 0,
      homeBytes: 0,
      systemDiffBytes: 0,
      checkpointsUniqueBytes: 0,
      sharedBaseBytes: 250_000_000,
      totalUsedBytes: 0,
      quotaBytes: 10e9,
    },
    quota: { state: "ok", pct: 0, softBlocked: false },
    degraded: false,
    unavailableSources: [],
  };
}

test("non-owner sees graceful 403 gate on /template-studio and no nav link", async ({ page }) => {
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
      });
    }
    if (url.pathname === "/api/v1/quota/alerts") return json(200, { alerts: [] });
    if (url.pathname === "/api/v1/usage") return json(200, makeUsage());
    return json(200, {});
  });

  await page.route(`${BUILDER_ORIGIN}/**`, async (route) => {
    return route.fulfill({
      status: 403,
      contentType: "application/json",
      body: JSON.stringify({
        error: { code: "TEMPLATE_BUILDER_FORBIDDEN", message: "Forbidden" },
      }),
    });
  });

  await page.goto("/template-studio");
  await expect(page.getByRole("heading", { name: "Template Studio access restricted" })).toBeVisible();
  await expect(page.getByRole("link", { name: "Back to Sandboxes" })).toBeVisible();
  await expect(page.getByRole("link", { name: "Template Studio", exact: true })).toHaveCount(0);
});

test("disabled builder returns graceful 503 gate on /template-studio", async ({ page }) => {
  await page.route(`${API_ORIGIN}/**`, async (route) => {
    const url = new URL(route.request().url());
    const json = (status: number, body: unknown) =>
      route.fulfill({ status, contentType: "application/json", body: JSON.stringify(body) });

    if (url.pathname === "/api/v1/auth/me") {
      return json(200, {
        id: "u-owner",
        email: "owner@hearth.test",
        displayName: "Owner",
        role: "OWNER",
        status: "active",
      });
    }
    if (url.pathname === "/api/v1/quota/alerts") return json(200, { alerts: [] });
    if (url.pathname === "/api/v1/usage") return json(200, makeUsage("max", "Max"));
    return json(200, {});
  });

  await page.route(`${BUILDER_ORIGIN}/**`, async (route) => {
    return route.fulfill({
      status: 503,
      contentType: "application/json",
      body: JSON.stringify({
        error: { code: "template_builder_disabled", message: "Disabled" },
      }),
    });
  });

  await page.goto("/template-studio");
  await expect(page.getByRole("heading", { name: "Template Builder disabled" })).toBeVisible();
  await expect(page.getByRole("link", { name: "Back to Sandboxes" })).toBeVisible();
});

test("owner builds, seals, publishes a template and boots a sandbox from it", async ({ page }) => {
  const templates: Array<{
    id: string;
    slug: string;
    name: string;
    description: string | null;
    baseOs: string;
    ownerId: string;
    visibility: "PRIVATE" | "GLOBAL";
    status: string;
    createdAt: string;
    updatedAt: string;
    versions: Array<{
      id: string;
      version: string;
      strataImageId: string;
      strataImageRef: string;
      digestSha256: string;
      sizeBytes: number;
      changelog: string | null;
      status: string;
      createdAt: string;
    }>;
  }> = [];

  const capturedSandboxCreates: Array<Record<string, unknown>> = [];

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
      });
    }
    if (url.pathname === "/api/v1/auth/csrf") return json(200, { csrfToken: "tpl-e2e-csrf" });
    if (url.pathname === "/api/v1/quota/alerts") return json(200, { alerts: [] });
    if (url.pathname === "/api/v1/usage") return json(200, makeUsage("max", "Max"));
    if (url.pathname === "/api/v1/templates") {
      return json(200, {
        templates: templates
          .filter((t) => t.status === "PUBLISHED")
          .map((t) => ({
            ...t,
            versions: t.versions.filter((v) => v.status === "PUBLISHED"),
          })),
      });
    }
    if (url.pathname === "/api/v1/sandboxes" && method === "GET") {
      return json(200, { sandboxes: [] });
    }
    if (url.pathname === "/api/v1/sandboxes" && method === "POST") {
      const body = JSON.parse(req.postData() ?? "{}") as Record<string, unknown>;
      capturedSandboxCreates.push(body);
      return json(201, {
        id: "sbx-created-1",
        strataSandboxId: "st-created-1",
        name: String(body.name ?? "demo"),
        username: "owner",
        image: "node-22-dev:1.0.0",
        toolchains: body.toolchains ?? [],
        state: "running",
        keepAlive: false,
        driveFolderId: null,
        lastActivityAt: new Date().toISOString(),
        createdAt: new Date().toISOString(),
        updatedAt: new Date().toISOString(),
      });
    }
    return json(200, {});
  });

  await page.route(`${BUILDER_ORIGIN}/**`, async (route) => {
    const req = route.request();
    const url = new URL(req.url());
    const method = req.method();
    const json = (status: number, body: unknown) =>
      route.fulfill({ status, contentType: "application/json", body: JSON.stringify(body) });

    if (url.pathname === "/api/v1/template-builder/base-images") {
      return json(200, {
        images: [
          {
            id: "img_ubuntu24",
            name: "ubuntu-24.04",
            version: "1.0.1",
            tag: "1.0.1",
            digest: "sha256:001122334455",
            sizeBytes: 250_000_000,
            baseOs: "ubuntu-24.04",
            createdAt: new Date().toISOString(),
            immutable: true,
            isBuiltin: true,
          },
        ],
        templates: [],
      });
    }
    if (url.pathname === "/api/v1/template-builder/templates" && method === "GET") {
      return json(200, { templates });
    }
    if (url.pathname === "/api/v1/template-builder/templates" && method === "POST") {
      const body = JSON.parse(req.postData() ?? "{}") as {
        slug: string;
        name: string;
        description?: string;
        baseOs: string;
        visibility: "PRIVATE" | "GLOBAL";
      };
      const now = new Date().toISOString();
      const created = {
        id: "tpl_e2e_1",
        slug: body.slug,
        name: body.name,
        description: body.description ?? null,
        baseOs: body.baseOs,
        ownerId: "u-owner",
        visibility: body.visibility,
        status: "DRAFT",
        createdAt: now,
        updatedAt: now,
        versions: [],
      };
      templates.push(created);
      return json(201, created);
    }
    if (url.pathname === "/api/v1/template-builder/sessions" && method === "POST") {
      const now = Date.now();
      return json(201, {
        session: {
          id: "bs_e2e_1",
          templateId: "tpl_e2e_1",
          targetVersion: "1.0.0",
          baseImageRef: "ubuntu-24.04@1.0.1",
          sandboxId: "sbx_builder_1",
          actorId: "u-owner",
          status: "RUNNING",
          expiresAt: new Date(now + 45 * 60_000).toISOString(),
          errorMessage: null,
          createdAt: new Date(now).toISOString(),
          updatedAt: new Date(now).toISOString(),
        },
        sandbox: {
          id: "sbx_builder_1",
          name: "tplbuild-node-22-dev",
          state: "running",
          terminalUrl: "",
        },
      });
    }
    if (url.pathname === "/api/v1/template-builder/sessions/bs_e2e_1/seal" && method === "POST") {
      const body = JSON.parse(req.postData() ?? "{}") as { changelog?: string };
      const ver = {
        id: "ver_e2e_1",
        templateId: "tpl_e2e_1",
        version: "1.0.0",
        strataImageId: "img_node22_1",
        strataImageRef: "node-22-dev:1.0.0",
        digestSha256: "sha256:deadbeef0123456789abcdef0123456789abcdef0123456789abcdef01234567",
        sizeBytes: 185_000_000,
        changelog: body.changelog ?? null,
        status: "BUILDING",
        createdAt: new Date().toISOString(),
      };
      templates[0]?.versions.push(ver);
      return json(201, {
        version: ver,
        scrub: { removed_entries: 9, paths: ["/tmp/*", "/root/.bash_history"] },
      });
    }
    if (
      url.pathname === "/api/v1/template-builder/templates/tpl_e2e_1/versions/ver_e2e_1/publish" &&
      method === "POST"
    ) {
      if (templates[0]) {
        templates[0].status = "PUBLISHED";
        templates[0].visibility = "GLOBAL";
        if (templates[0].versions[0]) templates[0].versions[0].status = "PUBLISHED";
      }
      return json(200, {
        templateId: "tpl_e2e_1",
        versionId: "ver_e2e_1",
        status: "PUBLISHED",
        visibility: "GLOBAL",
      });
    }
    return json(200, {});
  });

  // 1. Owner opens /template-studio and creates a GLOBAL template
  await page.goto("/template-studio");
  await expect(page.getByRole("link", { name: "Template Studio", exact: true })).toBeVisible();
  await page.fill("#tpl-slug", "node-22-dev");
  await page.fill("#tpl-name", "Node 22 Dev");
  await page.fill("#tpl-description", "Preinstalled Node 22 LTS and build tools");
  await page.selectOption("#tpl-visibility", "GLOBAL");
  await page.getByRole("button", { name: "Create template" }).click();
  await expect(page.getByText("node-22-dev").first()).toBeVisible();

  // 2. Start build session & confirm live terminal mounts
  await page.getByRole("button", { name: "Start Build Session" }).click();
  await expect(page.getByTestId("template-build-terminal")).toBeVisible();
  await expect(page.getByText("tplbuild-node-22-dev")).toBeVisible();

  // 3. Open Seal modal, verify scrub checklist, seal, check sha256 digest, publish
  await page.getByRole("button", { name: "Save & Seal Version" }).click();
  const dialog = page.getByRole("dialog", { name: "Save and Seal Version" });
  await expect(dialog.getByText("/etc/ssh/ssh_host_*")).toBeVisible();
  await dialog.locator("#seal-changelog").fill("Initial Node 22 image");
  await dialog.getByRole("button", { name: "Seal immutable version" }).click();
  await expect(dialog.getByText(/sha256:deadbeef/)).toBeVisible();
  await dialog.getByRole("button", { name: "Publish to Hearth" }).click();
  await expect(page.getByText("PUBLISHED")).toBeVisible();

  // 4. Navigate to /sandboxes, select the published template in Create Sandbox modal, and verify payload
  await page.goto("/sandboxes");
  await page.getByRole("button", { name: "New sandbox" }).click();
  const createDialog = page.getByRole("dialog", { name: "Create sandbox" });
  await createDialog.locator("#sbx-name").fill("demo-node");
  await createDialog.getByRole("button", { name: /Template \(1\)/ }).click();
  await expect(createDialog.getByText(/sharedBaseBytes/)).toBeVisible();
  await createDialog.getByRole("button", { name: "Create sandbox" }).click();

  await expect.poll(() => capturedSandboxCreates.length).toBe(1);
  expect(capturedSandboxCreates[0]).toMatchObject({
    name: "demo-node",
    templateVersionId: "ver_e2e_1",
  });
});
