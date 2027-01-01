import type { PrismaClient } from "@prisma/client";
import type { FastifyBaseLogger } from "fastify";
import { audit } from "./audit.js";
import type { HearthStrataClient } from "./strata-client.js";
import type { StrataEventPublisher } from "./strata-events.js";

export const DEFAULT_ABUSE_REPEAT_THRESHOLD = 3;
export const DEFAULT_ABUSE_WINDOW_MS = 24 * 60 * 60 * 1000;
export const DEFAULT_SEVERE_ABUSE_SIGNALS = [
  "crypto_mining",
  "cryptominer",
  "ddos",
  "botnet",
  "malware",
  "sandbox_escape",
  "fork_bomb_persistent",
] as const;

export interface AbuseSuspectInput {
  ownerId: string;
  strataSandboxId?: string | undefined;
  signal: string;
  evidence: unknown;
  throttled: boolean;
  requestId?: string | null | undefined;
}

export interface AbusePolicyDecision {
  incidentId: string;
  sandboxId: string | null;
  status: "warned" | "suspended";
  suspended: boolean;
  unresolvedCount24h: number;
  stopError?: string | undefined;
}

export interface AbusePolicyHandler {
  handleAbuseSuspect(input: AbuseSuspectInput): Promise<AbusePolicyDecision>;
}

export interface AbusePolicyOptions {
  prisma: PrismaClient;
  strata?: Pick<HearthStrataClient, "stopSandbox" | "pauseSandbox"> | undefined;
  publisher?: StrataEventPublisher | undefined;
  repeatThreshold?: number | undefined;
  windowMs?: number | undefined;
  severeSignals?: Iterable<string> | undefined;
  suspendAction?: "stop" | "pause" | undefined;
  logger?: Pick<FastifyBaseLogger, "debug" | "info" | "warn" | "error"> | undefined;
  nowFn?: (() => number) | undefined;
}

export function isAdminUserId(userId: string, adminUserIdsCsv?: string): boolean {
  if (!adminUserIdsCsv || adminUserIdsCsv.trim().length === 0) {
    return false;
  }
  const admins = adminUserIdsCsv
    .split(",")
    .map((entry) => entry.trim())
    .filter((entry) => entry.length > 0);
  return admins.includes(userId);
}

function normalizeEvidence(evidence: unknown, strataSandboxId?: string): Record<string, unknown> {
  const base: Record<string, unknown> =
    evidence && typeof evidence === "object" && !Array.isArray(evidence)
      ? { ...(evidence as Record<string, unknown>) }
      : evidence !== undefined
        ? { raw: evidence }
        : {};
  if (strataSandboxId !== undefined && base.strataSandboxId === undefined) {
    base.strataSandboxId = strataSandboxId;
  }
  return base;
}

/**
 * Evaluates Strata `abuse.suspect` signals into Hearth abuse policy actions:
 * - Persists `AbuseIncident` (`open`) and emits `abuse.suspect.detected` audit event.
 * - 1st / below-threshold strikes -> `warned` + Redis `user:<id>:abuse` warning.
 * - Repeat strikes (`>= repeatThreshold` unresolved in 24h) or severe signal ->
 *   `suspended`, stops/pauses the offending sandbox via Strata, emits `abuse.sandbox.suspended`.
 */
