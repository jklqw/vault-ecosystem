import type { AddressInfo } from "node:net";
import { describe, expect, it } from "vitest";
import { createProxyOpsServer, PortProxyMetrics } from "./ops.js";

describe("port-proxy ops server (H053)", () => {
  it("serves /healthz, /readyz, and /metrics", async () => {
    const metrics = new PortProxyMetrics();
    metrics.recordProxyRequest("private", 401);
    metrics.recordProxyRequest("public", 200);

    const server = createProxyOpsServer({ metrics, isReady: () => true });
    await new Promise<void>((resolve) => server.listen(0, "127.0.0.1", resolve));
    const { port } = server.address() as AddressInfo;
    const base = `http://127.0.0.1:${port}`;

    try {
      expect((await fetch(`${base}/healthz`)).status).toBe(200);
      expect((await fetch(`${base}/readyz`)).status).toBe(200);
      const m = await fetch(`${base}/metrics`);
      expect(m.status).toBe(200);
      expect(m.headers.get("content-type")).toContain("text/plain; version=0.0.4");
      const text = await m.text();
      expect(text).toContain('hearth_proxy_requests_total{status="401",visibility="private"} 1');
      expect(text).toContain('hearth_proxy_requests_total{status="200",visibility="public"} 1');
      expect(text).toContain('service="port-proxy"');
    } finally {
      await new Promise<void>((resolve) => server.close(() => resolve()));
    }
  });
});
