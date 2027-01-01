import type { FastifyInstance } from "fastify";
import { z } from "zod";
import { AppError } from "../lib/errors.js";

const MAX_HOME_FILE_BYTES = 5 * 1024 * 1024;
const MAX_PATH_LEN = 1024;
const MAX_PATH_DEPTH = 32;
// eslint-disable-next-line no-control-regex
const CONTROL_CHAR_RE = /[\x00-\x1f\x7f]/;
const ENCODED_TRAVERSAL_RE = /%2e%2e|%2f|%5c|%00/i;

export function assertSafeHomePath(rawPath: string): string {
  if (typeof rawPath !== "string" || rawPath.length === 0) {
    throw AppError.badRequest("INVALID_PATH", "Path must be non-empty");
  }
  if (rawPath.length > MAX_PATH_LEN) {
    throw AppError.badRequest("INVALID_PATH", "Path exceeds maximum length");
  }
  if (CONTROL_CHAR_RE.test(rawPath) || rawPath.startsWith("/") || rawPath.includes("\\")) {
    throw AppError.badRequest("INVALID_PATH", "Path contains forbidden characters");
  }
  if (/^[A-Za-z]:/.test(rawPath) || ENCODED_TRAVERSAL_RE.test(rawPath)) {
    throw AppError.badRequest("INVALID_PATH", "Path traversal is forbidden");
  }
  const segments = rawPath.split("/");
  if (segments.length > MAX_PATH_DEPTH) {
    throw AppError.badRequest("INVALID_PATH", "Path exceeds maximum depth");
  }
  for (const seg of segments) {
    if (!seg || seg === "." || seg === "..") {
      throw AppError.badRequest("INVALID_PATH", "Invalid path segment");
    }
  }
  return rawPath;
}

function encodePosixPath(relPath: string): string {
  return relPath
    .split("/")
    .map((seg) => encodeURIComponent(seg))
    .join("/");
}

const WriteHomeFileSchema = z.object({
  path: z.string().min(1).max(MAX_PATH_LEN),
  content: z.string().max(MAX_HOME_FILE_BYTES),
  expectedEtag: z.string().max(256).optional(),
});

async function getOwnedSandbox(app: FastifyInstance, id: string, ownerId: string) {
  const record = await app.prisma.sandboxRecord.findFirst({
    where: { id, ownerId, deletedAt: null },
  });
  if (!record) {
    throw AppError.notFound("SANDBOX_NOT_FOUND", "Sandbox not found");
  }
  return record;
}

function requireStrata(app: FastifyInstance) {
  if (!app.strata) {
    throw new AppError(503, "strata_unconfigured", "Sandbox engine is not configured");
  }
  return app.strata;
}

