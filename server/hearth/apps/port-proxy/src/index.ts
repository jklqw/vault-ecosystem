export * from "./security.js";
export * from "./server.js";
export * from "./ops.js";

export const PROXY_LOG_REDACT_PATHS: readonly string[] = [
  "authorization",
  "cookie",
  "set-cookie",
  "x-csrf-token",
  "x-strata-signature",
  "password",
  "token",
  "secret",
  "privateKey",
  "private_key",
  "key",
];

const PROXY_REDACT_KEYS = new Set(PROXY_LOG_REDACT_PATHS.map((k) => k.toLowerCase()));

export function redactProxyLogRecord(record: Record<string, unknown>): Record<string, unknown> {
  const out: Record<string, unknown> = {};
  for (const [k, v] of Object.entries(record)) {
    if (PROXY_REDACT_KEYS.has(k.toLowerCase())) {
      out[k] = "[REDACTED]";
    } else if (typeof v === "string") {
      out[k] = v
        .replace(/-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----[\s\S]*?-----END [A-Z0-9 ]*PRIVATE KEY-----/g, "[REDACTED]")
        .replace(/\bBearer\s+[A-Za-z0-9._~+/=-]{6,}/gi, "Bearer [REDACTED]")
        .replace(/\b(webide_session|webide_csrf)=([^;\s]+)/gi, (_m, n: string) => `${n}=[REDACTED]`);
    } else if (v && typeof v === "object" && !Array.isArray(v)) {
      out[k] = redactProxyLogRecord(v as Record<string, unknown>);
    } else {
      out[k] = v;
    }
  }
  return out;
}

export interface PortProxyConfig {
  host: string;
  port: number;
  apiBaseUrl: string;
  previewDomain: string;
  defaultPublic: false;
}

export interface ServiceHealth {
  service: "@hearth/port-proxy";
  status: "ready" | "not_configured";
  mode: "skeleton";
}

export function loadConfig(env: NodeJS.ProcessEnv = process.env): PortProxyConfig {
  const port = Number(env.PORT_PROXY_PORT ?? "3003");
  if (!Number.isInteger(port) || port < 1 || port > 65535) {
    throw new Error(`Invalid PORT_PROXY_PORT: ${env.PORT_PROXY_PORT ?? ""}`);
  }
  return {
    host: env.PORT_PROXY_HOST ?? "127.0.0.1",
    port,
    apiBaseUrl: env.API_PUBLIC_URL ?? "http://127.0.0.1:3001",
    previewDomain: env.PREVIEW_DOMAIN ?? "preview.localhost",
    defaultPublic: false,
  };
}

export function getHealth(): ServiceHealth {
  return {
    service: "@hearth/port-proxy",
    status: "not_configured",
    mode: "skeleton",
  };
}
