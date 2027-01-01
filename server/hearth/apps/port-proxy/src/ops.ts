import { createHash, timingSafeEqual } from "node:crypto";
import { createServer, type Server } from "node:http";

const PROMETHEUS_CONTENT_TYPE = "text/plain; version=0.0.4; charset=utf-8";

function constantTimeBearerMatch(authHeader: string | undefined, expected: string): boolean {
  if (!authHeader || !authHeader.startsWith("Bearer ")) return false;
  const candidate = authHeader.slice("Bearer ".length).trim();
  if (!candidate) return false;
  const a = createHash("sha256").update(candidate, "utf8").digest();
  const b = createHash("sha256").update(expected, "utf8").digest();
  return timingSafeEqual(a, b);
}

function escapeLabel(value: string | number): string {
  return String(value).replaceAll("\\", "\\\\").replaceAll("\n", "\\n").replaceAll('"', '\\"');
}

export class PortProxyMetrics {
  private readonly http = new Map<string, number>();
  private readonly proxy = new Map<string, number>();

  recordHttp(method: string, status: number): void {
    const key = `method="${escapeLabel(method.toUpperCase())}",service="port-proxy",status="${status}"`;
    this.http.set(key, (this.http.get(key) ?? 0) + 1);
  }

  recordProxyRequest(visibility: "private" | "public" | "unknown", status: number): void {
    const key = `status="${status}",visibility="${escapeLabel(visibility)}"`;
    this.proxy.set(key, (this.proxy.get(key) ?? 0) + 1);
  }

  render(): string {
    const lines = [
      "# HELP hearth_http_requests_total Total HTTP requests served by Hearth services.",
      "# TYPE hearth_http_requests_total counter",
    ];
    for (const [lbl, val] of [...this.http.entries()].sort(([a], [b]) => a.localeCompare(b))) {
      lines.push(`hearth_http_requests_total{${lbl}} ${val}`);
    }
    lines.push("# HELP hearth_proxy_requests_total Total port-proxy requests by route visibility and HTTP status.");
    lines.push("# TYPE hearth_proxy_requests_total counter");
    for (const [lbl, val] of [...this.proxy.entries()].sort(([a], [b]) => a.localeCompare(b))) {
      lines.push(`hearth_proxy_requests_total{${lbl}} ${val}`);
    }
    return `${lines.join("\n")}\n`;
  }
}

export interface ProxyOpsServerOptions {
  metrics?: PortProxyMetrics | undefined;
  isReady?: (() => boolean | Promise<boolean>) | undefined;
  metricsToken?: string | undefined;
}

export function createProxyOpsServer(opts: ProxyOpsServerOptions = {}): Server {
  const metrics = opts.metrics ?? new PortProxyMetrics();
  const isReady = opts.isReady ?? (() => true);

  return createServer(async (req, res) => {
    const method = req.method ?? "GET";
    const pathname = (req.url ?? "/").split("?")[0] ?? "/";

    const sendJson = (status: number, body: Record<string, unknown>) => {
      metrics.recordHttp(method, status);
      res.writeHead(status, { "Content-Type": "application/json", "Cache-Control": "no-store" });
      res.end(JSON.stringify(body));
    };

    if (pathname === "/healthz") {
      sendJson(200, { status: "ok", service: "port-proxy", timestamp: new Date().toISOString() });
      return;
    }

    if (pathname === "/readyz") {
      const ready = await Promise.resolve(isReady()).catch(() => false);
      sendJson(ready ? 200 : 503, {
        status: ready ? "ready" : "degraded",
        service: "port-proxy",
        timestamp: new Date().toISOString(),
      });
      return;
    }

    if (pathname === "/metrics") {
      if (opts.metricsToken && !constantTimeBearerMatch(req.headers.authorization, opts.metricsToken)) {
        sendJson(401, { code: "UNAUTHORIZED", message: "Invalid metrics bearer token" });
        return;
      }
      metrics.recordHttp(method, 200);
      res.writeHead(200, { "Content-Type": PROMETHEUS_CONTENT_TYPE, "Cache-Control": "no-store" });
      res.end(metrics.render());
      return;
    }

    sendJson(404, { code: "NOT_FOUND", message: "Not found" });
  });
}
