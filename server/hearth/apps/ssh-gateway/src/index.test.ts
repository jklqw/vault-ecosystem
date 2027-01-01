import { describe, expect, it } from "vitest";
import { getHealth, loadConfig } from "./index.js";

describe("@hearth/ssh-gateway skeleton", () => {
  it("loads safe defaults with password and forwarding hard-disabled", () => {
    const cfg = loadConfig({});
    expect(cfg.host).toBe("127.0.0.1");
    expect(cfg.port).toBe(2222);
    expect(cfg.allowPasswordAuth).toBe(false);
    expect(cfg.allowPortForwarding).toBe(false);
    expect(cfg.allowAgentForwarding).toBe(false);
    expect(cfg.allowX11Forwarding).toBe(false);
  });

  it("rejects invalid port values", () => {
    expect(() => loadConfig({ SSH_GATEWAY_PORT: "99999" })).toThrow("Invalid SSH_GATEWAY_PORT");
  });

  it("reports skeleton health status", () => {
    expect(getHealth()).toEqual({
      service: "@hearth/ssh-gateway",
      status: "not_configured",
      mode: "skeleton",
    });
  });
});
