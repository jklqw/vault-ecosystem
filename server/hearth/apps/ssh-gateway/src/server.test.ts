import { createServer, type IncomingMessage } from "node:http";
import type { AddressInfo } from "node:net";
import ssh2 from "ssh2";
import { WebSocketServer } from "ws";
import { afterAll, beforeAll, describe, expect, it, vi } from "vitest";
import {
  computeOpenSshFingerprint,
  createSshGatewayServer,
  parseSshUsername,
  type ResolvedSandboxTarget,
  type SshKeyRecord,
} from "./server.js";

const { Client: SshClient, utils: sshUtils } = ssh2;

function generateEd25519Pair() {
  const pair = sshUtils.generateKeyPairSync("ed25519");
  const parsed = sshUtils.parseKey(pair.public);
  if (parsed instanceof Error || Array.isArray(parsed)) {
    throw new Error("Failed to parse generated ed25519 public key");
  }
  const wire = parsed.getPublicSSH();
  const openSsh = `ssh-ed25519 ${wire.toString("base64")}`;
  const fingerprint = computeOpenSshFingerprint(wire);
  return { privPem: pair.private, pubPem: pair.public, openSsh, wire, fingerprint };
}

function startFakeStrataPtyWs(expectedToken: string) {
  const receivedFrames: Array<Record<string, unknown>> = [];
  let wsClosed = false;
  let lastUrl = "";

  const httpServer = createServer((_req, res) => {
    res.writeHead(404);
    res.end();
  });
  const wss = new WebSocketServer({ noServer: true });
  httpServer.on("upgrade", (req: IncomingMessage, socket, head) => {
    lastUrl = req.url ?? "";
    if (req.headers.authorization !== `Bearer ${expectedToken}`) {
      socket.write("HTTP/1.1 401 Unauthorized\r\n\r\n");
      socket.destroy();
      return;
    }
    wss.handleUpgrade(req, socket, head, (ws) => {
      wss.emit("connection", ws, req);
    });
  });

  wss.on("connection", (ws) => {
    ws.send(
      JSON.stringify({
        type: "ready",
        session_id: "ssh-pty-1",
        cols: 100,
        rows: 30,
        ts: new Date().toISOString(),
      }),
    );
    ws.on("message", (raw: Buffer | string) => {
      const frame = JSON.parse(String(raw)) as Record<string, unknown>;
      receivedFrames.push(frame);
      if (frame.type === "data" && typeof frame.data === "string") {
        const text = Buffer.from(frame.data, "base64").toString("utf8");
        ws.send(
          JSON.stringify({
            type: "data",
            data: Buffer.from(`pty:${text}`, "utf8").toString("base64"),
            ts: new Date().toISOString(),
          }),
        );
      }
    });
    ws.on("close", () => {
      wsClosed = true;
    });
  });

  return new Promise<{
    wsBaseUrl: string;
    getReceivedFrames: () => Array<Record<string, unknown>>;
    isClosed: () => boolean;
    getLastUrl: () => string;
    resetClosed: () => void;
    close: () => Promise<void>;
  }>((resolve) => {
    httpServer.listen(0, "127.0.0.1", () => {
      const addr = httpServer.address() as AddressInfo;
      resolve({
        wsBaseUrl: `ws://127.0.0.1:${addr.port}`,
        getReceivedFrames: () => receivedFrames,
        isClosed: () => wsClosed,
        getLastUrl: () => lastUrl,
        resetClosed: () => {
          wsClosed = false;
        },
        close: () =>
          new Promise<void>((done) => {
            wss.close(() => httpServer.close(() => done()));
          }),
      });
    });
  });
}

describe("parseSshUsername", () => {
  it("supports <sandbox> and <username>.<sandbox> formats and rejects unsafe strings", () => {
    expect(parseSshUsername("devbox")).toEqual({ sandboxName: "devbox" });
    expect(parseSshUsername("alice.devbox")).toEqual({ username: "alice", sandboxName: "devbox" });
    expect(parseSshUsername("../etc")).toBeNull();
    expect(parseSshUsername("a.b.c")).toBeNull();
    expect(parseSshUsername("")).toBeNull();
    expect(parseSshUsername("alice/dev")).toBeNull();
  });
});

