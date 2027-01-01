import type { PrismaClient, QuotaAlert } from "@prisma/client";
import { evaluateQuotaLadder, type QuotaState } from "@ide/contracts";
import { audit } from "./audit.js";

export interface QuotaEventPublisher {
  publish(channel: string, message: string): Promise<void>;
}

export interface QuotaReconcileDeps {
  prisma: PrismaClient;
  publisher?: QuotaEventPublisher | undefined;
}

export interface QuotaReconcileResult {
  state: QuotaState;
  pct: number;
  softBlocked: boolean;
  alertCreated: QuotaAlert | null;
  stateChanged: boolean;
}

function thresholdForState(state: QuotaState): 80 | 95 | 100 | null {
  switch (state) {
    case "warn_80":
      return 80;
    case "warn_95":
      return 95;
    case "blocked_100":
      return 100;
    case "ok":
      return null;
  }
}

/**
 * Reconciles a user's quota ladder state (`ok -> warn_80 -> warn_95 -> blocked_100`).
 *
 * ZERO DATA LOSS (R6): At 100%, sets `blocked_100` soft-block (blocking new writes,
 * checkpoints, clones, and sandbox creation). NEVER deletes sandboxes, checkpoints, or files.
 */
export async function reconcileUserQuota(
  deps: QuotaReconcileDeps,
  params: { userId: string; usedBytes: bigint | number; quotaBytes: bigint | number },
): Promise<QuotaReconcileResult> {
  const ladder = evaluateQuotaLadder(params.usedBytes, params.quotaBytes);
  const usedBig = typeof params.usedBytes === "bigint" ? params.usedBytes : BigInt(Math.floor(params.usedBytes));
  const quotaBig = typeof params.quotaBytes === "bigint" ? params.quotaBytes : BigInt(Math.floor(params.quotaBytes));

  const entitlement = await deps.prisma.userEntitlement.findUnique({
    where: { userId: params.userId },
  });
  const previousState = (entitlement?.quotaState ?? "ok") as QuotaState;
  const stateChanged = previousState !== ladder.state;

  if (entitlement && stateChanged) {
    await deps.prisma.userEntitlement.update({
      where: { userId: params.userId },
      data: { quotaState: ladder.state },
    });
  }

  let alertCreated: QuotaAlert | null = null;
  const thresholdPct = thresholdForState(ladder.state);
  if (thresholdPct !== null) {
    const existingUnacked = await deps.prisma.quotaAlert.findFirst({
      where: {
        userId: params.userId,
        thresholdPct,
        acknowledgedAt: null,
      },
    });
    if (!existingUnacked) {
      alertCreated = await deps.prisma.quotaAlert.create({
        data: {
          userId: params.userId,
          thresholdPct,
          usedBytes: usedBig,
          quotaBytes: quotaBig,
        },
      });
      await audit(deps.prisma, {
        action: thresholdPct === 100 ? "quota.soft_block" : "quota.threshold.reached",
        outcome: "success",
        userId: params.userId,
        metadata: {
          alertId: alertCreated.id,
          thresholdPct,
          state: ladder.state,
          previousState,
          usedBytes: Number(usedBig),
          quotaBytes: Number(quotaBig),
          softBlocked: ladder.softBlocked,
        },
      });
    }
  }

  if (deps.publisher && (stateChanged || alertCreated !== null)) {
    await deps.publisher.publish(
      `user:${params.userId}:quota`,
      JSON.stringify({
        type: "quota.ladder_updated",
        userId: params.userId,
        state: ladder.state,
        previousState,
        pct: ladder.pct,
        softBlocked: ladder.softBlocked,
        usedBytes: Number(usedBig),
        quotaBytes: Number(quotaBig),
        alertId: alertCreated?.id ?? null,
        thresholdPct,
      }),
    );
  }

  return {
    state: ladder.state,
    pct: ladder.pct,
    softBlocked: ladder.softBlocked,
    alertCreated,
    stateChanged,
  };
}
