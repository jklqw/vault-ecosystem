import type { AddressInfo } from "node:net";
import ssh2 from "ssh2";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import {
  InMemorySshAuthRateLimiter,
  RedisSshAuthRateLimiter,
  type RedisRateLimitClient,
  type SshSecurityAuditEvent,
} from "./security.js";
import {
  computeOpenSshFingerprint,
  createSshGatewayServer,
  type SshKeyRecord,
} from "./server.js";

const { Client: SshClient, utils: sshUtils } = ssh2;

function generateEd25519Pair() {
  const pair = sshUtils.generateKeyPairSync("ed25519");
  const parsed = sshUtils.parseKey(pair.public);
  if (parsed instanceof Error || Array.isArray(parsed)) {
    throw new Error("Failed to parse ed25519 public key");
  }
  const wire = parsed.getPublicSSH();
  return {
    privPem: pair.private,
    openSsh: `ssh-ed25519 ${wire.toString("base64")}`,
    fingerprint: computeOpenSshFingerprint(wire),
  };
}

describe("SSH gateway security hardening (H036)", () => {
  const hostKey = generateEd25519Pair();
  const aliceKey = generateEd25519Pair();
  const badKey = generateEd25519Pair();
  const securityEvents: SshSecurityAuditEvent[] = [];
  const rateLimiter = new InMemorySshAuthRateLimiter({
    maxFailuresPerIp: 100,
    maxFailuresPerKey: 100,
  });

  let gatewayPort = 0;
  let gatewayServer: ReturnType<typeof createSshGatewayServer>;

  const keys = new Map<string, SshKeyRecord>([
    [
      aliceKey.fingerprint,
      {
        userId: "user-alice",
        keyId: "key-alice",
        algorithm: "ssh-ed25519",
        publicKeyOpenSsh: aliceKey.openSsh,
      },
    ],
  ]);

  beforeAll(async () => {
    gatewayServer = createSshGatewayServer({
      hostKeys: [hostKey.privPem],
      rateLimiter,
      onSecurityEvent: (ev) => securityEvents.push(ev),
      lookupPublicKey: async (fp) => keys.get(fp) ?? null,
      resolveSandbox: async (userId, target) =>
        userId === "user-alice" && target.sandboxName === "devbox"
          ? {
              sandboxId: "sbx-1",
              strataSandboxId: "st_1",
              ownerId: "user-alice",
              name: "devbox",
              username: "alice",
            }
          : null,
      wakeSandbox: async () => ({
        sandboxId: "sbx-1",
        strataSandboxId: "st_1",
        ownerId: "user-alice",
        name: "devbox",
        username: "alice",
      }),
      buildStrataTerminalEndpoint: () => ({
        url: "ws://127.0.0.1:1/unused",
      }),
    });

    await new Promise<void>((resolve) => {
      gatewayServer.listen(0, "127.0.0.1", () => {
        gatewayPort = (gatewayServer.address() as AddressInfo).port;
        resolve();
      });
    });
  });

  afterAll(async () => {
    await new Promise<void>((resolve) => gatewayServer.close(() => resolve()));
  });

  it("hard-disables password, keyboard-interactive, and none auth without leaking secrets", async () => {
    const secretPassword = "super-secret-never-log-me";

    const pwErr = await new Promise<Error | null>((resolve) => {
      const client = new SshClient();
      client
        .on("ready", () => {
          client.end();
          resolve(null);
        })
        .on("error", resolve)
        .connect({
          host: "127.0.0.1",
          port: gatewayPort,
          username: "alice.devbox",
          password: secretPassword,
          tryKeyboard: true,
        });
    });
    expect(pwErr).toBeInstanceOf(Error);

    const kbdErr = await new Promise<Error | null>((resolve) => {
      const client = new SshClient();
      client
        .on("ready", () => {
          client.end();
          resolve(null);
        })
        .on("error", resolve)
        .connect({
          host: "127.0.0.1",
          port: gatewayPort,
          username: "alice.devbox",
          tryKeyboard: true,
          authHandler: ["keyboard-interactive"],
        });
    });
    expect(kbdErr).toBeInstanceOf(Error);

    const noneErr = await new Promise<Error | null>((resolve) => {
      const client = new SshClient();
      client
        .on("ready", () => {
          client.end();
          resolve(null);
        })
        .on("error", resolve)
        .connect({
          host: "127.0.0.1",
          port: gatewayPort,
          username: "alice.devbox",
          authHandler: ["none"],
        });
    });
    expect(noneErr).toBeInstanceOf(Error);

    // Attempted password must never appear in audit events.
    const serialized = JSON.stringify(securityEvents);
    expect(serialized).not.toContain(secretPassword);
    expect(securityEvents.some((e) => e.detail === "password:method_not_allowed")).toBe(true);
    expect(securityEvents.some((e) => e.detail === "none:method_not_allowed")).toBe(true);
  });

  it("blocks local forwarding, remote forwarding, sftp subsystem, and exec bypass", async () => {
    const client = new SshClient();
    await new Promise<void>((resolve, reject) => {
      client
        .on("ready", resolve)
        .on("error", reject)
        .connect({
          host: "127.0.0.1",
          port: gatewayPort,
          username: "alice.devbox",
          privateKey: aliceKey.privPem,
        });
    });

    try {
      // Local forwarding (direct-tcpip)
      const localErr = await new Promise<Error | undefined>((resolve) => {
        client.forwardOut("127.0.0.1", 12345, "127.0.0.1", 80, (err) => resolve(err));
      });
      expect(localErr).toBeInstanceOf(Error);

      // Remote forwarding (tcpip-forward)
      const remoteErr = await new Promise<Error | undefined>((resolve) => {
        client.forwardIn("0.0.0.0", 9000, (err) => resolve(err));
      });
      expect(remoteErr).toBeInstanceOf(Error);

      // SFTP subsystem
      const sftpErr = await new Promise<Error | undefined>((resolve) => {
        client.sftp((err) => resolve(err));
      });
      expect(sftpErr).toBeInstanceOf(Error);

      // Exec bypass
      const execErr = await new Promise<Error | undefined>((resolve) => {
        client.exec("id", (err) => resolve(err));
      });
      expect(execErr).toBeInstanceOf(Error);

      // X11 forwarding request on session channel
      const x11Err = await new Promise<Error | undefined>((resolve) => {
        client.shell({ cols: 80, rows: 24 }, { x11: true }, (err, stream) => {
          if (err) {
            resolve(err);
            return;
          }
          stream.on("close", () => {});
          stream.end();
          setTimeout(() => resolve(undefined), 100);
        });
      });
      // Either ssh2 rejects shell or our server emitted x11_blocked; verify audit event below.
      void x11Err;

      // Raw SSH agent forwarding request (`auth-agent-req@openssh.com`)
      await new Promise<void>((resolve) => {
        const fakeClient = client as unknown as {
          _protocol?: {
            openssh_authAgent?: (chan: number, wantReply: boolean) => void;
            authAgent?: (chan: number, wantReply: boolean) => void;
          };
        };
        client.shell({ cols: 80, rows: 24 }, (err, stream) => {
          if (err) {
            resolve();
            return;
          }
          const chan = (stream as unknown as { outgoing?: { id?: number } }).outgoing?.id;
          const proto = fakeClient._protocol as unknown as {
            authAgentReq?: (chan: number) => void;
            channelRequest?: (chan: number, name: string, wantReply: boolean) => void;
          };
          if (chan !== undefined && typeof proto?.authAgentReq === "function") {
            proto.authAgentReq(chan);
          } else if (chan !== undefined && typeof proto?.channelRequest === "function") {
            proto.channelRequest(chan, "auth-agent-req@openssh.com", true);
          }
          setTimeout(() => {
            stream.end();
            resolve();
          }, 120);
        });
      });
    } finally {
      client.end();
    }

    await new Promise((r) => setTimeout(r, 100));
    expect(securityEvents.some((e) => e.event === "forwarding_blocked" && e.detail === "direct-tcpip")).toBe(true);
    expect(securityEvents.some((e) => e.event === "forwarding_blocked" && e.detail === "tcpip-forward")).toBe(true);
    expect(securityEvents.some((e) => e.event === "subsystem_blocked" && e.detail === "sftp")).toBe(true);
    expect(securityEvents.some((e) => e.event === "exec_blocked")).toBe(true);
    expect(securityEvents.some((e) => e.event === "x11_blocked")).toBe(true);
    // Also verify agent-forwarding via a direct ssh2 BaseAgent request.
    const agentClient = new SshClient();
    const agentAccepted = await new Promise<boolean>((resolve) => {
      class DummyAgent extends ssh2.BaseAgent {
        override getIdentities(cb: (err?: Error | null, keys?: Buffer[]) => void): void {
          cb(null, []);
        }
        override sign(...args: unknown[]): void {
          const cb = args[args.length - 1];
          if (typeof cb === "function") cb(new Error("no sign"));
        }
      }
      agentClient
        .on("ready", () => {
          agentClient.shell({ cols: 80, rows: 24 }, (err, stream) => {
            if (err) {
              agentClient.end();
              resolve(false);
              return;
            }
            stream.on("close", () => {});
            setTimeout(() => {
              stream.end();
              agentClient.end();
              resolve(true);
            }, 120);
          });
        })
        .on("error", () => resolve(false))
        .connect({
          host: "127.0.0.1",
          port: gatewayPort,
          username: "alice.devbox",
          privateKey: aliceKey.privPem,
          agent: new DummyAgent(),
          agentForward: true,
        });
    });
    void agentAccepted;
    await new Promise((r) => setTimeout(r, 80));
    expect(
      securityEvents.some(
        (e) => e.event === "agent_blocked" && e.detail === "auth-agent-req@openssh.com",
      ),
    ).toBe(true);
  });

  it("rate-limits brute-force auth failures and blocks subsequent attempts including valid keys", async () => {
    const strictEvents: SshSecurityAuditEvent[] = [];
    const strictLimiter = new InMemorySshAuthRateLimiter({
      maxFailuresPerIp: 2,
      maxFailuresPerKey: 2,
      windowMs: 60_000,
      blockDurationMs: 60_000,
    });
    const strictServer = createSshGatewayServer({
      hostKeys: [hostKey.privPem],
      rateLimiter: strictLimiter,
      onSecurityEvent: (ev) => strictEvents.push(ev),
      lookupPublicKey: async (fp) => keys.get(fp) ?? null,
      resolveSandbox: async (userId, target) =>
        userId === "user-alice" && target.sandboxName === "devbox"
          ? {
              sandboxId: "sbx-1",
              strataSandboxId: "st_1",
              ownerId: "user-alice",
              name: "devbox",
              username: "alice",
            }
          : null,
      wakeSandbox: async () => ({
        sandboxId: "sbx-1",
        strataSandboxId: "st_1",
        ownerId: "user-alice",
        name: "devbox",
        username: "alice",
      }),
      buildStrataTerminalEndpoint: () => ({ url: "ws://127.0.0.1:1/unused" }),
    });

    const port = await new Promise<number>((resolve) => {
      strictServer.listen(0, "127.0.0.1", () => {
        resolve((strictServer.address() as AddressInfo).port);
      });
    });

    try {
      const attempt = (privateKey: string) =>
        new Promise<Error | null>((resolve) => {
          let settled = false;
          const finish = (val: Error | null) => {
            if (!settled) {
              settled = true;
              resolve(val);
            }
          };
          const c = new SshClient();
          c.on("ready", () => {
            c.end();
            finish(null);
          })
            .on("error", finish)
            .on("close", () => finish(new Error("closed")))
            .connect({
              host: "127.0.0.1",
              port,
              username: "alice.devbox",
              privateKey,
            });
        });

      expect(await attempt(badKey.privPem)).toBeInstanceOf(Error);
      expect(await attempt(badKey.privPem)).toBeInstanceOf(Error);
      // Even valid key from the blocked IP is now rejected!
      expect(await attempt(aliceKey.privPem)).toBeInstanceOf(Error);
      expect(strictEvents.some((e) => e.event === "auth_rate_limited")).toBe(true);
    } finally {
      await new Promise<void>((resolve) => strictServer.close(() => resolve()));
    }
  });

  it("supports RedisSshAuthRateLimiter with automatic in-memory fallback on Redis outage", async () => {
    const store = new Map<string, string>();
    let failRedis = false;
    const fakeRedis: RedisRateLimitClient = {
      async get(key) {
        if (failRedis) throw new Error("redis down");
        return store.get(key) ?? null;
      },
      async incr(key) {
        if (failRedis) throw new Error("redis down");
        const next = Number(store.get(key) ?? "0") + 1;
        store.set(key, String(next));
        return next;
      },
      async pexpire() {
        return 1;
      },
      async set(key, value) {
        if (failRedis) throw new Error("redis down");
        store.set(key, value);
        return "OK";
      },
      async del(...keysToDel) {
        if (failRedis) throw new Error("redis down");
        for (const k of keysToDel) store.delete(k);
        return keysToDel.length;
      },
    };

    const rl = new RedisSshAuthRateLimiter(fakeRedis, {
      maxFailuresPerIp: 2,
      maxFailuresPerKey: 2,
    });
    expect((await rl.recordFailure("10.0.0.1", "fp-1")).blocked).toBe(false);
    expect((await rl.recordFailure("10.0.0.1", "fp-1")).blocked).toBe(true);
    expect(await rl.isBlocked("10.0.0.1")).toBe(true);

    // Fallback works cleanly when Redis throws
    failRedis = true;
    expect((await rl.recordFailure("10.0.0.2")).blocked).toBe(false);
    expect((await rl.recordFailure("10.0.0.2")).blocked).toBe(true);
    expect(await rl.isBlocked("10.0.0.2")).toBe(true);
  });
});