describe("SSH gateway pubkey-only -> wake-on-use -> Strata PTY (H035)", () => {
  const hostKey = generateEd25519Pair();
  const aliceKey = generateEd25519Pair();
  const unknownKey = generateEd25519Pair();
  const strataToken = "gw-strata-token";

  let fakeStrata: Awaited<ReturnType<typeof startFakeStrataPtyWs>>;
  let gatewayPort = 0;
  let gatewayServer: ReturnType<typeof createSshGatewayServer>;
  const touchKeyLastUsed = vi.fn(async () => {});
  const wakeSandbox = vi.fn(
    async (_userId: string, sandboxId: string): Promise<ResolvedSandboxTarget> => ({
      sandboxId,
      strataSandboxId: "st_ssh_1",
      ownerId: "user-alice",
      name: "devbox",
      username: "alice",
    }),
  );

  const keys = new Map<string, SshKeyRecord>([
    [
      aliceKey.fingerprint,
      {
        userId: "user-alice",
        keyId: "key-alice-1",
        algorithm: "ssh-ed25519",
        publicKeyOpenSsh: aliceKey.openSsh,
      },
    ],
  ]);

  beforeAll(async () => {
    fakeStrata = await startFakeStrataPtyWs(strataToken);
    gatewayServer = createSshGatewayServer({
      hostKeys: [hostKey.privPem],
      lookupPublicKey: async (fp) => keys.get(fp) ?? null,
      touchKeyLastUsed,
      resolveSandbox: async (userId, target) => {
        if (userId === "user-alice" && target.sandboxName === "devbox") {
          return {
            sandboxId: "sbx-1",
            strataSandboxId: "st_ssh_1",
            ownerId: "user-alice",
            name: "devbox",
            username: "alice",
          };
        }
        return null;
      },
      wakeSandbox,
      buildStrataTerminalEndpoint: (strataId, opts) => ({
        url: `${fakeStrata.wsBaseUrl}/v1/sandboxes/${encodeURIComponent(strataId)}/terminal?cols=${opts.cols}&rows=${opts.rows}&user=${encodeURIComponent(opts.user)}`,
        headers: { Authorization: `Bearer ${strataToken}` },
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
    await fakeStrata.close();
  });

  it("authenticates valid ed25519 key, wakes sandbox, bridges PTY I/O + resize, and closes upstream cleanly", async () => {
    fakeStrata.resetClosed();
    const client = new SshClient();
    let stdout = "";

    await new Promise<void>((resolve, reject) => {
      client
        .on("ready", () => {
          client.shell({ cols: 100, rows: 30, term: "xterm-256color" }, (err, stream) => {
            if (err) return reject(err);
            stream.on("data", (chunk: Buffer) => {
              stdout += chunk.toString("utf8");
              if (stdout.includes("pty:whoami\n")) {
                stream.end();
                client.end();
                resolve();
              }
            });
            stream.setWindow(42, 132, 0, 0);
            stream.write("whoami\n");
          });
        })
        .on("error", reject)
        .connect({
          host: "127.0.0.1",
          port: gatewayPort,
          username: "alice.devbox",
          privateKey: aliceKey.privPem,
        });
    });

    // Wait briefly for upstream WS close propagation.
    await new Promise((r) => setTimeout(r, 100));

    expect(stdout).toContain("pty:whoami\n");
    expect(wakeSandbox).toHaveBeenCalledWith("user-alice", "sbx-1");
    expect(touchKeyLastUsed).toHaveBeenCalledWith("key-alice-1");
    expect(fakeStrata.getLastUrl()).toContain("/v1/sandboxes/st_ssh_1/terminal?");
    expect(fakeStrata.getReceivedFrames()).toContainEqual({
      type: "resize",
      cols: 132,
      rows: 42,
    });
    expect(fakeStrata.isClosed()).toBe(true);
  });

  it("rejects unknown public key and non-owned sandbox cleanly", async () => {
    const unknownErr = await new Promise<Error | null>((resolve) => {
      const client = new SshClient();
      client
        .on("ready", () => {
          client.end();
          resolve(null);
        })
        .on("error", (err) => resolve(err))
        .connect({
          host: "127.0.0.1",
          port: gatewayPort,
          username: "alice.devbox",
          privateKey: unknownKey.privPem,
        });
    });
    expect(unknownErr).toBeInstanceOf(Error);

    const otherSandboxErr = await new Promise<Error | null>((resolve) => {
      const client = new SshClient();
      client
        .on("ready", () => {
          client.end();
          resolve(null);
        })
        .on("error", (err) => resolve(err))
        .connect({
          host: "127.0.0.1",
          port: gatewayPort,
          username: "bob.otherbox",
          privateKey: aliceKey.privPem,
        });
    });
    expect(otherSandboxErr).toBeInstanceOf(Error);
  });
});
