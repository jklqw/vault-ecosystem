import { createHash, createHmac, randomBytes, timingSafeEqual } from "node:crypto";
import type { FastifyInstance } from "fastify";
import { z } from "zod";
import { audit } from "../services/audit.js";
import { hashPassword } from "../services/passwords.js";

const MAX_SYNC_SKEW_SECONDS = 300;
const SIGNATURE_RE = /^sha256=([0-9a-f]{64})$/;

const SyncUserBodySchema = z
  .object({
    event: z.enum(["account.upsert", "created", "updated", "deactivated", "deleted"]).optional(),
    email: z.string().email().max(255),
    displayName: z.string().min(1).max(255),
    isActive: z.boolean().optional(),
    driveUserId: z.string().min(1).max(128).optional(),
  })
  .strict();

export function computeSyncSignature(secret: string, timestamp: string, rawBody: Buffer): string {
  const mac = createHmac("sha256", secret);
  mac.update(timestamp, "utf8");
  mac.update(".", "utf8");
  mac.update(rawBody);
  return `sha256=${mac.digest("hex")}`;
}

export function verifySyncSignature(
  secret: string,
  timestamp: string,
  rawBody: Buffer,
  signatureHeader: string,
): boolean {
  if (!SIGNATURE_RE.test(signatureHeader)) {
    return false;
  }
  const expected = computeSyncSignature(secret, timestamp, rawBody);
  const a = Buffer.from(expected, "utf8");
  const b = Buffer.from(signatureHeader, "utf8");
  return a.length === b.length && timingSafeEqual(a, b);
}

function parseTimestampMs(raw: string): number | null {
  const trimmed = raw.trim();
  if (!trimmed) return null;
  if (/^\d+$/.test(trimmed)) {
    const secs = Number(trimmed);
    return Number.isSafeInteger(secs) ? secs * 1000 : null;
  }
  const parsed = Date.parse(trimmed);
  return Number.isFinite(parsed) ? parsed : null;
}

function verifyServiceToken(authHeader: string | undefined, expected: string | undefined): boolean {
  if (!expected || !expected.trim()) return false;
  if (!authHeader || !authHeader.startsWith("Bearer ")) return false;
  const candidate = authHeader.slice("Bearer ".length).trim();
  if (!candidate) return false;
  const a = createHash("sha256").update(candidate, "utf8").digest();
  const b = createHash("sha256").update(expected, "utf8").digest();
  return timingSafeEqual(a, b);
}

/**
 * Internal service-authenticated passwordless user sync endpoint (Drive -> Hearth).
 *
 * Security invariants:
 * - Fail-closed when DRIVE_SERVICE_TOKEN is unset.
 * - Verifies Bearer token + X-Sync-Timestamp (±300s skew) + X-Sync-Signature
 *   (`sha256=<HMAC-SHA256(token, "${ts}.${rawBody}")>`) over exact raw wire bytes.
 * - Rejects password fields via strict Zod schema; newly provisioned accounts
 *   receive a random 48-byte unusable Argon2id hash.
 */
