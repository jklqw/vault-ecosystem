import type { FastifyReply, FastifyRequest } from "fastify";
import { hashToken, SESSION_COOKIE } from "../services/sessions.js";

const MUTATION_METHODS = new Set(["POST", "PUT", "PATCH", "DELETE"]);
const HEARTH_MUTATION_PREFIXES = [
  "/api/v1/sandboxes",
  "/api/v1/ssh-keys",
  "/api/v1/abuse",
  "/api/v1/quota",
  "/api/v1/admin",
];

export interface HearthRateLimitOptions {
  max: number;
  windowMs: number;
  adminMax?: number | undefined;
  adminWindowMs?: number | undefined;
  nowFn?: (() => number) | undefined;
}

export function isAdminMutationPath(urlPath: string, method: string): boolean {
  if (!MUTATION_METHODS.has(method.toUpperCase())) {
    return false;
  }
  const qIdx = urlPath.indexOf("?");
  const pathname = qIdx >= 0 ? urlPath.slice(0, qIdx) : urlPath;
  return pathname === "/api/v1/admin" || pathname.startsWith("/api/v1/admin/");
}

export function isHearthMutationPath(urlPath: string, method: string): boolean {
  if (!MUTATION_METHODS.has(method.toUpperCase())) {
    return false;
  }
  const qIdx = urlPath.indexOf("?");
  const pathname = qIdx >= 0 ? urlPath.slice(0, qIdx) : urlPath;
  return HEARTH_MUTATION_PREFIXES.some(
    (prefix) => pathname === prefix || pathname.startsWith(`${prefix}/`),
  );
}

/**
 * In-memory per-user/per-session sliding-window rate limiter for Hearth mutation endpoints.
 * Bounds memory by pruning expired timestamps and evicting idle buckets.
 */
export function createHearthMutationRateLimitHook(opts: HearthRateLimitOptions) {
  const max = Math.max(1, opts.max);
  const windowMs = Math.max(1_000, opts.windowMs);
  const adminMax = Math.max(1, opts.adminMax ?? Math.min(max, 20));
  const adminWindowMs = Math.max(1_000, opts.adminWindowMs ?? windowMs);
  const nowFn = opts.nowFn ?? Date.now;
  const buckets = new Map<string, number[]>();
  const maxBuckets = 10_000;

  function pruneIfNeeded(now: number): void {
    if (buckets.size < maxBuckets) {
      return;
    }
    const cutoff = now - Math.max(windowMs, adminWindowMs);
    for (const [key, timestamps] of buckets.entries()) {
      const recent = timestamps.filter((t) => t > cutoff);
      if (recent.length === 0) {
        buckets.delete(key);
      } else {
        buckets.set(key, recent);
      }
    }
  }

  return async function hearthMutationRateLimit(
    request: FastifyRequest,
    reply: FastifyReply,
  ): Promise<void> {
    if (!isHearthMutationPath(request.url, request.method)) {
      return;
    }

    const isAdmin = isAdminMutationPath(request.url, request.method);
    const limitMax = isAdmin ? adminMax : max;
    const limitWindowMs = isAdmin ? adminWindowMs : windowMs;
    const now = nowFn();
    const cutoff = now - limitWindowMs;
    pruneIfNeeded(now);

    const sessionToken = request.cookies[SESSION_COOKIE];
    const scopePrefix = isAdmin ? "admin:" : "";
    const bucketKey = request.user?.id
      ? `${scopePrefix}user:${request.user.id}`
      : sessionToken
        ? `${scopePrefix}sess:${hashToken(sessionToken).slice(0, 24)}`
        : `${scopePrefix}ip:${request.ip}`;

    const existing = buckets.get(bucketKey) ?? [];
    const recent = existing.filter((t) => t > cutoff);

    if (recent.length >= limitMax) {
      const oldest = recent[0] ?? now;
      const retryAfterSeconds = Math.max(1, Math.ceil((oldest + limitWindowMs - now) / 1000));
      reply.header("Retry-After", String(retryAfterSeconds));
      return reply.status(429).send({
        error: {
          code: "RATE_LIMITED",
          message: "Too many mutation requests; please retry shortly",
          requestId: request.id,
          retryAfterSeconds,
        },
      });
    }

    recent.push(now);
    buckets.set(bucketKey, recent);
  };
}
