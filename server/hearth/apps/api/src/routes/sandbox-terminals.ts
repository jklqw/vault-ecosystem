import { randomBytes } from "node:crypto";
import type { FastifyInstance } from "fastify";
import WebSocket from "ws";
import {
  CreateTerminalRequestSchema,
  TerminalClientMessageSchema,
} from "@ide/contracts";
import { AppError } from "../lib/errors.js";
import { audit } from "../services/audit.js";
import { lookupSession, SESSION_COOKIE } from "../services/sessions.js";
import { RedisWakeLock, ensureSandboxRunning } from "../services/wake-orchestrator.js";
import { loadUserEntitlement } from "./sandboxes.js";

const TICKET_TTL_S = 30;
const TICKET_PREFIX = "hearth:sbx-term-ticket:";
const MAX_WS_BUFFER_BYTES = 512 * 1024;
const WS_OPEN = 1;

const CONSUME_TICKET_LUA = `
local v = redis.call("GET", KEYS[1])
if v then
  redis.call("DEL", KEYS[1])
end
return v
`;

interface TerminalTicketPayload {
  terminalId: string;
  sandboxId: string;
  strataSandboxId: string;
  userId: string;
  username: string;
  cols: number;
  rows: number;
}

interface StrataServerFrame {
  type?: unknown;
  data?: unknown;
  exit_code?: unknown;
  code?: unknown;
  message?: unknown;
}

function safeClose(ws: { readyState: number; close(code?: number, reason?: string): void }, code: number, reason: string): void {
  if (ws.readyState === WS_OPEN || ws.readyState === 0) {
    try {
      ws.close(code, reason);
    } catch {
      // Ignore already-closed socket errors.
    }
  }
}

