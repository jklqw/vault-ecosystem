import {
  createServer,
  request as httpRequest,
  type IncomingHttpHeaders,
  type IncomingMessage,
  type Server,
  type ServerResponse,
} from "node:http";
import { Duplex } from "node:stream";
import WebSocket from "ws";
import {
  InMemoryProxyRateLimiter,
  isAllowedPrivateWsOrigin,
  isAllowedProxyPort,
  isolateProxyRequestHeaders,
  isolateProxyResponseHeaders,
  validatePreviewHostHeader,
  type ProxyRateLimiter,
} from "./security.js";

const WS_OPEN = 1;

export interface ResolvedPortRoute {
  routeId: string;
  sandboxId: string;
  strataSandboxId: string;
  ownerId: string;
  port: number;
  subdomain: string;
  isPublic: boolean;
  sandboxState?: string | undefined;
}

export interface TunnelEndpoint {
  url: string;
  headers?: Record<string, string> | undefined;
}

export interface AuthenticatedCaller {
  userId: string;
}

export interface PortProxyDeps {
  previewDomain: string;
  resolveRoute(subdomain: string): Promise<ResolvedPortRoute | null>;
  authenticateRequest(req: IncomingMessage): Promise<AuthenticatedCaller | null>;
  buildTunnelEndpoint(strataSandboxId: string, port: number): TunnelEndpoint;
  wakeSandbox?(ownerId: string, sandboxId: string): Promise<void>;
  upstreamTimeoutMs?: number | undefined;
  protectedCookies?: readonly string[] | undefined;
  rateLimiter?: ProxyRateLimiter | undefined;
  /** Optional override header sanitizer hooks (defaults to H039 cookie-isolation sanitizers). */
  sanitizeRequestHeaders?(headers: IncomingHttpHeaders, route: ResolvedPortRoute): Record<string, string | string[]>;
  sanitizeResponseHeaders?(headers: IncomingHttpHeaders, route: ResolvedPortRoute): Record<string, string | string[]>;
}

/**
 * Extracts the single subdomain label from a strictly validated Host header
 * matching `<label>.<previewDomain>`.
 */
export function extractPreviewSubdomain(
  hostHeader: string | undefined,
  previewDomain: string,
  rawHeaders?: readonly string[],
): string | null {
  return validatePreviewHostHeader(hostHeader, previewDomain, rawHeaders)?.subdomain ?? null;
}

/**
 * Wraps a Strata binary TCP-over-WebSocket tunnel as a Node `Duplex` stream so
 * Node's standard `http.request` can speak RFC-compliant HTTP/1.1 through it.
 */
function openTunnelDuplex(endpoint: TunnelEndpoint, timeoutMs: number): Promise<Duplex> {
  return new Promise((resolve, reject) => {
    const ws = new WebSocket(endpoint.url, {
      ...(endpoint.headers ? { headers: endpoint.headers } : {}),
      handshakeTimeout: timeoutMs,
    });
    let settled = false;

    const duplex = new Duplex({
      read() {
        // Data is pushed directly by ws "message" events.
      },
      write(chunk: Buffer | string, encoding, callback) {
        if (ws.readyState !== WS_OPEN) {
          callback(new Error("Tunnel WebSocket is not open"));
          return;
        }
        const buf = Buffer.isBuffer(chunk) ? chunk : Buffer.from(chunk, encoding);
        ws.send(buf, { binary: true }, (err) => callback(err ?? undefined));
      },
      final(callback) {
        if (ws.readyState === WS_OPEN || ws.readyState === 0) {
          try {
            ws.close(1000, "done");
          } catch {
            // Ignore close errors.
          }
        }
        callback();
      },
      destroy(err, callback) {
        if (ws.readyState === WS_OPEN || ws.readyState === 0) {
          try {
            ws.terminate();
          } catch {
            // Ignore terminate errors.
          }
        }
        callback(err);
      },
    });

    ws.on("open", () => {
      if (!settled) {
        settled = true;
        resolve(duplex);
      }
    });

    ws.on("message", (data: Buffer | string) => {
      const buf = Buffer.isBuffer(data) ? data : Buffer.from(data);
      duplex.push(buf);
    });

    ws.on("close", () => {
      if (!settled) {
        settled = true;
        reject(new Error("Tunnel closed before open"));
        return;
      }
      duplex.push(null);
      if (!duplex.destroyed) duplex.destroy();
    });

    ws.on("error", (err: Error) => {
      if (!settled) {
        settled = true;
        reject(err);
        return;
      }
      duplex.destroy(err);
    });
  });
}

