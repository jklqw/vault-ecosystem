export * from "./lock.js";
export * from "./state.js";
export * from "./clients.js";
export * from "./security.js";
export * from "./conflict.js";
export * from "./hydrate.js";
export * from "./flush.js";
export * from "./live-sync.js";
export * from "./logger.js";
export * from "./ops.js";

export interface SyncWorkerConfig {
  strataBaseUrl: string;
  driveApiUrl: string;
  redisUrl: string;
  followSymlinks: false;
}

export interface ServiceHealth {
  service: "@hearth/sync-worker";
  status: "ready" | "not_configured";
  mode: "skeleton";
}

export function loadConfig(env: NodeJS.ProcessEnv = process.env): SyncWorkerConfig {
  return {
    strataBaseUrl: env.STRATA_BASE_URL ?? "http://127.0.0.1:8080",
    driveApiUrl: env.DRIVE_API_URL ?? "http://127.0.0.1:8000",
    redisUrl: env.REDIS_URL ?? "redis://127.0.0.1:6379",
    followSymlinks: false,
  };
}

export function getHealth(): ServiceHealth {
  return {
    service: "@hearth/sync-worker",
    status: "not_configured",
    mode: "skeleton",
  };
}
