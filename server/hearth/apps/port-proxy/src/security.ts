import { createHash } from "node:crypto";
import type { IncomingHttpHeaders } from "node:http";

export const DEFAULT_PROTECTED_COOKIES = [
  "webide_session",
  "webide_csrf",
  "hearth_session",
  "hearth_csrf",
] as const;

const STRIPPED_REQUEST_HEADERS = new Set([
  "authorization",
  "proxy-authorization",
  "x-csrf-token",
  "x-forwarded-host",
  "x-forwarded-for",
  "x-real-ip",
  "x-runner-capability",
  "x-strata-owner",
  "x-strata-signature",
  "x-strata-timestamp",
]);

const DNS_LABEL_RE = /^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$/;
// eslint-disable-next-line no-control-regex
const CONTROL_CHAR_RE = /[\x00-\x1f\x7f\s/\\@]/;

function escapeRegex(str: string): string {
  return str.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
}

function hashKey(raw: string): string {
  return createHash("sha256").update(raw).digest("hex").slice(0, 24);
}

export interface ValidatedPreviewHost {
  subdomain: string;
  normalizedHost: string;
}

/**
 * Counts raw `Host` headers to defeat HTTP request-smuggling duplicate-Host attacks.
 */
export function hasDuplicateHostHeader(rawHeaders: readonly string[] | undefined): boolean {
  if (!rawHeaders) return false;
  let count = 0;
  for (let i = 0; i < rawHeaders.length; i += 2) {
    if (rawHeaders[i]?.toLowerCase() === "host") {
      count += 1;
      if (count > 1) return true;
    }
  }
  return false;
}

/**
 * Strictly validates `Host` against `<single-dns-label>.<previewDomain>[:port]`.
 * Rejects missing Host, IP literals, nested subdomains, CRLF/path/control chars,
 * bare previewDomain, and requests targeting the Hearth control-plane origin.
 */
export function validatePreviewHostHeader(
  hostHeader: string | undefined,
  previewDomain: string,
  rawHeaders?: readonly string[],
): ValidatedPreviewHost | null {
  if (hasDuplicateHostHeader(rawHeaders)) return null;
  if (!hostHeader || typeof hostHeader !== "string") return null;
  if (CONTROL_CHAR_RE.test(hostHeader)) return null;

  const base = previewDomain.trim().toLowerCase().replace(/^\.+|\.+$/g, "");
  if (!base || CONTROL_CHAR_RE.test(base)) return null;

  const match = new RegExp(`^([a-z0-9-]+)\\.${escapeRegex(base)}(?::(\\d{1,5}))?$`, "i").exec(
    hostHeader,
  );
  if (!match) return null;

  const subdomain = match[1]!.toLowerCase();
  if (!DNS_LABEL_RE.test(subdomain)) return null;

  const portStr = match[2];
  if (portStr !== undefined) {
    const port = Number(portStr);
    if (!Number.isInteger(port) || port < 1 || port > 65_535) return null;
  }

  return {
    subdomain,
    normalizedHost: `${subdomain}.${base}`,
  };
}

/**
 * SSRF/port guard: allows only 80, 443, and unprivileged TCP ports 1024..65535.
 */
export function isAllowedProxyPort(port: number): boolean {
  if (!Number.isInteger(port)) return false;
  return port === 80 || port === 443 || (port >= 1024 && port <= 65_535);
}

/**
 * Validates WebSocket `Origin` header on private preview routes to prevent CSWSH.
 * Requests without `Origin` (non-browser CLI tools) are allowed since they already
 * passed session/token auth.
 */
export function isAllowedPrivateWsOrigin(
  originHeader: string | undefined,
  expectedPreviewHost: string,
): boolean {
  if (!originHeader) return true;
  try {
    const parsed = new URL(originHeader);
    if (parsed.protocol !== "http:" && parsed.protocol !== "https:") return false;
    return parsed.hostname.toLowerCase() === expectedPreviewHost.toLowerCase();
  } catch {
    return false;
  }
}

/**
 * Strips Hearth session/CSRF cookies and sensitive control-plane headers before
 * forwarding traffic into an untrusted user sandbox app.
 */
export function stripProtectedCookies(
  cookieHeader: string | undefined,
  protectedCookies: ReadonlySet<string>,
): string | undefined {
  if (!cookieHeader) return undefined;
  const kept: string[] = [];
  for (const part of cookieHeader.split(";")) {
    const trimmed = part.trim();
    if (!trimmed) continue;
    const eq = trimmed.indexOf("=");
    const name = (eq >= 0 ? trimmed.slice(0, eq) : trimmed).trim().toLowerCase();
    if (!protectedCookies.has(name)) {
      kept.push(trimmed);
    }
  }
  return kept.length > 0 ? kept.join("; ") : undefined;
}

export function isolateProxyRequestHeaders(
  headers: IncomingHttpHeaders,
  opts?: {
    protectedCookies?: readonly string[] | undefined;
    preserveUpgrade?: boolean | undefined;
  },
): Record<string, string | string[]> {
  const protectedSet = new Set(
    (opts?.protectedCookies ?? DEFAULT_PROTECTED_COOKIES).map((c) => c.toLowerCase()),
  );
  const out: Record<string, string | string[]> = {};
  for (const [rawKey, value] of Object.entries(headers)) {
    if (value === undefined) continue;
    const key = rawKey.toLowerCase();
    if (STRIPPED_REQUEST_HEADERS.has(key)) continue;
    if (!opts?.preserveUpgrade && (key === "connection" || key === "upgrade" || key === "keep-alive")) {
      continue;
    }
    if (key === "cookie") {
      const joined = Array.isArray(value) ? value.join("; ") : value;
      const filtered = stripProtectedCookies(joined, protectedSet);
      if (filtered) out.cookie = filtered;
      continue;
    }
    out[key] = value;
  }
  return out;
}

