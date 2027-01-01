import { isIP } from "node:net";
import type { FastifyInstance, FastifyRequest } from "fastify";
import { AppError } from "../lib/errors.js";
import { isAdminUserId } from "../services/abuse-policy.js";
import { audit } from "../services/audit.js";
import { requireAuth } from "./auth.js";

export type AdminUserRole = "USER" | "ADMIN" | "OWNER";

export function isAdminRole(role?: string | null): boolean {
  return role === "ADMIN" || role === "OWNER";
}

export function isOwnerRole(role?: string | null): boolean {
  return role === "OWNER";
}

export function hasAdminAccess(
  user: { id: string; role?: string | null },
  adminUserIdsEnv?: string,
): boolean {
  return isAdminRole(user.role) || isAdminUserId(user.id, adminUserIdsEnv);
}

export function parseAdminAllowedCidrs(raw?: string): string[] {
  if (!raw) return [];
  return raw
    .split(",")
    .map((s) => s.trim())
    .filter((s) => s.length > 0);
}

function normalizeIpForMatch(rawIp: string): string {
  const trimmed = rawIp.trim();
  const v4Mapped = /^::ffff:(\d+\.\d+\.\d+\.\d+)$/i.exec(trimmed);
  if (v4Mapped && v4Mapped[1]) {
    return v4Mapped[1];
  }
  return trimmed;
}

function ipv4ToBigInt(ip: string): bigint | null {
  const parts = ip.split(".");
  if (parts.length !== 4) return null;
  let value = 0n;
  for (const part of parts) {
    if (!/^\d{1,3}$/.test(part)) return null;
    const n = Number(part);
    if (n < 0 || n > 255) return null;
    value = (value << 8n) + BigInt(n);
  }
  return value;
}

function expandIpv6Groups(ip: string): number[] | null {
  const halves = ip.split("::");
  if (halves.length > 2) return null;
  const left = halves[0] ? halves[0].split(":").filter(Boolean) : [];
  const right = halves.length === 2 && halves[1] ? halves[1].split(":").filter(Boolean) : [];
  const missing = 8 - (left.length + right.length);
  if (halves.length === 1 && missing !== 0) return null;
  if (halves.length === 2 && missing < 0) return null;
  const groups = [...left, ...Array<string>(halves.length === 2 ? missing : 0).fill("0"), ...right];
  if (groups.length !== 8) return null;
  const nums: number[] = [];
  for (const g of groups) {
    if (!/^[0-9a-fA-F]{1,4}$/.test(g)) return null;
    nums.push(parseInt(g, 16));
  }
  return nums;
}

function ipv6ToBigInt(ip: string): bigint | null {
  const groups = expandIpv6Groups(ip);
  if (!groups) return null;
  let value = 0n;
  for (const g of groups) {
    value = (value << 16n) + BigInt(g);
  }
  return value;
}

function ipToBigIntWithVersion(ip: string): { version: 4 | 6; value: bigint } | null {
  const normalized = normalizeIpForMatch(ip);
  const version = isIP(normalized);
  if (version === 4) {
    const v = ipv4ToBigInt(normalized);
    return v !== null ? { version: 4, value: v } : null;
  }
  if (version === 6) {
    const v = ipv6ToBigInt(normalized);
    return v !== null ? { version: 6, value: v } : null;
  }
  return null;
}

/**
 * Checks whether clientIp matches any entry in cidrs (exact IPv4/IPv6 or CIDR).
 * Returns true when cidrs is empty (allowlist disabled).
 * Fails closed (returns false) on invalid IP or malformed CIDR entries.
 */
export function isIpAllowedByCidrs(clientIp: string, cidrs: readonly string[]): boolean {
  if (cidrs.length === 0) return true;
  const parsedClient = ipToBigIntWithVersion(clientIp);
  if (!parsedClient) return false;

  for (const entry of cidrs) {
    const slash = entry.indexOf("/");
    const addrRaw = slash >= 0 ? entry.slice(0, slash) : entry;
    const prefixRaw = slash >= 0 ? entry.slice(slash + 1) : undefined;
    const parsedNet = ipToBigIntWithVersion(addrRaw);
    if (!parsedNet || parsedNet.version !== parsedClient.version) continue;

    const bits = parsedNet.version === 4 ? 32 : 128;
    const prefixLen = prefixRaw === undefined ? bits : Number(prefixRaw);
    if (!Number.isInteger(prefixLen) || prefixLen < 0 || prefixLen > bits) continue;

    if (prefixLen === 0) return true;
    const shift = BigInt(bits - prefixLen);
    if ((parsedClient.value >> shift) === (parsedNet.value >> shift)) {
      return true;
    }
  }
  return false;
}

