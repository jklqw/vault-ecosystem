import { z } from "zod";

export const SANDBOX_NAME_RE = /^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$/;
export const SANDBOX_IMAGE_RE = /^[a-z0-9][a-z0-9._-]{0,62}(?:[@:][a-z0-9][a-z0-9._-]{0,31})?$/;

/** All toolchains are unlocked on every plan (AGENTS.hearth.md §4). */
export const TOOLCHAIN_ALLOWLIST = ["go", "node-lts", "python-3.12", "jdk-21", "rust"] as const;
export type ToolchainId = (typeof TOOLCHAIN_ALLOWLIST)[number];

export const RESERVED_LINUX_USERNAMES = new Set([
  "root",
  "admin",
  "daemon",
  "bin",
  "sys",
  "sync",
  "nobody",
  "www-data",
  "sshd",
  "strata",
  "hearth",
]);

export const CreateSandboxSchema = z.object({
  name: z
    .string()
    .trim()
    .toLowerCase()
    .regex(
      SANDBOX_NAME_RE,
      "Sandbox name must be 1-63 chars of lowercase letters, digits, or hyphens",
    ),
  image: z
    .string()
    .trim()
    .min(1)
    .max(128)
    .regex(SANDBOX_IMAGE_RE, "Invalid sandbox image reference")
    .refine((s) => !s.includes(".."), "Sandbox image reference cannot contain '..'")
    .default("ubuntu:24.04"),
  templateVersionId: z.string().trim().min(1).max(100).optional(),
  toolchains: z.array(z.enum(TOOLCHAIN_ALLOWLIST)).max(TOOLCHAIN_ALLOWLIST.length).default([]),
  keepAlive: z.boolean().default(false),
});

export type CreateSandboxInput = z.infer<typeof CreateSandboxSchema>;

export const UpdateSandboxSchema = z.object({
  name: z
    .string()
    .trim()
    .toLowerCase()
    .regex(
      SANDBOX_NAME_RE,
      "Sandbox name must be 1-63 chars of lowercase letters, digits, or hyphens",
    )
    .optional(),
  toolchains: z.array(z.enum(TOOLCHAIN_ALLOWLIST)).max(TOOLCHAIN_ALLOWLIST.length).optional(),
  keepAlive: z.boolean().optional(),
  idleStopSeconds: z.number().int().min(0).max(86_400 * 7).optional(),
});

export type UpdateSandboxInput = z.infer<typeof UpdateSandboxSchema>;

export const SandboxSummarySchema = z.object({
  id: z.string(),
  strataSandboxId: z.string(),
  name: z.string(),
  username: z.string(),
  image: z.string(),
  toolchains: z.array(z.string()),
  state: z.string(),
  keepAlive: z.boolean(),
  driveFolderId: z.string().nullable(),
  lastActivityAt: z.string(),
  createdAt: z.string(),
  updatedAt: z.string(),
});

export type SandboxSummary = z.infer<typeof SandboxSummarySchema>;

/**
 * Derives a safe Linux username for `/home/<username>` parity across sandboxes.
 * Guaranteed to match `^[a-z][a-z0-9_-]{0,31}$` and never be a reserved name.
 */
export function deriveSandboxUsername(source: string): string {
  const localPart = source.includes("@") ? (source.split("@")[0] ?? source) : source;
  const cleaned = localPart
    .trim()
    .toLowerCase()
    .replace(/[^a-z0-9_-]+/g, "-")
    .replace(/^[^a-z]+/, "")
    .replace(/[-_]+$/g, "")
    .slice(0, 32);

  if (!cleaned || RESERVED_LINUX_USERNAMES.has(cleaned)) {
    return "dev";
  }
  return cleaned;
}
