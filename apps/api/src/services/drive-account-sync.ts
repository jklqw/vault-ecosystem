import type { FastifyBaseLogger } from "fastify";
import type { AppEnv } from "../config/env.js";

/**
 * Best-effort Hearth -> Drive passwordless account sync helper so both apps
 * share one unified identity (email, display name, active status).
 *
 * Security invariants:
 * - Never forwards plaintext passwords to Drive (Phase 2 extra="forbid" contract).
 * - Never logs tokens or authorization headers.
 * - Bounded 3s timeout; never blocks or fails Hearth register/login if Drive is offline.
 */
export async function syncAccountToDrive(
  env: Pick<AppEnv, "DRIVE_API_URL" | "DRIVE_SERVICE_TOKEN">,
  logger: Pick<FastifyBaseLogger, "warn">,
  input: { email: string; displayName: string; isActive?: boolean | undefined },
): Promise<boolean> {
  const baseUrl = env.DRIVE_API_URL?.replace(/\/+$/, "");
  const token = env.DRIVE_SERVICE_TOKEN?.trim();
  if (!baseUrl || !token) {
    return false;
  }

  try {
    const res = await fetch(`${baseUrl}/v1/users/sync`, {
      method: "POST",
      headers: {
        Authorization: `Bearer ${token}`,
        "Content-Type": "application/json",
      },
      body: JSON.stringify({
        email: input.email,
        full_name: input.displayName,
        is_active: input.isActive ?? true,
      }),
      signal: AbortSignal.timeout(3_000),
    });
    if (!res.ok) {
      logger.warn({ status: res.status }, "drive account sync returned non-2xx");
      return false;
    }
    return true;
  } catch {
    logger.warn("drive account sync unreachable");
    return false;
  }
}