function sendJson(
  res: ServerResponse,
  status: number,
  code: string,
  message: string,
  extraHeaders?: Record<string, string>,
): void {
  const body = Buffer.from(JSON.stringify({ error: { code, message } }));
  res.writeHead(status, {
    "Content-Type": "application/json",
    "Content-Length": String(body.length),
    ...extraHeaders,
  });
  res.end(body);
}

function sendRawHttpError(
  socket: Duplex,
  status: number,
  reason: string,
  extraHeaders?: Record<string, string>,
): void {
  if (socket.destroyed) return;
  const extras = extraHeaders
    ? Object.entries(extraHeaders)
        .map(([k, v]) => `${k}: ${v}\r\n`)
        .join("")
    : "";
  socket.write(
    `HTTP/1.1 ${status} ${reason}\r\n${extras}Connection: close\r\nContent-Length: 0\r\n\r\n`,
  );
  socket.destroy();
}

/**
 * Creates Hearth's HTTP + WebSocket preview port proxy routing requests over
 * Strata's binary TCP-over-WebSocket tunnel (`/v1/sandboxes/{id}/ports/{port}/tunnel`).
 * Routes are private by default unless `route.isPublic === true`.
 *
 * Security invariants (H039, ON by default):
 * - Strict Host-header validation against `previewDomain` (no duplicates/IPs/control-plane).
 * - Strips Hearth session/CSRF cookies & sensitive headers before forwarding upstream.
 * - Rewrites/drops unsafe `Set-Cookie` headers (strips `Domain=`, blocks protected cookie names).
 * - Validates Origin on private WS upgrades and enforces allowed port range + rate limits.
 */
