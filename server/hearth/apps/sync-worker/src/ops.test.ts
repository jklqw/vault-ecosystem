import type { AddressInfo } from "node:net";
import { describe, expect, it } from "vitest";
import { createSyncOpsServer, SyncWorkerMetrics } from "./ops.js";

describe("sync-worker ops server (H053)", () => {
  it("serves /healthz, /readyz, and /metrics", async () => {
    const metrics = new SyncWorkerMetrics();
    metrics.recordOperation("hydrate", "ok");
    metrics.recordOperation("flush", "conflict");

    const server = createSyncOpsServer({ metrics, isReady: () => true });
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
      expect(text).toContain('hearth_sync_operations_total{op="hydrate",outcome="ok"} 1');
      expect(text).toContain('hearth_sync_operations_total{op="flush",outcome="conflict"} 1');
      expect(text).toContain('service="sync-worker"');
    } finally {
      await new Promise<void>((resolve) => server.close(() => resolve()));
    }
  });
});
