import { createHash } from "node:crypto";
import type { FastifyInstance } from "fastify";
import {
  CreateSshKeySchema,
  InvalidSshKeyError,
  MAX_SSH_KEYS_PER_USER,
  parseSshPublicKey,
  type SshKeyAlgorithm,
  type SshKeySummary,
} from "@ide/contracts";
import { AppError } from "../lib/errors.js";
import { audit } from "../services/audit.js";

export function computeSshFingerprint(wireBytes: Uint8Array): string {
  const digest = createHash("sha256").update(wireBytes).digest("base64").replace(/=+$/, "");
  return `SHA256:${digest}`;
}

function toSummary(row: {
  id: string;
  name: string;
  algorithm: string;
  fingerprint: string;
  lastUsedAt: Date | null;
  createdAt: Date;
}): SshKeySummary {
  return {
    id: row.id,
    name: row.name,
    algorithm: row.algorithm as SshKeyAlgorithm,
    fingerprint: row.fingerprint,
    lastUsedAt: row.lastUsedAt ? row.lastUsedAt.toISOString() : null,
    createdAt: row.createdAt.toISOString(),
  };
}

export async function sshKeyRoutes(app: FastifyInstance): Promise<void> {
  const authed = { preHandler: app.requireAuth };

  app.get("/api/v1/ssh-keys", authed, async (request) => {
    const rows = await app.prisma.sshPublicKey.findMany({
      where: { userId: request.user!.id },
      orderBy: { createdAt: "desc" },
    });
    return { keys: rows.map(toSummary) };
  });

  app.post("/api/v1/ssh-keys", authed, async (request, reply) => {
    const body = CreateSshKeySchema.parse(request.body ?? {});
    const userId = request.user!.id;

    let parsed;
    try {
      parsed = parseSshPublicKey(body.publicKey);
    } catch (err) {
      if (err instanceof InvalidSshKeyError) {
        throw AppError.badRequest(err.code, err.message);
      }
      throw err;
    }

    const fingerprint = computeSshFingerprint(parsed.wireBytes);

    const existingCount = await app.prisma.sshPublicKey.count({ where: { userId } });
    if (existingCount >= MAX_SSH_KEYS_PER_USER) {
      throw new AppError(
        403,
        "ssh_key_limit_exceeded",
        `Maximum of ${MAX_SSH_KEYS_PER_USER} SSH public keys reached`,
        { maxKeys: MAX_SSH_KEYS_PER_USER },
      );
    }

    const duplicate = await app.prisma.sshPublicKey.findUnique({ where: { fingerprint } });
    if (duplicate) {
      throw AppError.conflict(
        "SSH_KEY_DUPLICATE",
        "An SSH public key with this fingerprint is already registered",
      );
    }

    const created = await app.prisma.sshPublicKey.create({
      data: {
        userId,
        name: body.name,
        algorithm: parsed.algorithm,
        publicKey: parsed.publicKey,
        fingerprint,
      },
    });

    await audit(app.prisma, {
      userId,
      action: "ssh_key.created",
      outcome: "success",
      requestId: request.id,
      metadata: { keyId: created.id, algorithm: created.algorithm, fingerprint },
    });

    return reply.status(201).send({ key: toSummary(created) });
  });

  app.delete("/api/v1/ssh-keys/:id", authed, async (request, reply) => {
    const { id } = request.params as { id: string };
    const userId = request.user!.id;
    const existing = await app.prisma.sshPublicKey.findFirst({
      where: { id, userId },
    });
    if (!existing) {
      throw AppError.notFound("SSH_KEY_NOT_FOUND", "SSH public key not found");
    }

    await app.prisma.sshPublicKey.delete({ where: { id: existing.id } });

    await audit(app.prisma, {
      userId,
      action: "ssh_key.deleted",
      outcome: "success",
      requestId: request.id,
      metadata: { keyId: existing.id, fingerprint: existing.fingerprint },
    });

    return reply.status(204).send();
  });
}
