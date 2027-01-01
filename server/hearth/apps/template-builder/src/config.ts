import { TemplateBuilderAccessModeSchema, type TemplateBuilderAccessMode } from "@ide/contracts";
import { z } from "zod";

const TemplateBuilderEnvSchema = z.object({
  NODE_ENV: z.enum(["development", "test", "production"]).default("development"),
  LOG_LEVEL: z.enum(["fatal", "error", "warn", "info", "debug", "trace"]).default("info"),
  DATABASE_URL: z.string().min(1),
  SESSION_SECRET: z.string().min(32),
  WEB_ORIGIN: z.string().default("http://localhost:3000"),
  TEMPLATE_BUILDER_ENABLED: z.preprocess(
    (v) => (typeof v === "string" ? v.toLowerCase() !== "false" && v !== "0" : v),
    z.boolean().default(true),
  ),
  TEMPLATE_BUILDER_ACCESS: TemplateBuilderAccessModeSchema.default("owner_only"),
  TEMPLATE_BUILDER_HOST: z.string().default("127.0.0.1"),
  TEMPLATE_BUILDER_PORT: z.coerce.number().int().min(1).max(65535).default(4100),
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
  MAX_CONCURRENT_BUILDS_PER_USER: z.coerce.number().int().min(1).max(10).default(1),
  MAX_CONCURRENT_BUILDS_GLOBAL: z.coerce.number().int().min(1).max(50).default(3),
  TEMPLATE_BUILDER_DEFAULT_TTL_MINUTES: z.coerce.number().int().min(5).max(180).default(60),
  TEMPLATE_BUILDER_RATE_LIMIT_MAX: z.coerce.number().int().min(1).max(1000).default(20),
  TEMPLATE_BUILDER_RATE_LIMIT_WINDOW_MS: z.coerce.number().int().min(1000).max(3_600_000).default(60_000),
  METRICS_TOKEN: z.preprocess(
    (v) => (v === "" ? undefined : v),
    z.string().min(1).optional(),
  ),
});

export type TemplateBuilderConfig = z.infer<typeof TemplateBuilderEnvSchema> & {
  accessMode: TemplateBuilderAccessMode;
  isProduction: boolean;
};

export function loadTemplateBuilderConfig(
  source: NodeJS.ProcessEnv = process.env,
): TemplateBuilderConfig {
  const parsed = TemplateBuilderEnvSchema.parse(source);
  return {
    ...parsed,
    accessMode: parsed.TEMPLATE_BUILDER_ACCESS,
    isProduction: parsed.NODE_ENV === "production",
  };
}
