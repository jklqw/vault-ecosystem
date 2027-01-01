import { createHash, timingSafeEqual } from "node:crypto";
import type { FastifyReply, FastifyRequest } from "fastify";

export const BLOB_ID_RE = /^[0-9a-f]{64}$/;
export const HEX_PREFIX_RE = /^[0-9a-f]{0,64}$/;
// eslint-disable-next-line no-control-regex
const CONTROL_CHARS_RE = /[\x00-\x1f\x7f]/;
const MAX_OWNER_ID_LENGTH = 128;

/**
 * Constant-time bearer comparison over SHA-256 digests (eliminates length timing leaks).
 * Fail-closed when expected token is unset/empty.
 */
export function verifyBearerDigest(candidate: string, expected: string | undefined): boolean {
  if (!expected || expected.trim().length === 0) {
    return false;
  }
  if (!candidate) {
    return false;
  }
  const a = createHash("sha256").update(candidate, "utf8").digest();
  const b = createHash("sha256").update(expected, "utf8").digest();
  return timingSafeEqual(a, b);
}

export function extractBearerToken(request: FastifyRequest): string {
  const header = request.headers.authorization;
  if (!header || typeof header !== "string") {
    return "";
  }
  const match = /^Bearer\s+(\S+)$/i.exec(header.trim());
  return match?.[1] ?? "";
}

export function requireContractAuth(
  request: FastifyRequest,
  reply: FastifyReply,
  expectedToken: string | undefined,
): boolean {
  const candidate = extractBearerToken(request);
  if (!verifyBearerDigest(candidate, expectedToken)) {
    void reply
      .header("WWW-Authenticate", "Bearer")
      .status(401)
      .send({ code: "unauthorized", message: "Service authentication failed" });
    return false;
  }
  return true;
}

export function validateStrataOwner(raw: unknown): string | null {
  if (typeof raw !== "string" || raw.trim().length === 0) {
    return null;
  }
  if (raw.length > MAX_OWNER_ID_LENGTH) {
    return null;
  }
  if (CONTROL_CHARS_RE.test(raw)) {
    return null;
  }
  if (raw.includes("/") || raw.includes("\\") || raw.includes("..") || raw === ".") {
    return null;
  }
  return raw;
}
