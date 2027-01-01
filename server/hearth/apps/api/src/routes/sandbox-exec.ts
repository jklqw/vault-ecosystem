import type { FastifyInstance } from "fastify";
import { z } from "zod";
import { AppError } from "../lib/errors.js";

const MAX_OUTPUT_BYTES = 512 * 1024;

const SandboxExecRequestSchema = z.object({
  cmd: z.array(z.string().min(1).max(4096)).min(1).max(64),
  cwd: z.string().min(1).max(1024).optional(),
  timeoutS: z.number().int().min(1).max(120).default(30),
});

interface StrataExecEvent {
  type?: unknown;
  stream?: unknown;
  data?: unknown;
  text?: unknown;
  exit_code?: unknown;
  exitCode?: unknown;
}

function decodeExecChunk(ev: StrataExecEvent): string {
  if (typeof ev.text === "string") return ev.text;
  if (typeof ev.data === "string") {
    try {
      return Buffer.from(ev.data, "base64").toString("utf8");
    } catch {
      return ev.data;
    }
  }
  return "";
}

export async function sandboxExecRoutes(app: FastifyInstance): Promise<void> {
  const authed = { preHandler: app.requireAuth };

  app.post("/api/v1/sandboxes/:id/exec", authed, async (request) => {
    if (!app.strata) {
      throw new AppError(503, "strata_unconfigured", "Sandbox engine is not configured");
    }
    const { id } = request.params as { id: string };
    const body = SandboxExecRequestSchema.parse(request.body ?? {});
    const record = await app.prisma.sandboxRecord.findFirst({
      where: { id, ownerId: request.user!.id, deletedAt: null },
    });
    if (!record) {
      throw AppError.notFound("SANDBOX_NOT_FOUND", "Sandbox not found");
    }

    const started = Date.now();
    const res = await app.strata.rawFetch(
      `/v1/sandboxes/${encodeURIComponent(record.strataSandboxId)}/exec?format=ndjson`,
      {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          cmd: body.cmd,
          ...(body.cwd ? { cwd: body.cwd } : {}),
          timeout_s: body.timeoutS,
          user: record.username,
        }),
        signal: AbortSignal.timeout((body.timeoutS + 5) * 1000),
      },
    );

    if (res.status === 409) {
      throw AppError.conflict("sandbox_not_running", "Sandbox must be running to execute commands");
    }
    if (!res.ok) {
      throw new AppError(res.status >= 500 ? 502 : res.status, "exec_failed", "Failed to execute command in sandbox");
    }

    const rawText = await res.text();
    let stdout = "";
    let stderr = "";
    let exitCode: number | null = null;
    let truncated = false;

    for (const line of rawText.split(/\r?\n/)) {
      const trimmed = line.trim();
      if (!trimmed) continue;
      try {
        const ev = JSON.parse(trimmed) as StrataExecEvent;
        if (ev.type === "stdout" || ev.stream === "stdout") {
          const chunk = decodeExecChunk(ev);
          if (stdout.length + chunk.length > MAX_OUTPUT_BYTES) {
            stdout += chunk.slice(0, Math.max(0, MAX_OUTPUT_BYTES - stdout.length));
            truncated = true;
          } else {
            stdout += chunk;
          }
        } else if (ev.type === "stderr" || ev.stream === "stderr") {
          const chunk = decodeExecChunk(ev);
          if (stderr.length + chunk.length > MAX_OUTPUT_BYTES) {
            stderr += chunk.slice(0, Math.max(0, MAX_OUTPUT_BYTES - stderr.length));
            truncated = true;
          } else {
            stderr += chunk;
          }
        } else if (ev.type === "exit") {
          if (typeof ev.exit_code === "number") exitCode = ev.exit_code;
          else if (typeof ev.exitCode === "number") exitCode = ev.exitCode;
        }
      } catch {
        // Skip malformed NDJSON frame.
      }
    }

    return {
      sandboxId: record.id,
      stdout,
      stderr,
      exitCode,
      durationMs: Date.now() - started,
      truncated,
    };
  });
}
