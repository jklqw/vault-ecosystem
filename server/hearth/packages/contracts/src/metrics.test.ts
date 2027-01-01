import { describe, expect, it } from "vitest";
import { createHearthMetrics, PrometheusRegistry } from "./metrics.js";

describe("PrometheusRegistry & HearthMetrics (H053)", () => {
  it("formats counters, histograms, and escapes label values in v0.0.4 exposition format", () => {
    const metrics = createHearthMetrics();
    metrics.recordHttpRequest("api", "get", 200);
    metrics.recordHttpRequest("api", "GET", 200);
    metrics.recordSandboxWake("leader", 0.42);
    metrics.recordSyncOperation("hydrate", "ok");
    metrics.recordSshAuth("accepted");
    metrics.recordProxyRequest("private", 401);

    const out = metrics.render();
    expect(out).toContain("# TYPE hearth_http_requests_total counter");
    expect(out).toContain('hearth_http_requests_total{method="GET",service="api",status="200"} 2');
    expect(out).toContain('hearth_sandbox_wake_total{outcome="leader"} 1');
    expect(out).toContain("# TYPE hearth_sandbox_wake_duration_seconds histogram");
    expect(out).toContain('hearth_sandbox_wake_duration_seconds_bucket{le="0.5"} 1');
    expect(out).toContain('hearth_sandbox_wake_duration_seconds_bucket{le="0.25"} 0');
    expect(out).toContain('hearth_sandbox_wake_duration_seconds_bucket{le="+Inf"} 1');
    expect(out).toContain("hearth_sandbox_wake_duration_seconds_count 1");
    expect(out).toContain('hearth_sync_operations_total{op="hydrate",outcome="ok"} 1');
    expect(out).toContain('hearth_ssh_auth_total{outcome="accepted"} 1');
    expect(out).toContain('hearth_proxy_requests_total{status="401",visibility="private"} 1');
    expect(out.endsWith("\n")).toBe(true);

    const reg = new PrometheusRegistry();
    reg.incCounter("test_escape_total", "Escape check.", { msg: 'a"b\\c\nd' });
    expect(reg.render()).toContain('test_escape_total{msg="a\\"b\\\\c\\nd"} 1');
  });
});
