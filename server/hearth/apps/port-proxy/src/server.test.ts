import { createServer as createHttpServer, request as httpRequest } from "node:http";
import { createConnection, type AddressInfo } from "node:net";
import WebSocket, { WebSocketServer } from "ws";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { createPortProxyServer, type ResolvedPortRoute } from "./server.js";

function startFakeSandboxApp() {
  const server = createHttpServer((req, res) => {
    const body = JSON.stringify({
      ok: true,
      url: req.url,
      cookie: req.headers.cookie ?? null,
    });
    res.writeHead(200, { "Content-Type": "application/json", "Content-Length": String(body.length) });
    res.end(body);
  });
  const wss = new WebSocketServer({ noServer: true });
  server.on("upgrade", (req, socket, head) => {
    wss.handleUpgrade(req, socket, head, (ws) => {
      ws.on("message", (msg: Buffer | string) => {
        ws.send(`ws-echo:${String(msg)}`);
      });
    });
  });
  return new Promise<{ port: number; close: () => Promise<void> }>((resolve) => {
    server.listen(0, "127.0.0.1", () => {
      resolve({
        port: (server.address() as AddressInfo).port,
        close: () =>
          new Promise<void>((done) => {
            wss.close(() => server.close(() => done()));
          }),
      });
    });
  });
}

function startFakeStrataTunnel(targetPorts: Map<string, number>) {
  const server = createHttpServer((_req, res) => {
    res.writeHead(404);
    res.end();
  });
  const wss = new WebSocketServer({ noServer: true });
  server.on("upgrade", (req, socket, head) => {
    const match = /^\/v1\/sandboxes\/([^/]+)\/ports\/(\d+)\/tunnel$/.exec(req.url ?? "");
    const targetPort = match ? targetPorts.get(`${match[1]}:${match[2]}`) : undefined;
    if (!targetPort) {
      socket.write("HTTP/1.1 404 Not Found\r\n\r\n");
      socket.destroy();
      return;
    }
    wss.handleUpgrade(req, socket, head, (ws) => {
      const tcp = createConnection({ host: "127.0.0.1", port: targetPort });
      ws.on("message", (data: Buffer | string) => {
        if (!tcp.destroyed) tcp.write(Buffer.isBuffer(data) ? data : Buffer.from(data));
      });
      tcp.on("data", (chunk: Buffer) => {
        if (ws.readyState === 1) ws.send(chunk, { binary: true });
      });
      const closeBoth = () => {
        if (!tcp.destroyed) tcp.destroy();
        if (ws.readyState === 1) ws.close();
      };
      ws.on("close", closeBoth);
      ws.on("error", closeBoth);
      tcp.on("close", closeBoth);
      tcp.on("error", closeBoth);
    });
  });
  return new Promise<{ wsBaseUrl: string; close: () => Promise<void> }>((resolve) => {
    server.listen(0, "127.0.0.1", () => {
      resolve({
        wsBaseUrl: `ws://127.0.0.1:${(server.address() as AddressInfo).port}`,
        close: () =>
          new Promise<void>((done) => {
            wss.close(() => server.close(() => done()));
          }),
      });
    });
  });
}

function rawGet(port: number, host: string, path: string, headers: Record<string, string> = {}) {
  return new Promise<{ status: number; body: string }>((resolve, reject) => {
    const req = httpRequest(
      { host: "127.0.0.1", port, path, method: "GET", headers: { Host: host, ...headers } },
      (res) => {
        const chunks: Buffer[] = [];
        res.on("data", (c: Buffer) => chunks.push(c));
        res.on("end", () =>
          resolve({ status: res.statusCode ?? 0, body: Buffer.concat(chunks).toString("utf8") }),
        );
      },
    );
    req.on("error", reject);
    req.end();
  });
}

