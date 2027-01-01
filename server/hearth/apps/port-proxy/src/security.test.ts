import { createServer as createHttpServer, request as httpRequest } from "node:http";
import { createConnection, type AddressInfo } from "node:net";
import WebSocket, { WebSocketServer } from "ws";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import {
  InMemoryProxyRateLimiter,
  RedisProxyRateLimiter,
  isAllowedPrivateWsOrigin,
  isAllowedProxyPort,
  validatePreviewHostHeader,
  type ProxyRedisClient,
} from "./security.js";
import { createPortProxyServer, type ResolvedPortRoute } from "./server.js";

function startCookieEchoSandboxApp() {
  const server = createHttpServer((req, res) => {
    const body = JSON.stringify({
      headers: req.headers,
    });
    res.writeHead(200, {
      "Content-Type": "application/json",
      "Content-Length": String(body.length),
      "Set-Cookie": [
        "app_session=ok; Domain=.hearth.test; Path=/; HttpOnly",
        "webide_session=attacker-fixation; Path=/",
        "hearth_csrf=spoof; Domain=.preview.hearth.test; Path=/",
      ],
    });
    res.end(body);
  });
  const wss = new WebSocketServer({ noServer: true });
  server.on("upgrade", (req, socket, head) => {
    wss.handleUpgrade(req, socket, head, (ws) => {
      ws.send(JSON.stringify({ cookie: req.headers.cookie ?? null }));
      ws.close();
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
      const done = () => {
        if (!tcp.destroyed) tcp.destroy();
        if (ws.readyState === 1) ws.close();
      };
      ws.on("close", done);
      ws.on("error", done);
      tcp.on("close", done);
      tcp.on("error", done);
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

function rawGet(port: number, headers: Record<string, string>) {
  return new Promise<{ status: number; headers: Record<string, unknown>; body: string }>(
    (resolve, reject) => {
      const req = httpRequest(
        { host: "127.0.0.1", port, path: "/", method: "GET", headers },
        (res) => {
          const chunks: Buffer[] = [];
          res.on("data", (c: Buffer) => chunks.push(c));
          res.on("end", () =>
            resolve({
              status: res.statusCode ?? 0,
              headers: res.headers,
              body: Buffer.concat(chunks).toString("utf8"),
            }),
          );
        },
      );
      req.on("error", reject);
      req.end();
    },
  );
}

describe("port-proxy security hardening (H039)", () => {
  const previewDomain = "preview.hearth.test";
  let sandboxApp: Awaited<ReturnType<typeof startCookieEchoSandboxApp>>;
  let tunnel: Awaited<ReturnType<typeof startTunnel>>;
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
      "p22-ssrf",
      {
        routeId: "r-ssrf",
        sandboxId: "sbx-1",
        strataSandboxId: "st-1",
        ownerId: "user-alice",
        port: 22,
        subdomain: "p22-ssrf",
        isPublic: true,
        sandboxState: "running",
      },
    ],
  ]);

  beforeAll(async () => {
    sandboxApp = await startCookieEchoSandboxApp();
    tunnel = await startTunnel(sandboxApp.port);
    proxyServer = createPortProxyServer({
      previewDomain,
      resolveRoute: async (sub) => routes.get(sub) ?? null,
      authenticateRequest: async (req) =>
        req.headers.cookie?.includes("webide_session=valid-alice") ? { userId: "user-alice" } : null,
      buildTunnelEndpoint: (id, p) => ({
        url: `${tunnel.wsBaseUrl}/v1/sandboxes/${id}/ports/${p}/tunnel`,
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
    await tunnel.close();
    await sandboxApp.close();
  });

  it("validates Host headers strictly and rejects spoofing/duplicate/IP/control-plane hosts", () => {
    expect(validatePreviewHostHeader(`p3000-abc.${previewDomain}`, previewDomain)).toEqual({
      subdomain: "p3000-abc",
      normalizedHost: `p3000-abc.${previewDomain}`,
    });
    for (const bad of [
      undefined,
      "",
      previewDomain,
      "hearth.test",
      `a.b.${previewDomain}`,
      "127.0.0.1:3003",
      `p3000-abc.${previewDomain}/evil`,
      `p3000-abc.${previewDomain}\r\nX-Injected: 1`,
      `-bad.${previewDomain}`,
    ]) {
      expect(validatePreviewHostHeader(bad, previewDomain)).toBeNull();
    }
    expect(
      validatePreviewHostHeader(`p3000-abc.${previewDomain}`, previewDomain, [
        "Host",
        `p3000-abc.${previewDomain}`,
        "host",
        "evil.example",
      ]),
    ).toBeNull();
  });

  it("strips Hearth cookies & sensitive headers upstream, isolates Set-Cookie, and blocks SSRF ports", async () => {
    const res = await rawGet(proxyPort, {
      Host: `p3000-priv.${previewDomain}`,
      Cookie: "webide_session=valid-alice; webide_csrf=tok123; hearth_session=h1; app_pref=dark",
      Authorization: "Bearer super-secret",
      "X-CSRF-Token": "tok123",
      "X-Forwarded-Host": "admin.hearth.test",
    });
    expect(res.status).toBe(200);
    const echoed = JSON.parse(res.body) as { headers: Record<string, string | undefined> };
    expect(echoed.headers.cookie).toBe("app_pref=dark");
    expect(echoed.headers.authorization).toBeUndefined();
    expect(echoed.headers["x-csrf-token"]).toBeUndefined();
    expect(echoed.headers["x-forwarded-host"]).toBeUndefined();

    // Response Set-Cookie must drop webide_session/hearth_csrf and strip Domain=
    const setCookies = res.headers["set-cookie"] as string[];
    expect(setCookies).toHaveLength(1);
    expect(setCookies[0]).toContain("app_session=ok");
    expect(setCookies[0]!.toLowerCase()).not.toContain("domain=");
    expect(setCookies.join(" ")).not.toContain("webide_session");
    expect(setCookies.join(" ")).not.toContain("hearth_csrf");

    // SSRF guard blocks port 22 even if route resolver returns it
    expect(isAllowedProxyPort(22)).toBe(false);
    expect(isAllowedProxyPort(3000)).toBe(true);
    expect((await rawGet(proxyPort, { Host: `p22-ssrf.${previewDomain}` })).status).toBe(403);

    // Invalid Host header returns 400
    expect((await rawGet(proxyPort, { Host: "hearth.test" })).status).toBe(400);
  });

  it("rejects cross-origin private WebSocket upgrades and strips cookies on valid WS upgrades", async () => {
    expect(isAllowedPrivateWsOrigin(`https://p3000-priv.${previewDomain}`, `p3000-priv.${previewDomain}`)).toBe(true);
    expect(isAllowedPrivateWsOrigin("https://evil.example", `p3000-priv.${previewDomain}`)).toBe(false);

    const crossErr = await new Promise<Error | null>((resolve) => {
      const ws = new WebSocket(`ws://127.0.0.1:${proxyPort}/`, {
        headers: {
          Host: `p3000-priv.${previewDomain}`,
          Origin: "https://evil.example",
          Cookie: "webide_session=valid-alice",
        },
      });
      ws.on("open", () => {
        ws.close();
        resolve(null);
      });
      ws.on("error", resolve);
    });
    expect(crossErr).toBeInstanceOf(Error);

    const wsData = await new Promise<string>((resolve, reject) => {
      const ws = new WebSocket(`ws://127.0.0.1:${proxyPort}/`, {
        headers: {
          Host: `p3000-priv.${previewDomain}`,
          Origin: `https://p3000-priv.${previewDomain}`,
          Cookie: "webide_session=valid-alice; app_pref=light",
        },
      });
      ws.on("message", (d: Buffer | string) => resolve(String(d)));
      ws.on("error", reject);
    });
    expect(JSON.parse(wsData)).toEqual({ cookie: "app_pref=light" });
  });

  it("enforces 429 rate limiting with Retry-After and Redis fallback", async () => {
    const rl = new InMemoryProxyRateLimiter({ maxRequests: 2, windowMs: 60_000 });
    const limitedServer = createPortProxyServer({
      previewDomain,
      rateLimiter: rl,
      resolveRoute: async () => null,
      authenticateRequest: async () => null,
      buildTunnelEndpoint: () => ({ url: "ws://127.0.0.1:1/unused" }),
    });
    const port = await new Promise<number>((resolve) => {
      limitedServer.listen(0, "127.0.0.1", () => {
        resolve((limitedServer.address() as AddressInfo).port);
      });
    });

    try {
      expect((await rawGet(port, { Host: `x.${previewDomain}` })).status).toBe(404);
      expect((await rawGet(port, { Host: `x.${previewDomain}` })).status).toBe(404);
      const r3 = await rawGet(port, { Host: `x.${previewDomain}` });
      expect(r3.status).toBe(429);
      expect(Number(r3.headers["retry-after"])).toBeGreaterThanOrEqual(1);
    } finally {
      await new Promise<void>((resolve) => limitedServer.close(() => resolve()));
    }

    // Redis rate limiter with fallback on outage
    let down = false;
    const map = new Map<string, number>();
    const fakeRedis: ProxyRedisClient = {
      async incr(k) {
        if (down) throw new Error("down");
        const n = (map.get(k) ?? 0) + 1;
        map.set(k, n);
        return n;
      },
      async pexpire() {
        return 1;
      },
      async pttl() {
        return 5000;
      },
    };
    const rrl = new RedisProxyRateLimiter(fakeRedis, { maxRequests: 1, windowMs: 60_000 });
    expect((await rrl.consume("1.2.3.4", "p3000")).allowed).toBe(true);
    expect((await rrl.consume("1.2.3.4", "p3000")).allowed).toBe(false);
    down = true;
    expect((await rrl.consume("5.6.7.8", "p3000")).allowed).toBe(true);
    expect((await rrl.consume("5.6.7.8", "p3000")).allowed).toBe(false);
  });
});