export function createAbusePolicyHandler(opts: AbusePolicyOptions): AbusePolicyHandler {
  const repeatThreshold = opts.repeatThreshold ?? DEFAULT_ABUSE_REPEAT_THRESHOLD;
  const windowMs = opts.windowMs ?? DEFAULT_ABUSE_WINDOW_MS;
  const suspendAction = opts.suspendAction ?? "stop";
  const nowFn = opts.nowFn ?? Date.now;
  const severeSignals = new Set(
    Array.from(opts.severeSignals ?? DEFAULT_SEVERE_ABUSE_SIGNALS, (s) => s.toLowerCase()),
  );

  return {
    async handleAbuseSuspect(input: AbuseSuspectInput): Promise<AbusePolicyDecision> {
      const nowMs = nowFn();
      const windowStart = new Date(nowMs - windowMs);

      const sandbox = input.strataSandboxId
        ? await opts.prisma.sandboxRecord.findFirst({
            where: {
              strataSandboxId: input.strataSandboxId,
              ownerId: input.ownerId,
              deletedAt: null,
            },
            select: { id: true, strataSandboxId: true },
          })
        : null;

      const evidenceJson = JSON.parse(
        JSON.stringify(normalizeEvidence(input.evidence, input.strataSandboxId)),
      );

      const incident = await opts.prisma.abuseIncident.create({
        data: {
          userId: input.ownerId,
          sandboxId: sandbox?.id ?? null,
          signal: input.signal,
          evidenceJson,
          throttled: input.throttled,
          status: "open",
        },
      });

      await audit(opts.prisma, {
        action: "abuse.suspect.detected",
        outcome: "success",
        userId: input.ownerId,
        requestId: input.requestId ?? null,
        metadata: {
          incidentId: incident.id,
          sandboxId: sandbox?.id ?? null,
          strataSandboxId: input.strataSandboxId ?? null,
          signal: input.signal,
          throttled: input.throttled,
        },
      });

      const unresolvedCount24h = await opts.prisma.abuseIncident.count({
        where: {
          userId: input.ownerId,
          resolvedAt: null,
          status: { in: ["open", "warned", "suspended"] },
          createdAt: { gte: windowStart },
        },
      });

      const isSevere = severeSignals.has(input.signal.toLowerCase());
      const shouldSuspend = isSevere || unresolvedCount24h >= repeatThreshold;

      let stopError: string | undefined;
      if (shouldSuspend) {
        if (input.strataSandboxId && opts.strata) {
          try {
            if (suspendAction === "pause") {
              await opts.strata.pauseSandbox(input.strataSandboxId);
            } else {
              await opts.strata.stopSandbox(input.strataSandboxId);
            }
            if (sandbox) {
              await opts.prisma.sandboxRecord.update({
                where: { id: sandbox.id },
                data: { state: suspendAction === "pause" ? "paused" : "stopped" },
              });
            }
          } catch (err) {
            stopError = err instanceof Error ? err.message : String(err);
            opts.logger?.warn(
              {
                incidentId: incident.id,
                strataSandboxId: input.strataSandboxId,
                suspendAction,
                err: stopError,
              },
              "failed to suspend sandbox after abuse policy decision",
            );
          }
        }

        await opts.prisma.abuseIncident.update({
          where: { id: incident.id },
          data: { status: "suspended" },
        });

        await audit(opts.prisma, {
          action: "abuse.sandbox.suspended",
          outcome: stopError ? "failure" : "success",
          userId: input.ownerId,
          requestId: input.requestId ?? null,
          metadata: {
            incidentId: incident.id,
            sandboxId: sandbox?.id ?? null,
            strataSandboxId: input.strataSandboxId ?? null,
            signal: input.signal,
            reason: isSevere ? "severe_signal" : "repeat_threshold",
            unresolvedCount24h,
            suspendAction,
            ...(stopError ? { error: stopError } : {}),
          },
        });

        if (opts.publisher) {
          const message = JSON.stringify({
            type: "abuse.sandbox.suspended",
            incidentId: incident.id,
            userId: input.ownerId,
            sandboxId: sandbox?.id ?? null,
            strataSandboxId: input.strataSandboxId ?? null,
            signal: input.signal,
            reason: isSevere ? "severe_signal" : "repeat_threshold",
            unresolvedCount24h,
            ts: new Date(nowMs).toISOString(),
          });
          await opts.publisher.publish(`user:${input.ownerId}:abuse`, message);
          if (input.strataSandboxId) {
            await opts.publisher.publish(`sandbox:${input.strataSandboxId}`, message);
          }
        }

        return {
          incidentId: incident.id,
          sandboxId: sandbox?.id ?? null,
          status: "suspended",
          suspended: true,
          unresolvedCount24h,
          ...(stopError ? { stopError } : {}),
        };
      }

      await opts.prisma.abuseIncident.update({
        where: { id: incident.id },
        data: { status: "warned" },
      });

      if (opts.publisher) {
        const message = JSON.stringify({
          type: "abuse.warning",
          incidentId: incident.id,
          userId: input.ownerId,
          sandboxId: sandbox?.id ?? null,
          strataSandboxId: input.strataSandboxId ?? null,
          signal: input.signal,
          unresolvedCount24h,
          repeatThreshold,
          ts: new Date(nowMs).toISOString(),
        });
        await opts.publisher.publish(`user:${input.ownerId}:abuse`, message);
      }

      return {
        incidentId: incident.id,
        sandboxId: sandbox?.id ?? null,
        status: "warned",
        suspended: false,
        unresolvedCount24h,
      };
    },
  };
}
