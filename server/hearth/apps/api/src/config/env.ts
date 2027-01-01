import { z } from "zod";

const EnvSchema = z.object({
  NODE_ENV: z.enum(["development", "test", "production"]).default("development"),
  LOG_LEVEL: z.enum(["fatal", "error", "warn", "info", "debug", "trace"]).default("info"),

  DATABASE_URL: z.string().min(1, "DATABASE_URL is required"),
  REDIS_URL: z.string().min(1, "REDIS_URL is required"),

  API_PORT: z.coerce.number().int().min(1).max(65535).default(3001),
  API_HOST: z.string().default("127.0.0.1"),
  API_PUBLIC_URL: z.string().url().default("http://localhost:3001"),
  WEB_ORIGIN: z.string().default("http://localhost:3000"),
  PREVIEW_DOMAIN: z.string().min(1).default("preview.localhost"),

  SESSION_SECRET: z.string().min(32, "SESSION_SECRET must be at least 32 characters"),
  RUNNER_SHARED_SECRET: z
    .string()
    .min(32, "RUNNER_SHARED_SECRET must be at least 32 characters"),

  WORKSPACE_STORAGE_ROOT: z.string().min(1).default("./.local-data/workspaces"),

  // Optional Strata control-plane engine configuration (H005).
  STRATA_BASE_URL: z.preprocess(
    (v) => (v === "" ? undefined : v),
    z.string().url().optional(),
  ),
  STRATA_SOCKET_PATH: z.preprocess(
    (v) => (v === "" ? undefined : v),
    z.string().min(1).optional(),
  ),
  STRATA_TOKEN_FILE: z.preprocess(
    (v) => (v === "" ? undefined : v),
    z.string().min(1).optional(),
  ),
  STRATA_REQUEST_TIMEOUT_MS: z.coerce.number().int().min(100).max(120_000).default(10_000),

  // Strata <-> Hearth Contract v1.0 & Drive integration (H016-H018).
  STRATA_CONTRACT_TOKEN: z.preprocess(
    (v) => (v === "" ? undefined : v),
    z.string().min(1).optional(),
  ),
  STRATA_HOOK_SECRET: z.preprocess(
    (v) => (v === "" ? undefined : v),
    z.string().min(1).optional(),
  ),
  DRIVE_API_URL: z.preprocess(
    (v) => (v === "" ? undefined : v),
    z.string().url().optional(),
  ),
  DRIVE_SERVICE_TOKEN: z.preprocess(
    (v) => (v === "" ? undefined : v),
    z.string().min(1).optional(),
  ),

  // Optional comma-separated user IDs permitted to resolve suspended abuse incidents (H050).
  ADMIN_USER_IDS: z.preprocess(
    (v) => (v === "" ? undefined : v),
    z.string().optional(),
  ),

  // Optional IP/CIDR allowlist & strict rate limits for /api/v1/admin/* (H061).
  ADMIN_ALLOWED_CIDRS: z.preprocess(
    (v) => (v === "" ? undefined : v),
    z.string().optional(),
  ),
  ADMIN_TRUST_PROXY_HEADERS: z.preprocess(
    (v) => (typeof v === "string" ? v.toLowerCase() === "true" || v === "1" : v),
    z.boolean().default(false),
  ),
  ADMIN_MUTATION_RATE_LIMIT_MAX: z.coerce.number().int().min(1).max(1_000).default(20),
  ADMIN_MUTATION_RATE_LIMIT_WINDOW_MS: z.coerce
    .number()
    .int()
    .min(1_000)
    .max(3_600_000)
    .default(60_000),

  // Per-user sliding-window rate limit for Hearth mutation endpoints (H052).
  HEARTH_MUTATION_RATE_LIMIT_MAX: z.coerce.number().int().min(1).max(10_000).default(60),
  HEARTH_MUTATION_RATE_LIMIT_WINDOW_MS: z.coerce
    .number()
    .int()
    .min(1_000)
    .max(3_600_000)
    .default(60_000),

  // Optional bearer token protecting GET /metrics (H053).
  METRICS_TOKEN: z.preprocess(
    (v) => (v === "" ? undefined : v),
    z.string().min(1).optional(),
  ),

  // Optional internal service ops URLs & storage mount paths for admin telemetry (H059).
  SYNC_WORKER_OPS_URL: z.preprocess(
    (v) => (v === "" ? undefined : v),
    z.string().url().optional(),
  ),
  SSH_GATEWAY_OPS_URL: z.preprocess(
    (v) => (v === "" ? undefined : v),
    z.string().url().optional(),
  ),
  PORT_PROXY_OPS_URL: z.preprocess(
    (v) => (v === "" ? undefined : v),
    z.string().url().optional(),
  ),
  TELEMETRY_STORAGE_PATHS: z.preprocess(
    (v) => (v === "" ? undefined : v),
    z.string().optional(),
  ),
});

export type AppEnv = z.infer<typeof EnvSchema> & { isProduction: boolean };

const PLACEHOLDER_MARKERS = ["change-me", "changeme", "secret", "password"];

export function loadEnv(source: NodeJS.ProcessEnv = process.env): AppEnv {
  const parsed = EnvSchema.safeParse(source);
  if (!parsed.success) {
    const issues = parsed.error.issues
      .map((i) => `  - ${i.path.join(".")}: ${i.message}`)
      .join("\n");
    throw new Error(`Invalid environment configuration:\n${issues}`);
  }
  const env = parsed.data;

  if (env.NODE_ENV === "production") {
    for (const key of ["SESSION_SECRET", "RUNNER_SHARED_SECRET"] as const) {
      const value = env[key].toLowerCase();
      if (PLACEHOLDER_MARKERS.some((m) => value.includes(m))) {
        throw new Error(
          `Refusing to start in production: ${key} appears to be a placeholder secret.`,
        );
      }
    }
  }

  return { ...env, isProduction: env.NODE_ENV === "production" };
}