export function resolveAdminClientIp(
  request: FastifyRequest,
  trustProxyHeaders: boolean,
): string {
  if (trustProxyHeaders) {
    const xff = request.headers["x-forwarded-for"];
    const xffStr = Array.isArray(xff) ? xff[0] : xff;
    if (xffStr) {
      const first = xffStr.split(",")[0]?.trim();
      if (first) return first;
    }
    const xReal = request.headers["x-real-ip"];
    const xRealStr = Array.isArray(xReal) ? xReal[0] : xReal;
    if (xRealStr?.trim()) return xRealStr.trim();
  }
  return request.ip ?? "";
}

function isAdminPath(urlPath: string): boolean {
  const qIdx = urlPath.indexOf("?");
  const pathname = qIdx >= 0 ? urlPath.slice(0, qIdx) : urlPath;
  return pathname === "/api/v1/admin" || pathname.startsWith("/api/v1/admin/");
}

async function enforceAdminIpAllowlist(request: FastifyRequest): Promise<void> {
  const cidrs = parseAdminAllowedCidrs(request.server.env.ADMIN_ALLOWED_CIDRS);
  if (cidrs.length === 0) return;
  const clientIp = resolveAdminClientIp(
    request,
    Boolean(request.server.env.ADMIN_TRUST_PROXY_HEADERS),
  );
  if (!isIpAllowedByCidrs(clientIp, cidrs)) {
    await audit(request.server.prisma, {
      action: "admin.ip.denied",
      outcome: "denied",
      userId: request.user?.id ?? null,
      requestId: request.id,
      metadata: {
        method: request.method,
        path: request.url.split("?")[0],
        clientIp: clientIp || "unknown",
      },
    }).catch(() => {});
    throw AppError.forbidden("ADMIN_IP_FORBIDDEN", "Client IP is not permitted for admin access");
  }
}

/**
 * Fail-closed RBAC guard allowing ADMIN or OWNER users (or explicit ADMIN_USER_IDS).
 * Always enforces IP allowlist (when configured), authentication (401), and audit logging (403).
 */
export async function requireAdmin(request: FastifyRequest): Promise<void> {
  await requireAuth(request);
  await enforceAdminIpAllowlist(request);
  const user = request.user!;

  if (!hasAdminAccess(user, request.server.env.ADMIN_USER_IDS)) {
    await audit(request.server.prisma, {
      action: "admin.access.denied",
      outcome: "denied",
      userId: user.id,
      requestId: request.id,
      metadata: {
        method: request.method,
        path: request.url.split("?")[0],
        role: user.role ?? "USER",
        required: "ADMIN",
      },
    }).catch(() => {});
    throw AppError.forbidden("ADMIN_REQUIRED", "Administrator privileges required");
  }
}

/**
 * Fail-closed RBAC guard allowing strictly OWNER users.
 */
export async function requireOwner(request: FastifyRequest): Promise<void> {
  await requireAuth(request);
  await enforceAdminIpAllowlist(request);
  const user = request.user!;

  if (!isOwnerRole(user.role)) {
    await audit(request.server.prisma, {
      action: "admin.access.denied",
      outcome: "denied",
      userId: user.id,
      requestId: request.id,
      metadata: {
        method: request.method,
        path: request.url.split("?")[0],
        role: user.role ?? "USER",
        required: "OWNER",
      },
    }).catch(() => {});
    throw AppError.forbidden("OWNER_REQUIRED", "Owner privileges required");
  }
}

export async function adminAuthPlugin(app: FastifyInstance): Promise<void> {
  app.decorate("requireAdmin", requireAdmin);
  app.decorate("requireOwner", requireOwner);

  // Guarantee non-cacheable headers on every /api/v1/admin/* response,
  // including 401/403/429 error responses.
  app.addHook("onSend", async (request, reply, payload) => {
    if (isAdminPath(request.url)) {
      reply.header("Cache-Control", "no-store");
      reply.header("Pragma", "no-cache");
    }
    return payload;
  });
}

declare module "fastify" {
  interface FastifyInstance {
    requireAdmin: typeof requireAdmin;
    requireOwner: typeof requireOwner;
  }
}