describe("port-proxy HTTP/WS routing over Strata TCP tunnel (H038)", () => {
  const previewDomain = "preview.hearth.test";
  let sandboxApp: Awaited<ReturnType<typeof startFakeSandboxApp>>;
  let tunnelServer: Awaited<ReturnType<typeof startFakeStrataTunnel>>;
  let proxyServer: ReturnType<typeof createPortProxyServer>;
  let proxyPort = 0;

  const routes = new Map<string, ResolvedPortRoute>([
    [
      "p3000-priv",
      {
        routeId: "r-priv",
        sandboxId: "sbx-1",
        strataSandboxId: "st-1",
        ownerId: "user-alice",
        port: 3000,
        subdomain: "p3000-priv",
        isPublic: false,
        sandboxState: "running",
      },
    ],
    [
      "p3001-pub",
      {
        routeId: "r-pub",
        sandboxId: "sbx-1",
        strataSandboxId: "st-1",
        ownerId: "user-alice",
        port: 3001,
        subdomain: "p3001-pub",
        isPublic: true,
        sandboxState: "running",
      },
    ],
  ]);

  beforeAll(async () => {
    sandboxApp = await startFakeSandboxApp();
    tunnelServer = await startFakeStrataTunnel(
      new Map([
        ["st-1:3000", sandboxApp.port],
        ["st-1:3001", sandboxApp.port],
      ]),
    );
    proxyServer = createPortProxyServer({
      previewDomain,
      resolveRoute: async (sub) => routes.get(sub) ?? null,
      authenticateRequest: async (req) => {
        const tok = req.headers["x-test-user"];
        return typeof tok === "string" ? { userId: tok } : null;
      },
      buildTunnelEndpoint: (strataId, port) => ({
        url: `${tunnelServer.wsBaseUrl}/v1/sandboxes/${strataId}/ports/${port}/tunnel`,
      }),
    });
    await new Promise<void>((resolve) => {
      proxyServer.listen(0, "127.0.0.1", () => {
        proxyPort = (proxyServer.address() as AddressInfo).port;
        resolve();
      });
    });
  });

  afterAll(async () => {
    await new Promise<void>((resolve) => proxyServer.close(() => resolve()));
    await tunnelServer.close();
    await sandboxApp.close();
  });

  it("returns 404 for unknown subdomain", async () => {
    const res = await rawGet(proxyPort, `missing.${previewDomain}`, "/");
    expect(res.status).toBe(404);
  });

  it("enforces private-by-default auth (401 anon, 403 non-owner, 200 owner)", async () => {
    expect((await rawGet(proxyPort, `p3000-priv.${previewDomain}`, "/hello")).status).toBe(401);
    expect(
      (
        await rawGet(proxyPort, `p3000-priv.${previewDomain}`, "/hello", {
          "x-test-user": "user-bob",
        })
      ).status,
    ).toBe(403);

    const ok = await rawGet(proxyPort, `p3000-priv.${previewDomain}`, "/hello?a=1", {
      "x-test-user": "user-alice",
    });
    expect(ok.status).toBe(200);
    expect(JSON.parse(ok.body)).toMatchObject({ ok: true, url: "/hello?a=1" });
  });

  it("allows unauthenticated HTTP and WebSocket echo on explicitly public port", async () => {
    const httpRes = await rawGet(proxyPort, `p3001-pub.${previewDomain}`, "/public");
    expect(httpRes.status).toBe(200);
    expect(JSON.parse(httpRes.body)).toMatchObject({ ok: true, url: "/public" });

    const echoed = await new Promise<string>((resolve, reject) => {
      const ws = new WebSocket(`ws://127.0.0.1:${proxyPort}/ws`, {
        headers: { Host: `p3001-pub.${previewDomain}` },
      });
      ws.on("open", () => ws.send("ping-tunnel"));
      ws.on("message", (data: Buffer | string) => {
        ws.close();
        resolve(String(data));
      });
      ws.on("error", reject);
    });
    expect(echoed).toBe("ws-echo:ping-tunnel");
  });
});
