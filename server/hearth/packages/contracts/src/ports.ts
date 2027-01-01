import { z } from "zod";

export const ALLOWED_PRIVILEGED_PREVIEW_PORTS = new Set([80, 443]);
export const MIN_UNPRIVILEGED_PORT = 1024;
export const MAX_TCP_PORT = 65_535;
export const MAX_DNS_LABEL_LENGTH = 63;

export function isAllowedPreviewPort(port: number): boolean {
  if (!Number.isInteger(port)) return false;
  if (ALLOWED_PRIVILEGED_PREVIEW_PORTS.has(port)) return true;
  return port >= MIN_UNPRIVILEGED_PORT && port <= MAX_TCP_PORT;
}

export const PreviewPortSchema = z
  .number()
  .int()
  .min(1)
  .max(MAX_TCP_PORT)
  .refine(isAllowedPreviewPort, {
    message: "Port must be 80, 443, or an unprivileged port in 1024..65535",
  });

export const CreatePortRouteSchema = z.object({
  port: PreviewPortSchema,
  isPublic: z.boolean().default(false),
});
export type CreatePortRouteRequest = z.infer<typeof CreatePortRouteSchema>;

export const UpdatePortRouteSchema = z.object({
  isPublic: z.boolean(),
});
export type UpdatePortRouteRequest = z.infer<typeof UpdatePortRouteSchema>;

/**
 * Generates a deterministic, DNS-label-safe preview subdomain for a `(sandboxId, port)` pair.
 * Example: `buildPortSubdomain(3000, "cmy30abc1234567890")` -> `"p3000-cmy30abc1234"`.
 */
export function buildPortSubdomain(port: number, sandboxId: string): string {
  const sanitized = sandboxId
    .toLowerCase()
    .replace(/[^a-z0-9]/g, "")
    .slice(0, 16);
  const shortId = sanitized.length > 0 ? sanitized : "sbx";
  return `p${port}-${shortId}`.slice(0, MAX_DNS_LABEL_LENGTH);
}

export function buildPreviewUrl(
  subdomain: string,
  previewBaseDomain: string,
  protocol: "http" | "https" = "https",
): string {
  const cleanDomain = previewBaseDomain.trim().toLowerCase().replace(/^\.+|\.+$/g, "");
  return `${protocol}://${subdomain}.${cleanDomain}`;
}
