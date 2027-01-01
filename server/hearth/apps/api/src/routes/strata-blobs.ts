import type { FastifyInstance, FastifyReply, FastifyRequest } from "fastify";
import {
  BLOB_ID_RE,
  HEX_PREFIX_RE,
  requireContractAuth,
  validateStrataOwner,
} from "../services/contract-auth.js";

export const MAX_BLOB_BYTES = 16 * 1024 * 1024; // 16 MiB normative Contract A.1 cap
const MAX_CHECK_IDS = 1000;

export interface StrataBlobsRouteOptions {
  contractToken?: string | undefined;
  driveApiUrl?: string | undefined;
  driveServiceToken?: string | undefined;
  maxBlobBytes?: number | undefined;
  fetchImpl?: typeof globalThis.fetch | undefined;
}

function getDriveConfig(app: FastifyInstance, opts: StrataBlobsRouteOptions) {
  const driveUrl = (opts.driveApiUrl ?? app.env.DRIVE_API_URL)?.replace(/\/+$/, "");
  const driveToken = opts.driveServiceToken ?? app.env.DRIVE_SERVICE_TOKEN;
  return { driveUrl, driveToken };
}

function requireOwner(request: FastifyRequest, reply: FastifyReply): string | null {
  const owner = validateStrataOwner(request.headers["x-strata-owner"]);
  if (!owner) {
    void reply.status(400).send({ code: "invalid_owner", message: "Invalid X-Strata-Owner header" });
    return null;
  }
  return owner;
}

async function forwardJsonOrEmpty(res: Response, reply: FastifyReply): Promise<FastifyReply> {
  if (res.status === 204) {
    return reply.status(204).send();
  }
  const contentType = res.headers.get("content-type") ?? "";
  if (contentType.includes("application/json")) {
    const body = await res.json().catch(() => ({ code: "upstream_error", message: "Invalid JSON" }));
    return reply.status(res.status).send(body);
  }
  const buf = Buffer.from(await res.arrayBuffer());
  if (contentType) {
    reply.header("Content-Type", contentType);
  }
  return reply.status(res.status).send(buf);
}

/**
 * Strata Contract A.1 BlobStore HTTP bridge (`/v1/blobs*`) backed by Drive.
 * Zero cross-owner deduplication; Drive enforces strict per-owner isolation.
 */