/**
 * Rewrites `Set-Cookie` headers from untrusted sandbox apps:
 * - Drops any cookie whose name collides with a protected Hearth cookie (session fixation guard).
 * - Strips any `Domain=...` attribute so cookies remain host-only on the preview subdomain.
 */
export function isolateProxyResponseHeaders(
  headers: IncomingHttpHeaders,
  opts?: { protectedCookies?: readonly string[] | undefined },
): Record<string, string | string[]> {
  const protectedSet = new Set(
    (opts?.protectedCookies ?? DEFAULT_PROTECTED_COOKIES).map((c) => c.toLowerCase()),
  );
  const out: Record<string, string | string[]> = {};
  for (const [rawKey, value] of Object.entries(headers)) {
    if (value === undefined) continue;
    const key = rawKey.toLowerCase();
    if (key === "set-cookie") {
      const list = Array.isArray(value) ? value : [value];
      const safe: string[] = [];
      for (const cookieStr of list) {
        const semi = cookieStr.indexOf(";");
        const pair = (semi >= 0 ? cookieStr.slice(0, semi) : cookieStr).trim();
        const eq = pair.indexOf("=");
        const name = (eq >= 0 ? pair.slice(0, eq) : pair).trim().toLowerCase();
        if (!name || protectedSet.has(name)) continue;

        const attrs =
          semi >= 0
            ? cookieStr
                .slice(semi + 1)
                .split(";")
                .map((a) => a.trim())
                .filter((a) => a.length > 0 && !a.toLowerCase().startsWith("domain="))
            : [];
        safe.push(attrs.length > 0 ? `${pair}; ${attrs.join("; ")}` : pair);
      }
      if (safe.length > 0) {
        out["set-cookie"] = safe;
      }
      continue;
    }
    out[key] = value;
  }
  return out;
}

export interface RateLimitDecision {
  allowed: boolean;
  retryAfterSeconds: number;
}

export interface ProxyRateLimiter {
  consume(ip: string, routeKey: string): Promise<RateLimitDecision>;
}

export interface ProxyRateLimitOptions {
  maxRequests?: number | undefined;
  windowMs?: number | undefined;
  now?: (() => number) | undefined;
}

export class InMemoryProxyRateLimiter implements ProxyRateLimiter {
  private readonly maxRequests: number;
  private readonly windowMs: number;
  private readonly nowFn: () => number;
  private readonly buckets = new Map<string, { count: number; resetAt: number }>();

  constructor(opts: ProxyRateLimitOptions = {}) {
    this.maxRequests = opts.maxRequests ?? 120;
    this.windowMs = opts.windowMs ?? 60_000;
    this.nowFn = opts.now ?? Date.now;
  }

  async consume(ip: string, routeKey: string): Promise<RateLimitDecision> {
    const now = this.nowFn();
    for (const [k, v] of this.buckets.entries()) {
      if (v.resetAt <= now) this.buckets.delete(k);
    }
    const id = hashKey(`${ip}:${routeKey}`);
    let entry = this.buckets.get(id);
    if (!entry || entry.resetAt <= now) {
      entry = { count: 0, resetAt: now + this.windowMs };
      this.buckets.set(id, entry);
    }
    entry.count += 1;
    if (entry.count > this.maxRequests) {
      return {
        allowed: false,
        retryAfterSeconds: Math.max(1, Math.ceil((entry.resetAt - now) / 1000)),
      };
    }
    return { allowed: true, retryAfterSeconds: 0 };
  }
}

export interface ProxyRedisClient {
  incr(key: string): Promise<number>;
  pexpire(key: string, ms: number): Promise<number>;
  pttl(key: string): Promise<number>;
}

export class RedisProxyRateLimiter implements ProxyRateLimiter {
  private readonly redis: ProxyRedisClient;
  private readonly fallback: InMemoryProxyRateLimiter;
  private readonly maxRequests: number;
  private readonly windowMs: number;

  constructor(redis: ProxyRedisClient, opts: ProxyRateLimitOptions = {}) {
    this.redis = redis;
    this.fallback = new InMemoryProxyRateLimiter(opts);
    this.maxRequests = opts.maxRequests ?? 120;
    this.windowMs = opts.windowMs ?? 60_000;
  }

  async consume(ip: string, routeKey: string): Promise<RateLimitDecision> {
    const key = `hearth:proxy-rl:${hashKey(`${ip}:${routeKey}`)}`;
    try {
      const count = await this.redis.incr(key);
      if (count === 1) {
        await this.redis.pexpire(key, this.windowMs);
      }
      if (count > this.maxRequests) {
        const ttlMs = await this.redis.pttl(key);
        return {
          allowed: false,
          retryAfterSeconds: Math.max(1, Math.ceil((ttlMs > 0 ? ttlMs : this.windowMs) / 1000)),
        };
      }
      return { allowed: true, retryAfterSeconds: 0 };
    } catch {
      return this.fallback.consume(ip, routeKey);
    }
  }
}
