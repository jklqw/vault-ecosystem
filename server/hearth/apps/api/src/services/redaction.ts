export const REDACT_CENSOR = "[REDACTED]" as const;

/**
 * Canonical Pino redaction paths enforced across Hearth services.
 * Covers HTTP headers, request/response bodies, and nested secret/key material.
 */
export const REDACT_PATHS: readonly string[] = [
  "req.headers.authorization",
  'req.headers["x-csrf-token"]',
  'req.headers["x-strata-signature"]',
  'req.headers["x-strata-contract-token"]',
  "req.headers.cookie",
  'res.headers["set-cookie"]',
  "headers.authorization",
  "headers.cookie",
  'headers["set-cookie"]',
  'headers["x-csrf-token"]',
  'headers["x-strata-signature"]',
  "*.authorization",
  "*.cookie",
  '*.["set-cookie"]',
  '*.["x-csrf-token"]',
  '*.["x-strata-signature"]',
  "*.password",
  "*.passwordHash",
  "*.token",
  "*.sessionToken",
  "*.bearerToken",
  "*.driveServiceToken",
  "*.strataContractToken",
  "*.secret",
  "*.hookSecret",
  "*.privateKey",
  "*.private_key",
  "*.derivedKey",
  "*.masterKey",
  "*.master_key",
  "*.key",
  "authorization",
  "cookie",
  "password",
  "passwordHash",
  "token",
  "secret",
  "privateKey",
  "private_key",
  "derivedKey",
  "masterKey",
  "master_key",
  "key",
  "req.body.password",
  "req.body.token",
  "req.body.secret",
  "req.body.privateKey",
  "req.body.private_key",
  "req.body.key",
];

const SENSITIVE_KEY_NAMES = new Set([
  "authorization",
  "cookie",
  "set-cookie",
  "x-csrf-token",
  "x-strata-signature",
  "x-strata-contract-token",
  "password",
  "passwordhash",
  "password_hash",
  "token",
  "sessiontoken",
  "session_token",
  "bearertoken",
  "bearer_token",
  "driveservicetoken",
  "drive_service_token",
  "stratacontracttoken",
  "strata_contract_token",
  "secret",
  "hooksecret",
  "hook_secret",
  "sessionsecret",
  "session_secret",
  "privatekey",
  "private_key",
  "derivedkey",
  "derived_key",
  "masterkey",
  "master_key",
  "apikey",
  "api_key",
  "key",
]);

const BEARER_VALUE_RE = /\bBearer\s+[A-Za-z0-9._~+/=-]{6,}/gi;
const PRIVATE_KEY_BLOCK_RE =
  /-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----[\s\S]*?-----END [A-Z0-9 ]*PRIVATE KEY-----/g;
const COOKIE_TOKEN_RE = /\b(webide_session|webide_csrf)=([^;\s]+)/gi;

export function createPinoRedactConfig(): { paths: string[]; censor: string } {
  return {
    paths: [...REDACT_PATHS],
    censor: REDACT_CENSOR,
  };
}

export function isSensitiveKey(key: string): boolean {
  return SENSITIVE_KEY_NAMES.has(key.toLowerCase());
}

export function redactSensitiveString(value: string): string {
  return value
    .replace(PRIVATE_KEY_BLOCK_RE, REDACT_CENSOR)
    .replace(BEARER_VALUE_RE, `Bearer ${REDACT_CENSOR}`)
    .replace(COOKIE_TOKEN_RE, (_m, name: string) => `${name}=${REDACT_CENSOR}`);
}

export function redactSensitiveValue(value: unknown, seen = new WeakSet<object>()): unknown {
  if (typeof value === "string") {
    return redactSensitiveString(value);
  }
  if (typeof value === "bigint") {
    return value.toString();
  }
  if (value === null || typeof value !== "object") {
    return value;
  }
  if (value instanceof Date) {
    return value.toISOString();
  }
  if (seen.has(value)) {
    return "[Circular]";
  }
  seen.add(value);

  if (Array.isArray(value)) {
    return value.map((item) => redactSensitiveValue(item, seen));
  }

  const out: Record<string, unknown> = {};
  for (const [k, v] of Object.entries(value as Record<string, unknown>)) {
    if (isSensitiveKey(k)) {
      out[k] = REDACT_CENSOR;
    } else {
      out[k] = redactSensitiveValue(v, seen);
    }
  }
  return out;
}

export function redactAuditMetadata(
  metadata: Record<string, unknown> | undefined,
): Record<string, unknown> | undefined {
  if (!metadata) {
    return undefined;
  }
  return JSON.parse(JSON.stringify(redactSensitiveValue(metadata))) as Record<string, unknown>;
}