export async function strataBlobsRoutes(
  app: FastifyInstance,
  opts: StrataBlobsRouteOptions = {},
): Promise<void> {
  const contractToken = opts.contractToken ?? app.env.STRATA_CONTRACT_TOKEN;
  const maxBytes = opts.maxBlobBytes ?? MAX_BLOB_BYTES;
  const fetchImpl = opts.fetchImpl ?? globalThis.fetch;

  // Accept opaque binary streams on PUT /v1/blobs/:id without Fastify's JSON parser.
  app.addContentTypeParser("application/octet-stream", (_req, payload, done) => {
    done(null, payload);
  });

  function ensureDrive(reply: FastifyReply): { driveUrl: string; driveToken: string } | null {
    const { driveUrl, driveToken } = getDriveConfig(app, opts);
    if (!driveUrl || !driveToken) {
      void reply.status(503).send({
        code: "blob_backend_unconfigured",
        message: "Drive blob backend is not configured",
      });
      return null;
    }
    return { driveUrl, driveToken };
  }

  function driveHeaders(driveToken: string, owner: string, extra?: Record<string, string>) {
    return {
      Authorization: `Bearer ${driveToken}`,
      "X-Strata-Owner": owner,
      ...extra,
    };
  }

  app.post("/v1/blobs:check", async (request, reply) => {
    if (!requireContractAuth(request, reply, contractToken)) return;
    const owner = requireOwner(request, reply);
    if (!owner) return;
    const drive = ensureDrive(reply);
    if (!drive) return;

    const body = request.body as { ids?: unknown } | undefined;
    if (!body || !Array.isArray(body.ids)) {
      return reply.status(400).send({ code: "invalid_request", message: "ids array required" });
    }
    if (body.ids.length > MAX_CHECK_IDS) {
      return reply
        .status(400)
        .send({ code: "too_many_ids", message: `Maximum ${MAX_CHECK_IDS} IDs per check` });
    }
    for (const id of body.ids) {
      if (typeof id !== "string" || !BLOB_ID_RE.test(id)) {
        return reply.status(400).send({ code: "invalid_blob_id", message: "Invalid blob ID format" });
      }
    }

    try {
      const res = await fetchImpl(`${drive.driveUrl}/v1/blobs:check`, {
        method: "POST",
        headers: driveHeaders(drive.driveToken, owner, { "Content-Type": "application/json" }),
        body: JSON.stringify({ ids: body.ids }),
        signal: AbortSignal.timeout(15_000),
      });
      return forwardJsonOrEmpty(res, reply);
    } catch {
      return reply.status(502).send({ code: "upstream_unavailable", message: "Drive unreachable" });
    }
  });

  app.get("/v1/blobs:usage", async (request, reply) => {
    if (!requireContractAuth(request, reply, contractToken)) return;
    const owner = requireOwner(request, reply);
    if (!owner) return;
    const drive = ensureDrive(reply);
    if (!drive) return;

    try {
      const res = await fetchImpl(`${drive.driveUrl}/v1/blobs:usage`, {
        method: "GET",
        headers: driveHeaders(drive.driveToken, owner),
        signal: AbortSignal.timeout(10_000),
      });
      return forwardJsonOrEmpty(res, reply);
    } catch {
      return reply.status(502).send({ code: "upstream_unavailable", message: "Drive unreachable" });
    }
  });

  app.get("/v1/blobs", async (request, reply) => {
    if (!requireContractAuth(request, reply, contractToken)) return;
    const owner = requireOwner(request, reply);
    if (!owner) return;
    const drive = ensureDrive(reply);
    if (!drive) return;

    const query = request.query as { prefix?: string; cursor?: string; limit?: string };
    const prefix = query.prefix ?? "";
    const cursor = query.cursor ?? "";
    if (!HEX_PREFIX_RE.test(prefix) || !HEX_PREFIX_RE.test(cursor)) {
      return reply.status(400).send({ code: "invalid_query", message: "Invalid hex query param" });
    }
    const qs = new URLSearchParams();
    if (prefix) qs.set("prefix", prefix);
    if (cursor) qs.set("cursor", cursor);
    if (query.limit) qs.set("limit", query.limit);
    const suffix = qs.toString() ? `?${qs.toString()}` : "";

    try {
      const res = await fetchImpl(`${drive.driveUrl}/v1/blobs${suffix}`, {
        method: "GET",
        headers: driveHeaders(drive.driveToken, owner),
        signal: AbortSignal.timeout(10_000),
      });
      return forwardJsonOrEmpty(res, reply);
    } catch {
      return reply.status(502).send({ code: "upstream_unavailable", message: "Drive unreachable" });
    }
  });

  app.head("/v1/blobs/:id", async (request, reply) => {
    if (!requireContractAuth(request, reply, contractToken)) return;
    const owner = requireOwner(request, reply);
    if (!owner) return;
    const drive = ensureDrive(reply);
    if (!drive) return;

    const { id } = request.params as { id: string };
    if (!BLOB_ID_RE.test(id)) {
      return reply.status(400).send();
    }

    try {
      const res = await fetchImpl(`${drive.driveUrl}/v1/blobs/${id}`, {
        method: "HEAD",
        headers: driveHeaders(drive.driveToken, owner),
        signal: AbortSignal.timeout(10_000),
      });
      const len = res.headers.get("content-length");
      if (len) reply.header("Content-Length", len);
      return reply.status(res.status).send();
    } catch {
      return reply.status(502).send();
    }
  });

  app.get("/v1/blobs/:id", async (request, reply) => {
    if (!requireContractAuth(request, reply, contractToken)) return;
    const owner = requireOwner(request, reply);
    if (!owner) return;
    const drive = ensureDrive(reply);
    if (!drive) return;

    const { id } = request.params as { id: string };
    if (!BLOB_ID_RE.test(id)) {
      return reply.status(400).send({ code: "invalid_blob_id", message: "Invalid blob ID format" });
    }

    try {
      const res = await fetchImpl(`${drive.driveUrl}/v1/blobs/${id}`, {
        method: "GET",
        headers: driveHeaders(drive.driveToken, owner),
        signal: AbortSignal.timeout(30_000),
      });
      if (!res.ok) {
        return forwardJsonOrEmpty(res, reply);
      }
      const len = res.headers.get("content-length");
      if (len) reply.header("Content-Length", len);
      reply.header("Content-Type", "application/octet-stream");
      reply.header("X-Content-Type-Options", "nosniff");
      reply.header("Cache-Control", "private, no-store");
      return reply.status(200).send(Buffer.from(await res.arrayBuffer()));
    } catch {
      return reply.status(502).send({ code: "upstream_unavailable", message: "Drive unreachable" });
    }
  });

  app.put("/v1/blobs/:id", { bodyLimit: maxBytes }, async (request, reply) => {
    if (!requireContractAuth(request, reply, contractToken)) return;
    const owner = requireOwner(request, reply);
    if (!owner) return;
    const drive = ensureDrive(reply);
    if (!drive) return;

    const { id } = request.params as { id: string };
    if (!BLOB_ID_RE.test(id)) {
      return reply.status(400).send({ code: "invalid_blob_id", message: "Invalid blob ID format" });
    }

    // Fast-reject declared oversized Content-Length.
    const declaredHeader = request.headers["content-length"];
    if (declaredHeader !== undefined) {
      const declared = Number(declaredHeader);
      if (!Number.isInteger(declared) || declared < 0) {
        return reply
          .status(400)
          .send({ code: "invalid_content_length", message: "Invalid Content-Length" });
      }
      if (declared > maxBytes) {
        return reply
          .status(413)
          .send({ code: "payload_too_large", message: `Blob exceeds ${maxBytes} bytes` });
      }
    }

    // Read stream with strict hard cap so unbounded payloads are never buffered.
    const chunks: Buffer[] = [];
    let total = 0;
    const stream = request.raw;
    for await (const chunk of stream) {
      const buf = Buffer.isBuffer(chunk) ? chunk : Buffer.from(chunk as Uint8Array);
      total += buf.length;
      if (total > maxBytes) {
        return reply
          .status(413)
          .send({ code: "payload_too_large", message: `Blob exceeds ${maxBytes} bytes` });
      }
      chunks.push(buf);
    }
    const payload = Buffer.concat(chunks, total);

    try {
      const res = await fetchImpl(`${drive.driveUrl}/v1/blobs/${id}`, {
        method: "PUT",
        headers: driveHeaders(drive.driveToken, owner, {
          "Content-Type": "application/octet-stream",
          "Content-Length": String(payload.length),
        }),
        body: payload,
        signal: AbortSignal.timeout(30_000),
      });
      return forwardJsonOrEmpty(res, reply);
    } catch {
      return reply.status(502).send({ code: "upstream_unavailable", message: "Drive unreachable" });
    }
  });

  app.delete("/v1/blobs/:id", async (request, reply) => {
    if (!requireContractAuth(request, reply, contractToken)) return;
    const owner = requireOwner(request, reply);
    if (!owner) return;
    const drive = ensureDrive(reply);
    if (!drive) return;

    const { id } = request.params as { id: string };
    if (!BLOB_ID_RE.test(id)) {
      return reply.status(400).send({ code: "invalid_blob_id", message: "Invalid blob ID format" });
    }

    try {
      const res = await fetchImpl(`${drive.driveUrl}/v1/blobs/${id}`, {
        method: "DELETE",
        headers: driveHeaders(drive.driveToken, owner),
        signal: AbortSignal.timeout(10_000),
      });
      return forwardJsonOrEmpty(res, reply);
    } catch {
      return reply.status(502).send({ code: "upstream_unavailable", message: "Drive unreachable" });
    }
  });
}
