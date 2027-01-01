import { createServer as createHttpServer, request as httpRequest } from "node:http";
import { createConnection, type AddressInfo } from "node:net";
import WebSocket, { WebSocketServer } from "ws";
import { afterAll, beforeAll, describe, expect, it, vi } from "vitest";
import { createPortProxyServer, type ResolvedPortRoute } from "./server.js";

function startSandboxApp() {
  const server = createHttpServer((req, res) => {
    const body = JSON.stringify({
      ok: true,
      path: req.url,
      cookie: req.headers.cookie ?? null,
    });
    res.writeHead(200, { "Content-Type": "application/json", "Content-Length": String(body.length) });
    res.end(body);
  });
  const wss = new WebSocketServer({ noServer: true });
  server.on("upgrade", (req, socket, head) => {
    wss.handleUpgrade(req, socket, head, (ws) => {
      ws.on("message", (msg: Buffer | string) => ws.send(`echo:${String(msg)}`));
    });
  });
  return new Promise<{ port: number; close: () => Promise<void> }>((resolve) => {
    server.listen(0, "127.0.0.1", () => {
      resolve({
        port: (server.address() as AddressInfo).port,
        close: () => new Promise<void>((done) => wss.close(() => server.close(() => done()))),
      });
    });
  });
}

function startTunnel(targetPort: number) {
  const server = createHttpServer((_req, res) => {
    res.writeHead(404);
    res.end();
  });
  const wss = new WebSocketServer({ noServer: true });
  server.on("upgrade", (req, socket, head) => {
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
        close: () => new Promise<void>((done) => wss.close(() => server.close(() => done()))),
      });
    });
  });
}

function rawGet(port: number, headers: Record<string, string>, path = "/") {
  return new Promise<{ status: number; body: string }>((resolve, reject) => {
    const req = httpRequest(
      { host: "127.0.0.1", port, path, method: "GET", headers },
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

describe("Phase H4 port-proxy E2E (private -> wake -> toggle public -> WS)", () => {
  const previewDomain = "preview.hearth.test";
  let sandboxApp: Awaited<ReturnType<typeof startSandboxApp>>;
  let tunnel: Awaited<ReturnType<typeof startTunnel>>;
  let proxy: ReturnType<typeof createPortProxyServer>;
  let proxyPort = 0;

  const route: ResolvedPortRoute = {
    routeId: "r-e2e",
    sandboxId: "sbx-e2e",
    strataSandboxId: "st-e2e",
    ownerId: "user-alice",
    port: 3000,
    subdomain: "p3000-e2e",
    isPublic: false,
    sandboxState: "cold",
  };
  const wakeSandbox = vi.fn(async () => {
    route.sandboxState = "running";
  });

  beforeAll(async () => {
    sandboxApp = await startSandboxApp();
    tunnel = await startTunnel(sandboxApp.port);
    proxy = createPortProxyServer({
      previewDomain,
      resolveRoute: async (sub) => (sub === route.subdomain ? route : null),
      authenticateRequest: async (req) => {
        if (req.headers.cookie?.includes("webide_session=alice")) return { userId: "user-alice" };
        if (req.headers.cookie?.includes("webide_session=bob")) return { userId: "user-bob" };
        return null;
      },
      wakeSandbox,
      buildTunnelEndpoint: (id, p) => ({
        url: `${tunnel.wsBaseUrl}/v1/sandboxes/${id}/ports/${p}/tunnel`,
      }),
    });
    await new Promise<void>((resolve) => {
      proxy.listen(0, "127.0.0.1", () => {
        proxyPort = (proxy.address() as AddressInfo).port;
        resolve();
      });
    });
  });

  afterAll(async () => {
    await new Promise<void>((resolve) => proxy.close(() => resolve()));
    await tunnel.close();
    await sandboxApp.close();
  });

  it("enforces private->wake->cookie-strip, cross-tenant 403, bad-Host 400, and public toggle HTTP+WS", async () => {
    const host = `${route.subdomain}.${previewDomain}`;

    // Bad Host rejected
    expect((await rawGet(proxyPort, { Host: "hearth.test" })).status).toBe(400);

    // Private: anon 401, non-owner 403
    expect((await rawGet(proxyPort, { Host: host })).status).toBe(401);
    expect(
      (await rawGet(proxyPort, { Host: host, Cookie: "webide_session=bob" })).status,
    ).toBe(403);
    expect(wakeSandbox).not.toHaveBeenCalled();

    // Private: owner wakes cold sandbox and Hearth cookie is stripped upstream
    const ownerRes = await rawGet(proxyPort, {
      Host: host,
      Cookie: "webide_session=alice; webide_csrf=tok; theme=mono",
    });
    expect(ownerRes.status).toBe(200);
    expect(wakeSandbox).toHaveBeenCalledTimes(1);
    expect(JSON.parse(ownerRes.body)).toEqual({ ok: true, path: "/", cookie: "theme=mono" });

    // Toggle public -> anon HTTP + WS succeed
    route.isPublic = true;
    const pubRes = await rawGet(proxyPort, { Host: host }, "/public-ok");
    expect(pubRes.status).toBe(200);
    expect(JSON.parse(pubRes.body)).toMatchObject({ ok: true, path: "/public-ok" });

    const echoed = await new Promise<string>((resolve, reject) => {
      const ws = new WebSocket(`ws://127.0.0.1:${proxyPort}/live`, { headers: { Host: host } });
      ws.on("open", () => ws.send("h4-ws"));
      ws.on("message", (d: Buffer | string) => {
        ws.close();
        resolve(String(d));
      });
      ws.on("error", reject);
    });
    expect(echoed).toBe("echo:h4-ws");
  });
});