export async function sandboxTerminalRoutes(app: FastifyInstance): Promise<void> {
  const authed = { preHandler: app.requireAuth };

  app.post("/api/v1/sandboxes/:id/terminals", authed, async (request, reply) => {
    if (!app.strata) {
      throw new AppError(503, "strata_unconfigured", "Sandbox engine is not configured");
    }
    const { id } = request.params as { id: string };
    const body = CreateTerminalRequestSchema.parse(request.body ?? {});
    const userId = request.user!.id;

    // Wake-on-use ensures the sandbox is running (and verifies ownership + maxRunning plan limit).
    const wake = await ensureSandboxRunning(
      {
        prisma: app.prisma,
        strata: app.strata,
        lock: new RedisWakeLock(app.redis),
        loadEntitlement: (uid) => loadUserEntitlement(app, uid),
        requestId: request.id,
        onWakeMetric: (outcome, durationSeconds) =>
          app.metrics.recordSandboxWake(outcome, durationSeconds),
      },
      { userId, sandboxId: id },
    );

    const terminalId = `sbxterm_${randomBytes(12).toString("base64url")}`;
    const ticket = randomBytes(24).toString("base64url");
    const payload: TerminalTicketPayload = {
      terminalId,
      sandboxId: wake.record.id,
      strataSandboxId: wake.record.strataSandboxId,
      userId,
      username: wake.record.username,
      cols: body.cols,
      rows: body.rows,
    };

    await app.redis.set(
      `${TICKET_PREFIX}${ticket}`,
      JSON.stringify(payload),
      "EX",
      TICKET_TTL_S,
    );

    await audit(app.prisma, {
      userId,
      action: "sandbox.terminal_ticket_issued",
      outcome: "success",
      requestId: request.id,
      metadata: {
        sandboxId: wake.record.id,
        terminalId,
        wakeRole: wake.role,
      },
    });

    return reply.status(201).send({
      terminalId,
      ticket,
      expiresInSeconds: TICKET_TTL_S,
      sandboxState: wake.record.state,
    });
  });

  app.get(
    "/api/v1/sandboxes/:id/terminals/stream",
    { websocket: true },
    async (socket, request) => {
      // Buffer frames sent immediately after upgrade while async auth/ticket checks run.
      const pendingFrames: string[] = [];
      let closed = false;
      const upstreamState: { socket?: WebSocket } = {};

      const sendUpstream = (payload: string) => {
        if (upstreamState.socket && upstreamState.socket.readyState === WS_OPEN) {
          upstreamState.socket.send(payload);
        } else if (pendingFrames.length < 16) {
          pendingFrames.push(payload);
        }
      };

      const flushPending = () => {
        while (
          pendingFrames.length > 0 &&
          upstreamState.socket &&
          upstreamState.socket.readyState === WS_OPEN
        ) {
          const next = pendingFrames.shift();
          if (next) upstreamState.socket.send(next);
        }
      };

      const cleanup = () => {
        if (closed) return;
        closed = true;
        pendingFrames.length = 0;
        if (
          upstreamState.socket &&
          (upstreamState.socket.readyState === WS_OPEN || upstreamState.socket.readyState === 0)
        ) {
          try {
            upstreamState.socket.close();
          } catch {
            // Ignore cleanup errors.
          }
        }
      };

      socket.on("message", (raw: Buffer | string) => {
        if (closed) return;
        try {
          const frame = TerminalClientMessageSchema.parse(JSON.parse(String(raw)));
          if (frame.type === "input") {
            sendUpstream(
              JSON.stringify({
                type: "data",
                data: Buffer.from(frame.data, "utf8").toString("base64"),
              }),
            );
          } else if (frame.type === "resize") {
            sendUpstream(
              JSON.stringify({
                type: "resize",
                cols: frame.cols,
                rows: frame.rows,
              }),
            );
          } else if (frame.type === "ping") {
            sendUpstream(JSON.stringify({ type: "ping" }));
          }
        } catch {
          // Ignore malformed or out-of-bounds client frames.
        }
      });

      socket.on("close", () => {
        cleanup();
      });

      socket.on("error", () => {
        cleanup();
      });

      const { id } = request.params as { id: string };
      const url = new URL(request.url, "http://127.0.0.1");
      const ticketToken = url.searchParams.get("ticket") ?? "";

      if (!ticketToken || ticketToken.length > 128) {
        cleanup();
        safeClose(socket, 4401, "invalid ticket");
        return;
      }

      // Require authenticated session cookie in addition to the single-use ticket.
      const sessionToken = request.cookies[SESSION_COOKIE];
      if (!sessionToken) {
        cleanup();
        safeClose(socket, 4401, "unauthenticated");
        return;
      }
      const sessionCtx = await lookupSession(app.prisma, sessionToken);
      if (!sessionCtx) {
        cleanup();
        safeClose(socket, 4401, "invalid session");
        return;
      }

      // Atomically consume ticket (single-use; GET+DEL via Lua).
      const rawTicket = (await app.redis.eval(
        CONSUME_TICKET_LUA,
        1,
        `${TICKET_PREFIX}${ticketToken}`,
      )) as string | null;
      if (!rawTicket) {
        cleanup();
        safeClose(socket, 4401, "invalid or used ticket");
        return;
      }

      let ticket: TerminalTicketPayload;
      try {
        ticket = JSON.parse(rawTicket) as TerminalTicketPayload;
      } catch {
        cleanup();
        safeClose(socket, 4401, "invalid ticket");
        return;
      }

      if (ticket.sandboxId !== id || ticket.userId !== sessionCtx.user.id) {
        cleanup();
        safeClose(socket, 4403, "forbidden");
        return;
      }

      const record = await app.prisma.sandboxRecord.findFirst({
        where: { id, ownerId: sessionCtx.user.id, deletedAt: null },
      });
      if (!record) {
        cleanup();
        safeClose(socket, 4404, "sandbox not found");
        return;
      }

      if (!app.strata) {
        cleanup();
        safeClose(socket, 4503, "strata unconfigured");
        return;
      }

      if (closed) return;

      const upstreamUrl = app.strata.terminalConnectURL(record.strataSandboxId, {
        cols: ticket.cols,
        rows: ticket.rows,
        user: ticket.username,
        term: "xterm-256color",
      });

      const upstream = new WebSocket(upstreamUrl, {
        headers: app.strata.getTerminalAuthHeaders(),
        handshakeTimeout: 10_000,
      });
      upstreamState.socket = upstream;

      const touchActivity = () => {
        void app.prisma.sandboxRecord
          .update({
            where: { id: record.id },
            data: { lastActivityAt: new Date() },
          })
          .catch(() => {});
      };

      upstream.on("open", flushPending);

      upstream.on("message", (raw: Buffer | string) => {
        if (closed || socket.bufferedAmount > MAX_WS_BUFFER_BYTES) return;
        try {
          const msg = JSON.parse(String(raw)) as StrataServerFrame;
          if (msg.type === "data" && typeof msg.data === "string") {
            const utf8 = Buffer.from(msg.data, "base64").toString("utf8");
            socket.send(JSON.stringify({ type: "data", data: utf8 }));
          } else if (msg.type === "pong") {
            socket.send(JSON.stringify({ type: "pong" }));
          } else if (msg.type === "exit") {
            const exitCode = typeof msg.exit_code === "number" ? msg.exit_code : null;
            socket.send(JSON.stringify({ type: "exit", exitCode }));
            safeClose(socket, 1000, "pty exited");
            cleanup();
          } else if (msg.type === "error") {
            socket.send(
              JSON.stringify({
                type: "error",
                code: typeof msg.code === "string" ? msg.code : "pty_error",
                message: typeof msg.message === "string" ? msg.message : "Terminal error",
              }),
            );
          }
        } catch {
          // Ignore malformed upstream frames.
        }
      });

      upstream.on("close", () => {
        if (!closed) {
          safeClose(socket, 1000, "upstream closed");
          closed = true;
        }
        touchActivity();
      });

      upstream.on("error", () => {
        if (!closed) {
          try {
            socket.send(
              JSON.stringify({
                type: "error",
                code: "upstream_error",
                message: "Sandbox terminal connection failed",
              }),
            );
          } catch {
            // Ignore send failure on broken client socket.
          }
          safeClose(socket, 1011, "upstream error");
          closed = true;
        }
      });

      socket.on("close", touchActivity);
    },
  );
}
