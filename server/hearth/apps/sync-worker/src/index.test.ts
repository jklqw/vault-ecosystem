import { Writable } from "node:stream";
import { describe, expect, it } from "vitest";
import { createSyncLogger, getHealth, loadConfig, REDACT_CENSOR } from "./index.js";

describe("@hearth/sync-worker skeleton", () => {
  it("loads defaults with symlink following disabled", () => {
    const cfg = loadConfig({});
    expect(cfg.strataBaseUrl).toBe("http://127.0.0.1:8080");
    expect(cfg.driveApiUrl).toBe("http://127.0.0.1:8000");
    expect(cfg.followSymlinks).toBe(false);
  });

  it("reports skeleton health status", () => {
    expect(getHealth()).toEqual({
      service: "@hearth/sync-worker",
      status: "not_configured",
      mode: "skeleton",
    });
  });

  it("redacts tokens, secrets, headers, and derived keys in structured logs", () => {
    let output = "";
    const dest = new Writable({
      write(chunk: Buffer, _enc, cb) {
        output += chunk.toString("utf8");
        cb();
      },
    });
    const logger = createSyncLogger({ destination: dest });
    logger.info(
      {
        authorization: "Bearer sync-canary-1234",
        token: "sync-token-5678",
        key: "sync-key-9012",
        safe: "sync-ok",
      },
      "sync check",
    );
    expect(output).not.toContain("sync-canary-1234");
    expect(output).not.toContain("sync-token-5678");
    expect(output).not.toContain("sync-key-9012");
    expect(output).toContain(REDACT_CENSOR);
    expect(output).toContain("sync-ok");
  });
});