export function createPortProxyServer(deps: PortProxyDeps): Server {
  const timeoutMs = deps.upstreamTimeoutMs ?? 15_000;
  const rateLimiter = deps.rateLimiter ?? new InMemoryProxyRateLimiter();
  const sanitizeReq =
    deps.sanitizeRequestHeaders ??
    ((h: IncomingHttpHeaders, _route: ResolvedPortRoute, preserveUpgrade = false) =>
      isolateProxyRequestHeaders(h, {
        protectedCookies: deps.protectedCookies,
        preserveUpgrade,
      }));
  const sanitizeRes =
    deps.sanitizeResponseHeaders ??
    ((h: IncomingHttpHeaders) =>
      isolateProxyResponseHeaders(h, { protectedCookies: deps.protectedCookies }));

  async function authorize(
    req: IncomingMessage,
    subdomain: string,
    normalizedHost: string,
    isUpgrade: boolean,
  ): Promise<
    | { ok: true; route: ResolvedPortRoute }
    | { ok: false; status: number; code: string; message: string; headers?: Record<string, string> }
  > {
    const clientIp = req.socket.remoteAddress ?? "unknown";
    const rl = await rateLimiter.consume(clientIp, subdomain);
    if (!rl.allowed) {
      return {
        ok: false,
        status: 429,
        code: "rate_limited",
        message: "Too many requests",
        headers: { "Retry-After": String(rl.retryAfterSeconds) },
      };
    }

    const route = await deps.resolveRoute(subdomain);
    if (!route) {
      return { ok: false, status: 404, code: "route_not_found", message: "Preview route not found" };
    }
    if (!isAllowedProxyPort(route.port)) {
      return { ok: false, status: 403, code: "port_forbidden", message: "Target port is not permitted" };
    }
    if (!route.isPublic) {
      if (isUpgrade && !isAllowedPrivateWsOrigin(req.headers.origin, normalizedHost)) {
        return {
          ok: false,
          status: 403,
          code: "invalid_origin",
          message: "Cross-origin WebSocket upgrade rejected",
        };
      }
      const caller = await deps.authenticateRequest(req);
      if (!caller) {
        return { ok: false, status: 401, code: "unauthenticated", message: "Authentication required" };
      }
      if (caller.userId !== route.ownerId) {
        return { ok: false, status: 403, code: "forbidden", message: "Access denied" };
      }
    }
    if (deps.wakeSandbox && route.sandboxState && route.sandboxState !== "running") {
      await deps.wakeSandbox(route.ownerId, route.sandboxId);
    }
    return { ok: true, route };
  }

  const server = createServer(async (req, res) => {
    const validatedHost = validatePreviewHostHeader(
      req.headers.host,
      deps.previewDomain,
      req.rawHeaders,
    );
    if (!validatedHost) {
      sendJson(res, 400, "invalid_host", "Invalid preview Host header");
      return;
    }

    let auth: Awaited<ReturnType<typeof authorize>>;
    try {
      auth = await authorize(req, validatedHost.subdomain, validatedHost.normalizedHost, false);
    } catch {
      sendJson(res, 502, "upstream_error", "Failed to authorize or wake sandbox");
      return;
    }
    if (!auth.ok) {
      sendJson(res, auth.status, auth.code, auth.message, auth.headers);
      return;
    }

    const { route } = auth;
    let tunnel: Duplex;
    try {
      tunnel = await openTunnelDuplex(
        deps.buildTunnelEndpoint(route.strataSandboxId, route.port),
        timeoutMs,
      );
    } catch {
      sendJson(res, 502, "tunnel_unavailable", "Failed to connect to sandbox port tunnel");
      return;
    }

    const outHeaders = deps.sanitizeRequestHeaders
      ? deps.sanitizeRequestHeaders(req.headers, route)
      : isolateProxyRequestHeaders(req.headers, {
          protectedCookies: deps.protectedCookies,
          preserveUpgrade: false,
        });
    outHeaders.connection = "close";
    outHeaders.host = `127.0.0.1:${route.port}`;
    void sanitizeReq;

    const proxyReq = httpRequest(
      {
        host: "127.0.0.1",
        port: route.port,
        path: req.url ?? "/",
        method: req.method ?? "GET",
        headers: outHeaders,
        createConnection: () => tunnel as unknown as ReturnType<typeof import("node:net").createConnection>,
        timeout: timeoutMs,
      },
      (proxyRes) => {
        const resHeaders = sanitizeRes(proxyRes.headers, route);
        res.writeHead(proxyRes.statusCode ?? 502, resHeaders);
        proxyRes.pipe(res);
      },
    );

    proxyReq.on("error", () => {
      if (!res.headersSent) {
        sendJson(res, 502, "upstream_error", "Upstream sandbox response failed");
      } else if (!res.writableEnded) {
        res.end();
      }
      tunnel.destroy();
    });

    req.on("aborted", () => {
      proxyReq.destroy();
      tunnel.destroy();
    });

    req.pipe(proxyReq);
  });

  server.on("upgrade", async (req, clientSocket, head) => {
    const validatedHost = validatePreviewHostHeader(
      req.headers.host,
      deps.previewDomain,
      req.rawHeaders,
    );
    if (!validatedHost) {
      sendRawHttpError(clientSocket, 400, "Bad Request");
      return;
    }

    let auth: Awaited<ReturnType<typeof authorize>>;
    try {
      auth = await authorize(req, validatedHost.subdomain, validatedHost.normalizedHost, true);
    } catch {
      sendRawHttpError(clientSocket, 502, "Bad Gateway");
      return;
    }
    if (!auth.ok) {
      const reason =
        auth.status === 401
          ? "Unauthorized"
          : auth.status === 403
            ? "Forbidden"
            : auth.status === 429
              ? "Too Many Requests"
              : "Not Found";
      sendRawHttpError(clientSocket, auth.status, reason, auth.headers);
      return;
    }

    const { route } = auth;
    let tunnel: Duplex;
    try {
      tunnel = await openTunnelDuplex(
        deps.buildTunnelEndpoint(route.strataSandboxId, route.port),
        timeoutMs,
      );
    } catch {
      sendRawHttpError(clientSocket, 502, "Bad Gateway");
      return;
    }

    // Re-serialize HTTP Upgrade request with sanitized headers over raw TCP tunnel.
    const outHeaders = deps.sanitizeRequestHeaders
      ? deps.sanitizeRequestHeaders(req.headers, route)
      : isolateProxyRequestHeaders(req.headers, {
          protectedCookies: deps.protectedCookies,
          preserveUpgrade: true,
        });
    outHeaders.host = `127.0.0.1:${route.port}`;
    const lines = [`${req.method ?? "GET"} ${req.url ?? "/"} HTTP/1.1`];
    for (const [k, v] of Object.entries(outHeaders)) {
      if (Array.isArray(v)) {
        for (const item of v) lines.push(`${k}: ${item}`);
      } else {
        lines.push(`${k}: ${v}`);
      }
    }
    lines.push("", "");
    tunnel.write(Buffer.from(lines.join("\r\n"), "latin1"));
    if (head && head.length > 0) {
      tunnel.write(head);
    }

    const cleanup = () => {
      if (!tunnel.destroyed) tunnel.destroy();
      if (!clientSocket.destroyed) clientSocket.destroy();
    };
    tunnel.on("error", cleanup);
    clientSocket.on("error", cleanup);
    tunnel.on("close", cleanup);
    clientSocket.on("close", cleanup);

    clientSocket.pipe(tunnel);
    tunnel.pipe(clientSocket);
  });

  return server;
}
