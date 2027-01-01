import type { PrismaClient } from "@prisma/client";
import { redactAuditMetadata } from "./redaction.js";

export type AuditAction =
  | "auth.register"
  | "auth.login.success"
  | "auth.login.failure"
  | "auth.logout"
  | "workspace.create"
  | "workspace.delete"
  | "workspace.rename"
  | "sandbox.create"
  | "sandbox.update"
  | "sandbox.delete"
  | "sandbox.evict"
  | "checkpoint.create"
  | "checkpoint.restore"
  | "checkpoint.delete"
  | "ssh_key.created"
  | "ssh_key.deleted"
  | "port.route.created"
  | "port.visibility.changed"
  | "port.route.deleted"
  | "quota.threshold.reached"
  | "quota.soft_block"
  | "abuse.suspect.detected"
  | "abuse.sandbox.suspended"
  | "abuse.incident.resolved";

export async function audit(
  prisma: PrismaClient,
  entry: {
    action: AuditAction | string;
    outcome: "success" | "failure" | "denied";
    userId?: string | null;
    workspaceId?: string | null;
    requestId?: string | null;
    metadata?: Record<string, unknown>;
  },
): Promise<void> {
  try {
    const sanitized = redactAuditMetadata(entry.metadata);
    await prisma.auditEvent.create({
      data: {
        action: entry.action,
        outcome: entry.outcome,
        userId: entry.userId ?? null,
        workspaceId: entry.workspaceId ?? null,
        requestId: entry.requestId ?? null,
        ...(sanitized !== undefined ? { metadataJson: sanitized as object } : {}),
      },
    });
  } catch {
    // Audit must never break the request path.
  }
}
