import { z } from "zod";

export const TEMPLATE_SLUG_RE = /^[a-z0-9][a-z0-9-]{1,47}$/;
export const TEMPLATE_VERSION_RE = /^[a-z0-9][a-z0-9._-]{0,31}$/;

export const TemplateBuilderAccessModeSchema = z.enum([
  "owner_only",
  "admin_only",
  "users_private",
]);
export type TemplateBuilderAccessMode = z.infer<typeof TemplateBuilderAccessModeSchema>;

export const TemplateVisibilitySchema = z.enum(["PRIVATE", "GLOBAL"]);
export type TemplateVisibility = z.infer<typeof TemplateVisibilitySchema>;

export const TemplateSlugSchema = z
  .string()
  .trim()
  .regex(
    TEMPLATE_SLUG_RE,
    "Template slug must be 2-48 lowercase letters, digits, or hyphens starting with alphanumeric",
  )
  .refine((s) => !s.includes(".."), "Template slug cannot contain '..'");

export const TemplateVersionTagSchema = z
  .string()
  .trim()
  .regex(
    TEMPLATE_VERSION_RE,
    "Version tag must be 1-32 lowercase letters, digits, dots, underscores, or hyphens",
  )
  .refine((s) => !s.includes(".."), "Version tag cannot contain '..'");

export const CreateTemplateSchema = z.object({
  slug: TemplateSlugSchema,
  name: z.string().trim().min(2).max(80),
  description: z.string().trim().max(500).optional(),
  baseOs: z
    .string()
    .trim()
    .min(1)
    .max(64)
    .regex(/^[a-z0-9][a-z0-9._-]{0,62}$/, "Invalid baseOs identifier")
    .default("ubuntu-24.04"),
  visibility: TemplateVisibilitySchema.default("PRIVATE"),
});
export type CreateTemplateInput = z.infer<typeof CreateTemplateSchema>;

export const SafeScrubPathSchema = z
  .string()
  .trim()
  .min(1)
  .max(200)
  .refine((p) => !p.includes("\0") && !p.includes("\\"), "Invalid scrub path characters")
  .refine((p) => !p.split("/").includes(".."), "Scrub path cannot contain '..'");

export const StartBuildSessionSchema = z.object({
  templateId: z.string().trim().min(1).max(100),
  targetVersion: TemplateVersionTagSchema,
  baseImageRef: z
    .string()
    .trim()
    .min(1)
    .max(128)
    .regex(
      /^[a-z0-9][a-z0-9._-]{0,62}(?:[@:][a-z0-9][a-z0-9._-]{0,31})?$/,
      "Invalid baseImageRef format",
    )
    .refine((s) => !s.includes(".."), "baseImageRef cannot contain '..'"),
  ttlMinutes: z.number().int().min(5).max(180).default(60),
});
export type StartBuildSessionInput = z.infer<typeof StartBuildSessionSchema>;

export const SealBuildSessionSchema = z.object({
  changelog: z.string().trim().max(500).optional(),
  scrubPaths: z.array(SafeScrubPathSchema).max(32).optional(),
});
export type SealBuildSessionInput = z.infer<typeof SealBuildSessionSchema>;

export const PublishTemplateVersionSchema = z.object({
  visibility: TemplateVisibilitySchema.optional(),
});
export type PublishTemplateVersionInput = z.infer<typeof PublishTemplateVersionSchema>;