export async function sandboxHomeFileRoutes(app: FastifyInstance): Promise<void> {
  const authed = { preHandler: app.requireAuth };

  app.get("/api/v1/sandboxes/:id/home/tree", authed, async (request) => {
    const { id } = request.params as { id: string };
    const { prefix } = request.query as { prefix?: string };
    const strata = requireStrata(app);
    const record = await getOwnedSandbox(app, id, request.user!.id);

    const qs = new URLSearchParams({ recursive: "true", limit: "500" });
    if (prefix) {
      qs.set("prefix", assertSafeHomePath(prefix));
    }

    const res = await strata.rawFetch(
      `/v1/sandboxes/${encodeURIComponent(record.strataSandboxId)}/home/tree?${qs.toString()}`,
      { method: "GET" },
    );
    if (res.status === 409) {
      throw AppError.conflict("sandbox_not_running", "Sandbox must be running to browse files");
    }
    if (!res.ok) {
      throw new AppError(res.status >= 500 ? 502 : res.status, "home_tree_failed", "Failed to list sandbox files");
    }
    const body = (await res.json()) as {
      entries?: Array<{ path: string; type: string; size?: number; etag?: string; mtime?: string }>;
    };
    return {
      sandboxId: record.id,
      username: record.username,
      entries: body.entries ?? [],
    };
  });

  app.get("/api/v1/sandboxes/:id/home/files", authed, async (request) => {
    const { id } = request.params as { id: string };
    const { path } = request.query as { path?: string };
    const relPath = assertSafeHomePath(path ?? "");
    const strata = requireStrata(app);
    const record = await getOwnedSandbox(app, id, request.user!.id);

    const res = await strata.rawFetch(
      `/v1/sandboxes/${encodeURIComponent(record.strataSandboxId)}/home/files/${encodePosixPath(relPath)}`,
      { method: "GET" },
    );
    if (res.status === 404) {
      throw AppError.notFound("FILE_NOT_FOUND", `File not found: ${relPath}`);
    }
    if (res.status === 415) {
      throw new AppError(415, "UNSUPPORTED_FILE", "Symlinks and special files cannot be opened");
    }
    if (res.status === 409) {
      throw AppError.conflict("sandbox_not_running", "Sandbox must be running to read files");
    }
    if (!res.ok) {
      throw new AppError(502, "home_read_failed", "Failed to read file from sandbox");
    }
    const buf = Buffer.from(await res.arrayBuffer());
    if (buf.length > MAX_HOME_FILE_BYTES) {
      throw new AppError(413, "FILE_TOO_LARGE", "File exceeds editor size limit (5 MiB)");
    }
    return {
      path: relPath,
      content: buf.toString("utf8"),
      etag: res.headers.get("etag"),
      size: buf.length,
    };
  });

  app.put("/api/v1/sandboxes/:id/home/files", authed, async (request) => {
    const { id } = request.params as { id: string };
    const body = WriteHomeFileSchema.parse(request.body ?? {});
    const relPath = assertSafeHomePath(body.path);
    const strata = requireStrata(app);
    const record = await getOwnedSandbox(app, id, request.user!.id);

    const data = Buffer.from(body.content, "utf8");
    const headers: Record<string, string> = {
      "Content-Type": "application/octet-stream",
      "Content-Length": String(data.length),
    };
    if (body.expectedEtag) {
      headers["If-Match"] = body.expectedEtag;
    }

    const res = await strata.rawFetch(
      `/v1/sandboxes/${encodeURIComponent(record.strataSandboxId)}/home/files/${encodePosixPath(relPath)}?mkdirs=true`,
      {
        method: "PUT",
        headers,
        body: new Uint8Array(data),
      },
    );

    if (res.status === 409 || res.status === 412) {
      let currentEtag: string | null = res.headers.get("etag");
      try {
        const j = (await res.json()) as { etag?: string; details?: { etag?: string } };
        currentEtag = currentEtag ?? j.etag ?? j.details?.etag ?? null;
      } catch {
        // Keep header ETag if present.
      }
      throw new AppError(
        409,
        "home_file_conflict",
        "File was modified inside the sandbox since you loaded it",
        { path: relPath, currentEtag },
      );
    }
    if (res.status === 507) {
      throw new AppError(507, "quota_exceeded", "Storage quota exceeded");
    }
    if (!res.ok) {
      throw new AppError(res.status >= 500 ? 502 : res.status, "home_write_failed", "Failed to save file");
    }

    return {
      path: relPath,
      etag: res.headers.get("etag"),
      size: data.length,
    };
  });

  app.delete("/api/v1/sandboxes/:id/home/files", authed, async (request, reply) => {
    const { id } = request.params as { id: string };
    const { path } = request.query as { path?: string };
    const relPath = assertSafeHomePath(path ?? "");
    const strata = requireStrata(app);
    const record = await getOwnedSandbox(app, id, request.user!.id);

    const res = await strata.rawFetch(
      `/v1/sandboxes/${encodeURIComponent(record.strataSandboxId)}/home/files/${encodePosixPath(relPath)}`,
      { method: "DELETE" },
    );
    if (!res.ok && res.status !== 404) {
      throw new AppError(res.status >= 500 ? 502 : res.status, "home_delete_failed", "Failed to delete file");
    }
    return reply.status(204).send();
  });
}
