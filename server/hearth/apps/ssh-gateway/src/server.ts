import { createHash, timingSafeEqual } from "node:crypto";
import ssh2, { type ParsedKey, type Server } from "ssh2";
import WebSocket from "ws";
import {
  InMemorySshAuthRateLimiter,
  type SshAuthRateLimiter,
  type SshSecurityAuditEvent,
} from "./security.js";

const { Server: SshServer, utils: sshUtils } = ssh2;

const SEGMENT_RE = /^[a-z0-9][a-z0-9_-]{0,63}$/i;
const ALLOWED_KEY_ALGOS = new Set(["ssh-ed25519", "ssh-rsa"]);
const WS_OPEN = 1;

export interface ParsedSshTarget {
  username?: string | undefined;
  sandboxName: string;
}

/**
 * Parses SSH login username:
 * - `<sandbox-name>`
 * - `<username>.<sandbox-name>`
 * Rejects control chars, slashes, traversal, empty segments, and extra dots.
 */
export function parseSshUsername(raw: string): ParsedSshTarget | null {
  if (typeof raw !== "string") return null;
  const trimmed = raw.trim();
  if (!trimmed || trimmed.length > 130) return null;
  const parts = trimmed.split(".");
  if (parts.length === 1) {
    const sandboxName = parts[0]!;
    return SEGMENT_RE.test(sandboxName) ? { sandboxName } : null;
  }
  if (parts.length === 2) {
    const username = parts[0]!;
    const sandboxName = parts[1]!;
    if (!SEGMENT_RE.test(username) || !SEGMENT_RE.test(sandboxName)) {
      return null;
    }
    return { username, sandboxName };
  }
  return null;
}

export function computeOpenSshFingerprint(wireBytes: Buffer | Uint8Array): string {
  const digest = createHash("sha256").update(wireBytes).digest("base64").replace(/=+$/, "");
  return `SHA256:${digest}`;
}

export function clampTerminalSize(cols: number, rows: number): { cols: number; rows: number } {
  const safeCols = Number.isFinite(cols) ? Math.min(300, Math.max(20, Math.trunc(cols))) : 80;
  const safeRows = Number.isFinite(rows) ? Math.min(120, Math.max(5, Math.trunc(rows))) : 24;
  return { cols: safeCols, rows: safeRows };
}

export interface SshKeyRecord {
  userId: string;
  keyId: string;
  algorithm: "ssh-ed25519" | "ssh-rsa";
  publicKeyOpenSsh: string;
}

export interface ResolvedSandboxTarget {
  sandboxId: string;
  strataSandboxId: string;
  ownerId: string;
  name: string;
  username: string;
}

export interface StrataTerminalEndpoint {
  url: string;
  headers?: Record<string, string> | undefined;
}

export interface SshGatewayDeps {
  hostKeys: Array<string | Buffer>;
  lookupPublicKey(fingerprint: string): Promise<SshKeyRecord | null>;
  touchKeyLastUsed?(keyId: string): Promise<void>;
  resolveSandbox(userId: string, target: ParsedSshTarget): Promise<ResolvedSandboxTarget | null>;
  wakeSandbox(userId: string, sandboxId: string): Promise<ResolvedSandboxTarget>;
  buildStrataTerminalEndpoint(
    strataSandboxId: string,
    opts: { cols: number; rows: number; user: string; term: string },
  ): StrataTerminalEndpoint;
  banner?: string | undefined;
  rateLimiter?: SshAuthRateLimiter | undefined;
  onSecurityEvent?: ((ev: SshSecurityAuditEvent) => void) | undefined;
  onAuthEvent?: ((ev: { outcome: "accepted" | "rejected"; method: string; reason?: string | undefined; ip: string; fingerprint?: string | undefined }) => void) | undefined;
}

interface AuthenticatedSshSession {
  userId: string;
  keyId: string;
  fingerprint: string;
  sandbox: ResolvedSandboxTarget;
}

interface StrataPtyServerFrame {
  type?: unknown;
  data?: unknown;
  exit_code?: unknown;
  message?: unknown;
}