export async function internalUsersRoutes(app: FastifyInstance): Promise<void> {
  // Preserve exact raw wire bytes for HMAC verification inside this plugin scope.
  app.addContentTypeParser("application/json", { parseAs: "buffer" }, (_req, body, done) => {
    done(null, body);
  });

  app.post("/internal/users/sync", async (request, reply) => {
    const secret = app.env.DRIVE_SERVICE_TOKEN?.trim();
    const authHeader =
      typeof request.headers.authorization === "string"
        ? request.headers.authorization
        : undefined;
    if (!secret || !verifyServiceToken(authHeader, secret)) {
      return reply.status(401).send({
        error: {
          code: "UNAUTHORIZED",
          message: "Service authentication failed",
          requestId: request.id,
        },
      });
    }

    const tsHeader = request.headers["x-sync-timestamp"];
    const sigHeader = request.headers["x-sync-signature"];
    if (typeof tsHeader !== "string" || typeof sigHeader !== "string") {
      return reply.status(401).send({
        error: {
          code: "UNAUTHORIZED",
          message: "Missing sync signature headers",
          requestId: request.id,
        },
      });
    }

    const tsMs = parseTimestampMs(tsHeader);
    if (tsMs === null || Math.abs(Date.now() - tsMs) > MAX_SYNC_SKEW_SECONDS * 1000) {
      return reply.status(401).send({
        error: {
          code: "UNAUTHORIZED",
          message: "Sync timestamp outside allowed skew window",
          requestId: request.id,
        },
      });
    }

    const rawBody = Buffer.isBuffer(request.body)
      ? request.body
      : Buffer.from(typeof request.body === "string" ? request.body : "", "utf8");

    if (!verifySyncSignature(secret, tsHeader, rawBody, sigHeader)) {
      return reply.status(401).send({
        error: {
          code: "UNAUTHORIZED",
          message: "Sync signature verification failed",
          requestId: request.id,
        },
      });
    }

    let json: unknown;
    try {
      json = JSON.parse(rawBody.toString("utf8"));
    } catch {
      return reply.status(400).send({
        error: {
          code: "INVALID_JSON",
          message: "Malformed JSON body",
          requestId: request.id,
        },
      });
    }

    const parsed = SyncUserBodySchema.safeParse(json);
    if (!parsed.success) {
      return reply.status(400).send({
        error: {
          code: "VALIDATION_ERROR",
          message: "Invalid sync user payload",
          requestId: request.id,
          details: parsed.error.issues.map((i) => ({ path: i.path.join("."), message: i.message })),
        },
      });
    }
    const body = parsed.data;
    const emailNorm = body.email.toLowerCase();
    const shouldDisable =
      body.isActive === false || body.event === "deactivated" || body.event === "deleted";
    const existing = await app.prisma.user.findUnique({ where: { emailNorm } });

    if (existing) {
      const updated = await app.prisma.user.update({
        where: { id: existing.id },
        data: {
          displayName: body.displayName.trim() || existing.displayName,
          ...(body.isActive !== undefined || shouldDisable
            ? { status: shouldDisable ? "DISABLED" : "ACTIVE" }
            : {}),
        },
      });
      await audit(app.prisma, {
        action: "auth.user.synced",
        outcome: "success",
        userId: updated.id,
        requestId: request.id,
        metadata: {
          source: "drive",
          created: false,
          ...(body.event ? { event: body.event } : {}),
          ...(body.driveUserId ? { driveUserId: body.driveUserId } : {}),
        },
      });
      return reply.status(200).send({
        id: updated.id,
        email: updated.email,
        displayName: updated.displayName,
        status: updated.status.toLowerCase(),
        created: false,
      });
    }

    const unusableHash = await hashPassword(randomBytes(48).toString("base64url"));
    const created = await app.prisma.user.create({
      data: {
        email: body.email,
        emailNorm,
        passwordHash: unusableHash,
        displayName: body.displayName.trim() || body.email.split("@")[0] || "User",
        status: shouldDisable ? "DISABLED" : "ACTIVE",
      },
    });

    const startPlan = await app.prisma.plan.findUnique({ where: { slug: "start" } });
    if (startPlan) {
      await app.prisma.userEntitlement.upsert({
        where: { userId: created.id },
        update: {},
        create: { userId: created.id, planId: startPlan.id, quotaState: "ok" },
      });
    }

    await audit(app.prisma, {
      action: "auth.user.synced",
      outcome: "success",
      userId: created.id,
      requestId: request.id,
      metadata: {
        source: "drive",
        created: true,
        ...(body.event ? { event: body.event } : {}),
        ...(body.driveUserId ? { driveUserId: body.driveUserId } : {}),
      },
    });

    return reply.status(201).send({
      id: created.id,
      email: created.email,
      displayName: created.displayName,
      status: created.status.toLowerCase(),
      created: true,
    });
  });
}
