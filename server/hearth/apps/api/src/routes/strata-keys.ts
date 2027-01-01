import type { FastifyInstance } from "fastify";
import { z } from "zod";
import { requireContractAuth, validateStrataOwner } from "../services/contract-auth.js";
import {
  DriveKeyDerivationProvider,
  KeyProviderError,
  type KeyDerivationProvider,
} from "../services/key-provider.js";

const DeriveKeyBodySchema = z.object({
  owner_id: z.string().min(1).max(128),
  purpose: z.enum(["owner", "chunk", "manifest"]).default("owner"),
  key_version: z.number().int().min(1).nullable().optional(),
});

export interface StrataKeysRouteOptions {
  contractToken?: string | undefined;
  provider?: KeyDerivationProvider | undefined;
}

/**
 * Strata Contract A.2 KeyProvider HTTP bridge (`POST /v1/keys:derive`).
 * Always returns `Cache-Control: no-store` and never logs key material.
 */
export async function strataKeysRoutes(
  app: FastifyInstance,
  opts: StrataKeysRouteOptions = {},
): Promise<void> {
  const contractToken = opts.contractToken ?? app.env.STRATA_CONTRACT_TOKEN;

  function resolveProvider(): KeyDerivationProvider | null {
    if (opts.provider) return opts.provider;
    if (app.keyProvider) return app.keyProvider;
    const driveUrl = app.env.DRIVE_API_URL;
    const driveToken = app.env.DRIVE_SERVICE_TOKEN;
    if (!driveUrl || !driveToken) return null;
    return new DriveKeyDerivationProvider({ driveApiUrl: driveUrl, driveServiceToken: driveToken });
  }

  app.post("/v1/keys:derive", async (request, reply) => {
    reply.header("Cache-Control", "no-store");
    reply.header("Pragma", "no-cache");

    if (!requireContractAuth(request, reply, contractToken)) return;

    const parsed = DeriveKeyBodySchema.safeParse(request.body);
    if (!parsed.success) {
      return reply.status(400).send({
        code: "invalid_request",
        message: "Invalid key derivation request",
      });
    }

    const ownerId = validateStrataOwner(parsed.data.owner_id);
    if (!ownerId) {
      return reply.status(400).send({
        code: "invalid_owner",
        message: "Invalid owner_id",
      });
    }

    const provider = resolveProvider();
    if (!provider) {
      return reply.status(503).send({
        code: "key_provider_unconfigured",
        message: "Key provider is not configured",
      });
    }

    try {
      const result = await provider.deriveKey({
        ownerId,
        purpose: parsed.data.purpose,
        keyVersion: parsed.data.key_version ?? null,
      });
      return reply.status(200).send(result);
    } catch (err) {
      if (err instanceof KeyProviderError) {
        return reply.status(err.statusCode).send({ code: err.code, message: err.message });
      }
      return reply.status(503).send({
        code: "key_provider_unavailable",
        message: "Key derivation failed",
      });
    }
  });
}
