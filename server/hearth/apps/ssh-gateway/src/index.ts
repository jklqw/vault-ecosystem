export * from "./security.js";
export * from "./server.js";
export * from "./ops.js";

export const SSH_LOG_REDACT_PATHS: readonly string[] = [
  "authorization",
  "cookie",
  "x-csrf-token",
  "x-strata-signature",
  "password",
  "token",
  "secret",
  "privateKey",
  "private_key",
  "key",
];

const SSH_REDACT_KEYS = new Set(SSH_LOG_REDACT_PATHS.map((k) => k.toLowerCase()));

export function redactSshLogRecord(record: Record<string, unknown>): Record<string, unknown> {
  const out: Record<string, unknown> = {};
  for (const [k, v] of Object.entries(record)) {
    if (SSH_REDACT_KEYS.has(k.toLowerCase())) {
      out[k] = "[REDACTED]";
    } else if (typeof v === "string") {
      out[k] = v
        .replace(/-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----[\s\S]*?-----END [A-Z0-9 ]*PRIVATE KEY-----/g, "[REDACTED]")
        .replace(/\bBearer\s+[A-Za-z0-9._~+/=-]{6,}/gi, "Bearer [REDACTED]");
    } else if (v && typeof v === "object" && !Array.isArray(v)) {
      out[k] = redactSshLogRecord(v as Record<string, unknown>);
    } else {
      out[k] = v;
    }
  }
  return out;
}

export interface SshGatewayConfig {
  host: string;
  port: number;
  apiBaseUrl: string;
  allowPasswordAuth: false;
  allowPortForwarding: false;
  allowAgentForwarding: false;
  allowX11Forwarding: false;
}

export interface ServiceHealth {
  service: "@hearth/ssh-gateway";
  status: "ready" | "not_configured";
  mode: "skeleton";
}

export function loadConfig(env: NodeJS.ProcessEnv = process.env): SshGatewayConfig {
  const port = Number(env.SSH_GATEWAY_PORT ?? "2222");
  if (!Number.isInteger(port) || port < 1 || port > 65535) {
    throw new Error(`Invalid SSH_GATEWAY_PORT: ${env.SSH_GATEWAY_PORT ?? ""}`);
  }
  return {
    host: env.SSH_GATEWAY_HOST ?? "127.0.0.1",
    port,
    apiBaseUrl: env.API_PUBLIC_URL ?? "http://127.0.0.1:3001",
    allowPasswordAuth: false,
    allowPortForwarding: false,
    allowAgentForwarding: false,
    allowX11Forwarding: false,
  };
}

export function getHealth(): ServiceHealth {
  return {
    service: "@hearth/ssh-gateway",
    status: "not_configured",
    mode: "skeleton",
  };
}
