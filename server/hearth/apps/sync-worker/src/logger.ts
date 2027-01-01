import pino from "pino";

export const REDACT_CENSOR = "[REDACTED]" as const;

export const SYNC_LOG_REDACT_PATHS: readonly string[] = [
  "req.headers.authorization",
  'req.headers["x-csrf-token"]',
  'req.headers["x-strata-signature"]',
  "req.headers.cookie",
  "headers.authorization",
  "headers.cookie",
  'headers["x-csrf-token"]',
  'headers["x-strata-signature"]',
  "*.authorization",
  "*.cookie",
  "*.password",
  "*.token",
  "*.secret",
  "*.privateKey",
  "*.private_key",
  "*.key",
  "authorization",
  "cookie",
  "password",
  "token",
  "secret",
  "privateKey",
  "private_key",
  "key",
];

export function createSyncLogger(opts?: {
  level?: string | undefined;
  destination?: pino.DestinationStream | undefined;
}): pino.Logger {
  const pinoOpts: pino.LoggerOptions = {
    level: opts?.level ?? process.env.LOG_LEVEL ?? "info",
    base: { service: "@hearth/sync-worker" },
    redact: {
      paths: [...SYNC_LOG_REDACT_PATHS],
      censor: REDACT_CENSOR,
    },
  };
  return opts?.destination ? pino(pinoOpts, opts.destination) : pino(pinoOpts);
}
