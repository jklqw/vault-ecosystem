import type { AddressInfo } from "node:net";
import { describe, expect, it } from "vitest";
import { createSshOpsServer, SshGatewayMetrics } from "./ops.js";

describe("ssh-gateway ops server (H053)", () => {
  it("serves /healthz, /readyz, and bearer-guarded /metrics", async () => {
    let ready = true;
    const metrics = new SshGatewayMetrics();
    metrics.recordAuth("accepted");
    metrics.recordAuth("rejected");

    const server = createSshOpsServer({
      metrics,
      isReady: () => ready,
      metricsToken: "ssh-metrics-tok",
    });
    await new Promise<void>((resolve) => server.listen(0, "127.0.0.1", resolve));
    const { port } = server.address() as AddressInfo;
    const base = `http://127.0.0.1:${port}`;

    try {
      const hz = await fetch(`${base}/healthz`);
      expect(hz.status).toBe(200);
      expect(((await hz.json()) as { service: string }).service).toBe("ssh-gateway");

      expect((await fetch(`${base}/readyz`)).status).toBe(200);
      ready = false;
      expect((await fetch(`${base}/readyz`)).status).toBe(503);

      expect((await fetch(`${base}/metrics`)).status).toBe(401);
      const m = await fetch(`${base}/metrics`, {
        headers: { authorization: "Bearer ssh-metrics-tok" },
      });
      expect(m.status).toBe(200);
      expect(m.headers.get("content-type")).toContain("text/plain; version=0.0.4");
      const text = await m.text();
      expect(text).toContain('hearth_ssh_auth_total{outcome="accepted"} 1');
      expect(text).toContain('hearth_ssh_auth_total{outcome="rejected"} 1');
      expect(text).toContain('service="ssh-gateway"');
    } finally {
      await new Promise<void>((resolve) => server.close(() => resolve()));
    }
  });
});
