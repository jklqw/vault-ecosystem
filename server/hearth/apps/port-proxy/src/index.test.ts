import { describe, expect, it } from "vitest";
import { getHealth, loadConfig } from "./index.js";

describe("@hearth/port-proxy skeleton", () => {
  it("loads safe private-by-default config", () => {
    const cfg = loadConfig({});
    expect(cfg.host).toBe("127.0.0.1");
    expect(cfg.port).toBe(3003);
    expect(cfg.previewDomain).toBe("preview.localhost");
    expect(cfg.defaultPublic).toBe(false);
  });

  it("rejects invalid port values", () => {
    expect(() => loadConfig({ PORT_PROXY_PORT: "0" })).toThrow("Invalid PORT_PROXY_PORT");
  });

  it("reports skeleton health status", () => {
    expect(getHealth()).toEqual({
      service: "@hearth/port-proxy",
      status: "not_configured",
      mode: "skeleton",
    });
  });
});