function constantTimeBufferEqual(a: Buffer, b: Buffer): boolean {
  if (a.length !== b.length) return false;
  return timingSafeEqual(a, b);
}

function parseSingleKey(openSsh: string): ParsedKey | null {
  const parsed = sshUtils.parseKey(openSsh);
  if (parsed instanceof Error) return null;
  if (Array.isArray(parsed)) return parsed[0] ?? null;
  return parsed;
}

/**
 * Creates a pubkey-only Hearth SSH gateway server that terminates SSH on the
 * control plane (NO `sshd` inside sandboxes) and bridges authenticated PTY
 * sessions directly to Strata's OpenAPI v1.0.0 WebSocket terminal endpoint
 * after invoking wake-on-use.
 */
export function createSshGatewayServer(deps: SshGatewayDeps): Server {
  const rateLimiter = deps.rateLimiter ?? new InMemorySshAuthRateLimiter();
  const emitSecurity = (
    event: SshSecurityAuditEvent["event"],
    ip: string,
    extra?: { fingerprint?: string | undefined; detail?: string | undefined },
  ) => {
    deps.onSecurityEvent?.({
      event,
      ip,
      ...(extra?.fingerprint ? { fingerprint: extra.fingerprint } : {}),
      ...(extra?.detail ? { detail: extra.detail } : {}),
      ts: new Date().toISOString(),
    });
  };

  return new SshServer(
    {
      hostKeys: deps.hostKeys,
      ident: "SSH-2.0-HearthGateway_0.1",
      ...(deps.banner ? { banner: deps.banner } : {}),
    },
    (client, info) => {
      const clientIp = info.ip || "unknown";
      let authState: AuthenticatedSshSession | undefined;
      let activeUpstream: WebSocket | undefined;

      const closeUpstream = () => {
        if (activeUpstream && (activeUpstream.readyState === WS_OPEN || activeUpstream.readyState === 0)) {
          try {
            activeUpstream.close();
          } catch {
            // Ignore cleanup errors.
          }
        }
        activeUpstream = undefined;
      };

      const failAuth = async (
        ctx: { reject: (methods?: Array<"publickey">) => void },
        method: string,
        reason: string,
        fingerprint?: string,
      ) => {
        deps.onAuthEvent?.({
          outcome: "rejected",
          method,
          reason,
          ip: clientIp,
          ...(fingerprint ? { fingerprint } : {}),
        });
        emitSecurity("auth_rejected", clientIp, {
          fingerprint,
          detail: `${method}:${reason}`,
        });
        const rl = await rateLimiter.recordFailure(clientIp, fingerprint);
        if (rl.blocked) {
          emitSecurity("auth_rate_limited", clientIp, {
            fingerprint,
            detail: `failures=${rl.count}`,
          });
          ctx.reject(["publickey"]);
          client.end();
          return;
        }
        ctx.reject(["publickey"]);
      };

      client.on("authentication", (ctx) => {
        void (async () => {
          const fingerprint =
            ctx.method === "publickey" ? computeOpenSshFingerprint(ctx.key.data) : undefined;

          if (await rateLimiter.isBlocked(clientIp, fingerprint)) {
            emitSecurity("auth_rate_limited", clientIp, {
              fingerprint,
              detail: "blocked_before_auth",
            });
            deps.onAuthEvent?.({
              outcome: "rejected",
              method: ctx.method,
              reason: "rate_limited",
              ip: clientIp,
              ...(fingerprint ? { fingerprint } : {}),
            });
            ctx.reject(["publickey"]);
            client.end();
            return;
          }

          // Hard-disable password, keyboard-interactive, none, hostbased, and any non-publickey method.
          if (ctx.method !== "publickey") {
            await failAuth(ctx, ctx.method, "method_not_allowed");
            return;
          }

          const parsedTarget = parseSshUsername(ctx.username);
          if (!parsedTarget) {
            await failAuth(ctx, "publickey", "invalid_username", fingerprint);
            return;
          }

          if (!ALLOWED_KEY_ALGOS.has(ctx.key.algo)) {
            await failAuth(ctx, "publickey", "algorithm_not_allowed", fingerprint);
            return;
          }

          try {
            const record = await deps.lookupPublicKey(fingerprint!);
            if (!record) {
              await failAuth(ctx, "publickey", "unknown_key", fingerprint);
              return;
            }

            const parsedKey = parseSingleKey(record.publicKeyOpenSsh);
            if (!parsedKey || !ALLOWED_KEY_ALGOS.has(parsedKey.type)) {
              await failAuth(ctx, "publickey", "invalid_stored_key", fingerprint);
              return;
            }

            const storedPub = parsedKey.getPublicSSH();
            if (!constantTimeBufferEqual(storedPub, ctx.key.data)) {
              await failAuth(ctx, "publickey", "key_mismatch", fingerprint);
              return;
            }

            const sandbox = await deps.resolveSandbox(record.userId, parsedTarget);
            if (!sandbox || sandbox.ownerId !== record.userId) {
              await failAuth(ctx, "publickey", "sandbox_not_found", fingerprint);
              return;
            }

            if (!ctx.signature || !ctx.blob) {
              // OpenSSH probe phase: client will follow up with a signed auth request.
              ctx.accept();
              return;
            }

            const verified = parsedKey.verify(ctx.blob, ctx.signature, ctx.hashAlgo);
            if (verified !== true) {
              await failAuth(ctx, "publickey", "invalid_signature", fingerprint);
              return;
            }

            await rateLimiter.recordSuccess(clientIp, fingerprint);
            authState = {
              userId: record.userId,
              keyId: record.keyId,
              fingerprint: fingerprint!,
              sandbox,
            };
            if (deps.touchKeyLastUsed) {
              void deps.touchKeyLastUsed(record.keyId).catch(() => {});
            }
            deps.onAuthEvent?.({
              outcome: "accepted",
              method: "publickey",
              ip: clientIp,
              fingerprint,
            });
            ctx.accept();
          } catch {
            await failAuth(ctx, "publickey", "auth_error", fingerprint);
          }
        })();
      });

      client.on("ready", () => {
        // Hard-disable local TCP forwarding (`direct-tcpip`).
        client.on("tcpip", (_accept, reject) => {
          emitSecurity("forwarding_blocked", clientIp, {
            fingerprint: authState?.fingerprint,
            detail: "direct-tcpip",
          });
          reject();
        });

        // Hard-disable remote TCP forwarding (`tcpip-forward`, `cancel-tcpip-forward`) and other global requests.
        client.on("request", (_accept, reject, name) => {
          emitSecurity("forwarding_blocked", clientIp, {
            fingerprint: authState?.fingerprint,
            detail: name,
          });
          reject?.();
        });

        client.on("session", (accept) => {
          const session = accept();
          let ptySize = { cols: 80, rows: 24 };
          let term = "xterm-256color";
          let upstreamSocket: WebSocket | undefined;

          // Hard-disable X11 forwarding, agent forwarding, subsystems (sftp), and exec bypass.
          session.on("x11", (_accept, reject) => {
            emitSecurity("x11_blocked", clientIp, {
              fingerprint: authState?.fingerprint,
              detail: "x11-req",
            });
            reject?.();
          });

          session.on("auth-agent", (_accept, reject) => {
            emitSecurity("agent_blocked", clientIp, {
              fingerprint: authState?.fingerprint,
              detail: "auth-agent-req@openssh.com",
            });
            reject?.();
          });

          session.on("subsystem", (_accept, reject, info) => {
            emitSecurity("subsystem_blocked", clientIp, {
              fingerprint: authState?.fingerprint,
              detail: info.name,
            });
            reject?.();
          });

          session.on("sftp", (_accept, reject) => {
            emitSecurity("subsystem_blocked", clientIp, {
              fingerprint: authState?.fingerprint,
              detail: "sftp",
            });
            reject?.();
          });

          session.on("exec", (_accept, reject) => {
            emitSecurity("exec_blocked", clientIp, {
              fingerprint: authState?.fingerprint,
              detail: "exec",
            });
            reject?.();
          });

          session.on("pty", (acceptPty, _rejectPty, ptyInfo) => {
            ptySize = clampTerminalSize(ptyInfo.cols, ptyInfo.rows);
            if (ptyInfo.term && typeof ptyInfo.term === "string") {
              term = ptyInfo.term.slice(0, 64);
            }
            acceptPty();
          });

          session.on("window-change", (acceptWin, _rejectWin, winInfo) => {
            ptySize = clampTerminalSize(winInfo.cols, winInfo.rows);
            if (upstreamSocket && upstreamSocket.readyState === WS_OPEN) {
              upstreamSocket.send(
                JSON.stringify({
                  type: "resize",
                  cols: ptySize.cols,
                  rows: ptySize.rows,
                }),
              );
            }
            acceptWin?.();
          });

          session.on("shell", (acceptShell, rejectShell) => {
            if (!authState) {
              rejectShell?.();
              return;
            }
            const currentAuth = authState;
            const stream = acceptShell();
            const pendingInputs: string[] = [];
            let streamClosed = false;

            const cleanupStream = () => {
              if (streamClosed) return;
              streamClosed = true;
              pendingInputs.length = 0;
              closeUpstream();
            };

            stream.on("data", (chunk: Buffer) => {
              if (streamClosed) return;
              const payload = JSON.stringify({
                type: "data",
                data: chunk.toString("base64"),
              });
              if (upstreamSocket && upstreamSocket.readyState === WS_OPEN) {
                upstreamSocket.send(payload);
              } else if (pendingInputs.length < 32) {
                pendingInputs.push(payload);
              }
            });

            stream.on("close", cleanupStream);
            stream.on("error", cleanupStream);

            void (async () => {
              try {
                const awake = await deps.wakeSandbox(currentAuth.userId, currentAuth.sandbox.sandboxId);
                if (streamClosed) return;

                const endpoint = deps.buildStrataTerminalEndpoint(awake.strataSandboxId, {
                  cols: ptySize.cols,
                  rows: ptySize.rows,
                  user: awake.username,
                  term,
                });

                const ws = new WebSocket(endpoint.url, {
                  ...(endpoint.headers ? { headers: endpoint.headers } : {}),
                  handshakeTimeout: 10_000,
                });
                upstreamSocket = ws;
                activeUpstream = ws;

                ws.on("open", () => {
                  while (pendingInputs.length > 0 && ws.readyState === WS_OPEN) {
                    const next = pendingInputs.shift();
                    if (next) ws.send(next);
                  }
                });

                ws.on("message", (raw: Buffer | string) => {
                  if (streamClosed) return;
                  try {
                    const frame = JSON.parse(String(raw)) as StrataPtyServerFrame;
                    if (frame.type === "data" && typeof frame.data === "string") {
                      stream.write(Buffer.from(frame.data, "base64"));
                    } else if (frame.type === "exit") {
                      const code = typeof frame.exit_code === "number" ? frame.exit_code : 0;
                      stream.exit(code);
                      stream.end();
                      cleanupStream();
                    } else if (frame.type === "error" && typeof frame.message === "string") {
                      stream.stderr.write(`${frame.message}\r\n`);
                    }
                  } catch {
                    // Ignore malformed upstream frame.
                  }
                });

                ws.on("close", () => {
                  if (!streamClosed) {
                    stream.end();
                    cleanupStream();
                  }
                });

                ws.on("error", () => {
                  if (!streamClosed) {
                    stream.stderr.write("Sandbox PTY connection error.\r\n");
                    stream.exit(1);
                    stream.end();
                    cleanupStream();
                  }
                });
              } catch {
                if (!streamClosed) {
                  stream.stderr.write("Failed to wake sandbox for SSH session.\r\n");
                  stream.exit(1);
                  stream.end();
                  cleanupStream();
                }
              }
            })();
          });
        });
      });

      client.on("close", closeUpstream);
      client.on("end", closeUpstream);
      client.on("error", closeUpstream);
    },
  );
}
