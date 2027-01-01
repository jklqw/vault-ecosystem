"use client";

import { ApiError } from "./api-client";

const HEARTH_API_BASE = process.env.NEXT_PUBLIC_API_URL ?? "http://localhost:3001";
const BUILDER_BASE =
  process.env.NEXT_PUBLIC_TEMPLATE_BUILDER_URL !== undefined
    ? process.env.NEXT_PUBLIC_TEMPLATE_BUILDER_URL
    : "http://127.0.0.1:4100";

let cachedCsrf: string | null = null;

async function ensureCsrfToken(): Promise<string> {
  if (cachedCsrf) return cachedCsrf;
  const res = await fetch(`${HEARTH_API_BASE}/api/v1/auth/csrf`, { credentials: "include" });
  if (!res.ok) {
    throw new ApiError(res.status, "CSRF_FETCH_FAILED", "Failed to obtain CSRF token");
  }
  const data = (await res.json()) as { csrfToken?: string };
  if (!data.csrfToken) {
    throw new ApiError(500, "CSRF_MISSING", "CSRF token missing from response");
  }
  cachedCsrf = data.csrfToken;
  return cachedCsrf;
}

export function resetTemplateStudioCsrf() {
  cachedCsrf = null;
}

async function tbRequest<T = unknown>(
  path: string,
  opts: { method?: string; body?: unknown } = {},
): Promise<T> {
  const method = opts.method ?? (opts.body !== undefined ? "POST" : "GET");
  const headers: Record<string, string> = {};
  if (opts.body !== undefined) {
    headers["content-type"] = "application/json";
  }
  if (method !== "GET" && method !== "HEAD") {
    headers["x-csrf-token"] = await ensureCsrfToken();
  }

  let res: Response;
  try {
    res = await fetch(`${BUILDER_BASE}${path}`, {
      method,
      credentials: "include",
      headers,
      ...(opts.body !== undefined ? { body: JSON.stringify(opts.body) } : {}),
    });
  } catch {
    throw new ApiError(
      503,
      "template_builder_unreachable",
      "Template Builder service is unreachable or disabled.",
    );
  }

  if (res.status === 401) {
    resetTemplateStudioCsrf();
  }

  if (!res.ok) {
    let code = "ERROR";
    let message = res.statusText || "Request failed";
    let details: unknown;
    try {
      const json = (await res.json()) as {
        error?: { code?: string; message?: string; details?: unknown };
      };
      code = json?.error?.code ?? code;
      message = json?.error?.message ?? message;
      details = json?.error?.details;
    } catch {
      // Ignore malformed error body.
    }
    throw new ApiError(res.status, code, message, details);
  }

  if (res.status === 204) return undefined as T;
  return res.json() as Promise<T>;
}

export interface BaseImageItem {
  id: string;
  name: string;
  version: string;
  tag: string;
  digest: string;
  sizeBytes: number;
  baseOs: string;
  createdAt: string;
  immutable: boolean;
  isBuiltin: boolean;
}

export interface TemplateVersionItem {
  id: string;
  templateId?: string;
  version: string;
  strataImageId: string;
  strataImageRef: string;
  digestSha256: string;
  sizeBytes: number;
  changelog: string | null;
  status: "BUILDING" | "PUBLISHED" | "DEPRECATED" | string;
  createdAt: string;
}

export interface TemplateItem {
  id: string;
  slug: string;
  name: string;
  description: string | null;
  baseOs: string;
  ownerId: string;
  visibility: "PRIVATE" | "GLOBAL";
  status: "DRAFT" | "PUBLISHED" | "ARCHIVED" | string;
  createdAt: string;
  updatedAt: string;
  versions: TemplateVersionItem[];
}

export interface BuildSessionItem {
  id: string;
  templateId: string;
  targetVersion: string;
  baseImageRef: string;
  sandboxId: string | null;
  actorId: string;
  status: "PENDING" | "RUNNING" | "SEALING" | "COMPLETED" | "FAILED" | "EXPIRED" | string;
  expiresAt: string;
  errorMessage: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface StartBuildSessionResponse {
  session: BuildSessionItem;
  sandbox: {
    id: string;
    name: string;
    state: string;
    terminalUrl: string;
  };
}

export interface SealBuildSessionResponse {
  version: TemplateVersionItem;
  scrub: {
    removed_entries: number;
    paths: string[];
  } | null;
}

export const templateStudioApi = {
  listBaseImages: () =>
    tbRequest<{ images: BaseImageItem[]; templates: TemplateItem[] }>(
      "/api/v1/template-builder/base-images",
    ),

  listTemplates: () =>
    tbRequest<{ templates: TemplateItem[] }>("/api/v1/template-builder/templates"),

  createTemplate: (payload: {
    slug: string;
    name: string;
    description?: string;
    baseOs: string;
    visibility: "PRIVATE" | "GLOBAL";
  }) =>
    tbRequest<TemplateItem>("/api/v1/template-builder/templates", {
      method: "POST",
      body: payload,
    }),

  startSession: (payload: {
    templateId: string;
    targetVersion: string;
    baseImageRef: string;
    ttlMinutes: number;
  }) =>
    tbRequest<StartBuildSessionResponse>("/api/v1/template-builder/sessions", {
      method: "POST",
      body: payload,
    }),

  sealSession: (
    sessionId: string,
    payload: { changelog?: string; scrubPaths?: string[] },
  ) =>
    tbRequest<SealBuildSessionResponse>(
      `/api/v1/template-builder/sessions/${encodeURIComponent(sessionId)}/seal`,
      { method: "POST", body: payload },
    ),

  cancelSession: (sessionId: string) =>
    tbRequest<void>(
      `/api/v1/template-builder/sessions/${encodeURIComponent(sessionId)}`,
      { method: "DELETE" },
    ),

  publishVersion: (
    templateId: string,
    versionId: string,
    visibility?: "PRIVATE" | "GLOBAL",
  ) =>
    tbRequest<{
      templateId: string;
      versionId: string;
      status: string;
      visibility: "PRIVATE" | "GLOBAL";
    }>(
      `/api/v1/template-builder/templates/${encodeURIComponent(templateId)}/versions/${encodeURIComponent(versionId)}/publish`,
      { method: "POST", body: visibility ? { visibility } : {} },
    ),

  archiveVersion: (templateId: string, versionId: string) =>
    tbRequest<{ templateId: string; versionId: string; status: string }>(
      `/api/v1/template-builder/templates/${encodeURIComponent(templateId)}/versions/${encodeURIComponent(versionId)}/archive`,
      { method: "POST", body: {} },
    ),
};

export const DEFAULT_SCRUB_PATHS = [
  "/tmp/*",
  "/var/tmp/*",
  "/var/cache/apt/archives/*",
  "/root/.bash_history",
  "/home/*/.bash_history",
  "/home/*/.zsh_history",
  "/etc/ssh/ssh_host_*",
  "/home/*",
] as const;
