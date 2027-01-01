import { z } from "zod";
import { SANDBOX_NAME_RE } from "./sandboxes.js";

export const CreateCheckpointSchema = z.object({
  scope: z.enum(["system", "home", "both"]).default("both"),
  kind: z.enum(["manual", "auto"]).default("manual"),
  label: z.string().trim().min(1).max(120).optional(),
  mode: z.enum(["consistent", "fast"]).default("consistent"),
});

export type CreateCheckpointInput = z.infer<typeof CreateCheckpointSchema>;

export const CloneSandboxSchema = z.object({
  name: z
    .string()
    .trim()
    .toLowerCase()
    .regex(
      SANDBOX_NAME_RE,
      "Sandbox name must be 1-63 chars of lowercase letters, digits, or hyphens",
    ),
  checkpointId: z.string().trim().min(1).max(128).optional(),
});

export type CloneSandboxInput = z.infer<typeof CloneSandboxSchema>;
