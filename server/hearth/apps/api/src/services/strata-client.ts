import { readFileSync } from "node:fs";
import { request as httpRequest } from "node:http";
import type { FastifyBaseLogger } from "fastify";
import {
  StrataClient,
  StrataError,
  type Checkpoint,
  type CommitTemplateRequest,
  type CommitTemplateResponse,
  type CreateCheckpointRequest,
  type CreateSandboxRequest,
  type HealthResponse,
  type HostInfo,
  type Job,
  type JobResponse,
  type OOMHistoryResponse,
  type OwnerStatsResponse,
  type OwnerUsage,
  type PortsListResponse,
  type RequestOptions,
  type Sandbox,
  type SandboxStatsResponse,
  type SandboxUsage,
  type StrataEvent,
  type StrataImageCatalogEntry,
  type UpdateSandboxRequest,
} from "@hearth/strata-client";
import type { AppEnv } from "../config/env.js";
import { AppError } from "../lib/errors.js";

export interface StrataWrapperConfig {
  baseUrl?: string | undefined;
  socketPath?: string | undefined;
  token?: string | undefined;
  tokenFile?: string | undefined;
  timeoutMs?: number | undefined;
  fetch?: typeof globalThis.fetch | undefined;
  logger?: Pick<FastifyBaseLogger, "debug" | "info" | "warn" | "error"> | undefined;
}

export interface StrataHealthCheckResult {
  configured: boolean;
  status: "ok" | "degraded" | "unreachable" | "unconfigured";
  healthz?: HealthResponse | undefined;
  readyz?: HealthResponse | undefined;
  latencyMs?: number | undefined;
  error?: string | undefined;
}

const DEFAULT_TIMEOUT_MS = 10_000;
const DEFAULT_HEALTH_TIMEOUT_MS = 2_000;

function readBearerToken(token?: string, tokenFile?: string): string | undefined {
  if (token !== undefined) {
    const trimmed = token.trim();
    return trimmed.length > 0 ? trimmed : undefined;
  }
  if (!tokenFile) {
    return undefined;
  }
  const content = readFileSync(tokenFile, "utf8").trim();
  if (!content) {
    throw new Error("STRATA_TOKEN_FILE is empty");
  }
  return content;
}

/**
 * Zero-dependency fetch adapter over a local Unix domain socket (`node:http`)
 * so `apps/api` can speak to `stratad` without Docker or extra HTTP clients.
 */
export function createUnixSocketFetch(socketPath: string): typeof globalThis.fetch {
  return async (input, init) => {
    const rawUrl =
      typeof input === "string" ? input : input instanceof URL ? input.href : input.url;
    const parsed = new URL(rawUrl);
    const path = `${parsed.pathname}${parsed.search}`;

    const headers: Record<string, string> = {};
    if (init?.headers) {
      if (init.headers instanceof Headers) {
        init.headers.forEach((value, key) => {
          headers[key] = value;
        });
      } else if (Array.isArray(init.headers)) {
        for (const [key, value] of init.headers) {
          if (key !== undefined && value !== undefined) {
            headers[key] = value;
          }
        }
      } else {
        Object.assign(headers, init.headers);
      }
    }

    return new Promise<Response>((resolve, reject) => {
      const req = httpRequest(
        {
          socketPath,
          path,
          method: init?.method ?? "GET",
          headers,
          ...(init?.signal ? { signal: init.signal } : {}),
        },
        (res) => {
          const responseHeaders = new Headers();
          for (const [k, v] of Object.entries(res.headers)) {
            if (Array.isArray(v)) {
              for (const item of v) responseHeaders.append(k, item);
            } else if (v !== undefined) {
              responseHeaders.set(k, v);
            }
          }

          const stream = new ReadableStream<Uint8Array>({
            start(controller) {
              res.on("data", (chunk: Buffer) => {
                controller.enqueue(new Uint8Array(chunk));
              });
              res.on("end", () => controller.close());
              res.on("error", (err) => controller.error(err));
            },
            cancel() {
              res.destroy();
            },
          });

          const status = res.statusCode ?? 502;
          const body = status === 204 || status === 304 ? null : stream;
          resolve(
            new Response(body, {
              status,
              statusText: res.statusMessage ?? "",
              headers: responseHeaders,
            }),
          );
        },
      );

      req.on("error", reject);

      if (init?.body !== undefined && init.body !== null) {
        if (typeof init.body === "string") {
          req.write(init.body);
        } else if (init.body instanceof Uint8Array) {
          req.write(init.body);
        } else if (init.body instanceof ArrayBuffer) {
          req.write(Buffer.from(init.body));
        } else {
          req.destroy(new Error("Unsupported request body type for Unix socket fetch"));
          return;
        }
      }
      req.end();
    });
  };
}

/**
 * Redacts any bearer token or authorization material before logging/returning errors.
 */
function redactErrorMessage(message: string, token?: string): string {
  let safe = message.replace(/Bearer\s+\S+/gi, "Bearer [redacted]");
  if (token && token.length >= 4) {
    safe = safe.split(token).join("[redacted]");
  }
  return safe;
}

/**
 * Maps upstream Strata HTTP errors into Hearth canonical `AppError` instances.
 * Never leaks authorization headers or bearer token material.
 */
export function mapStrataError(err: unknown, secretToken?: string): AppError {
  if (err instanceof AppError) {
    return err;
  }

  if (err instanceof StrataError) {
    const safeMessage = redactErrorMessage(err.message, secretToken);
    const detailsObj =
      err.details && typeof err.details === "object"
        ? (err.details as Record<string, unknown>)
        : undefined;

    if (err.status === 409 && err.code === "capacity_exceeded") {
      return AppError.conflict("capacity_exceeded", safeMessage, {
        candidates: Array.isArray(detailsObj?.candidates) ? detailsObj.candidates : [],
        retryAfter: err.retryAfter,
        requestId: err.requestId,
        ...(detailsObj?.resource !== undefined ? { resource: detailsObj.resource } : {}),
      });
    }

    if (err.status === 409 && err.code === "hydrate_required") {
      return AppError.conflict("hydrate_required", safeMessage, {
        requestId: err.requestId,
      });
    }

    if (err.status === 429 || err.code === "rate_limited") {
      return new AppError(429, "rate_limited", safeMessage, {
        retryAfter: err.retryAfter,
        requestId: err.requestId,
      });
    }

    if (err.status === 507 || err.code === "quota_exceeded") {
      return new AppError(507, "quota_exceeded", safeMessage, {
        requestId: err.requestId,
      });
    }

    return new AppError(err.status >= 400 && err.status < 600 ? err.status : 502, err.code, safeMessage, {
      ...(err.details !== undefined ? { details: err.details } : {}),
      ...(err.requestId !== undefined ? { requestId: err.requestId } : {}),
    });
  }

  if (err instanceof Error && (err.name === "TimeoutError" || err.name === "AbortError")) {
    return new AppError(504, "strata_timeout", "Strata control-plane request timed out");
  }

  const raw = err instanceof Error ? err.message : "Unknown Strata error";
  return new AppError(502, "strata_unavailable", redactErrorMessage(raw, secretToken));
}

function composeTimeoutSignal(timeoutMs: number, caller?: AbortSignal): AbortSignal {
  const timeout = AbortSignal.timeout(timeoutMs);
  if (!caller) return timeout;
  return AbortSignal.any([caller, timeout]);
}

export class HearthStrataClient {
  private readonly raw: StrataClient;
  private readonly timeoutMs: number;
  private readonly baseUrl: string;
  private readonly fetchImpl: typeof globalThis.fetch;
  private readonly token?: string | undefined;
  private readonly socketPath?: string | undefined;
  private readonly logger?: Pick<FastifyBaseLogger, "debug" | "info" | "warn" | "error"> | undefined;

  constructor(config: StrataWrapperConfig) {
    if (!config.baseUrl && !config.socketPath) {
      throw new Error("Strata client requires STRATA_BASE_URL or STRATA_SOCKET_PATH");
    }

    this.token = readBearerToken(config.token, config.tokenFile);
    this.socketPath = config.socketPath;
    this.timeoutMs = config.timeoutMs ?? DEFAULT_TIMEOUT_MS;
    this.logger = config.logger;

    this.baseUrl = (config.baseUrl ?? "http://localhost").replace(/\/+$/, "");
    this.fetchImpl =
      config.fetch ??
      (config.socketPath ? createUnixSocketFetch(config.socketPath) : globalThis.fetch);

    this.raw = new StrataClient({
      baseUrl: this.baseUrl,
      ...(this.token ? { token: this.token } : {}),
      fetch: this.fetchImpl,
    });
  }

  private withTimeout(opts?: RequestOptions, overrideMs?: number): RequestOptions {
    return {
      ...opts,
      signal: composeTimeoutSignal(overrideMs ?? this.timeoutMs, opts?.signal),
    };
  }

  private async run<T>(op: string, fn: () => Promise<T>): Promise<T> {
    const start = Date.now();
    try {
      const result = await fn();
      this.logger?.debug({ op, durationMs: Date.now() - start }, "strata request ok");
      return result;
    } catch (err) {
      const mapped = mapStrataError(err, this.token);
      this.logger?.warn(
        {
          op,
          status: mapped.statusCode,
          code: mapped.code,
          durationMs: Date.now() - start,
        },
        "strata request failed",
      );
      throw mapped;
    }
  }

  healthz(timeoutMs?: number, opts?: RequestOptions): Promise<HealthResponse> {
    return this.run("healthz", () => this.raw.healthz(this.withTimeout(opts, timeoutMs)));
  }

  readyz(timeoutMs?: number, opts?: RequestOptions): Promise<HealthResponse> {
    return this.run("readyz", () => this.raw.readyz(this.withTimeout(opts, timeoutMs)));
  }

  host(opts?: RequestOptions): Promise<HostInfo> {
    return this.run("host", () => this.raw.host(this.withTimeout(opts)));
  }

  listSandboxes(owner?: string, opts?: RequestOptions): Promise<Sandbox[]> {
    return this.run("listSandboxes", () => this.raw.listSandboxes(owner, this.withTimeout(opts)));
  }

  getSandbox(id: string, opts?: RequestOptions): Promise<Sandbox> {
    return this.run("getSandbox", () => this.raw.getSandbox(id, this.withTimeout(opts)));
  }

  createSandbox(req: CreateSandboxRequest, opts?: RequestOptions): Promise<Sandbox> {
    return this.run("createSandbox", () => this.raw.createSandbox(req, this.withTimeout(opts)));
  }

  updateSandbox(id: string, req: UpdateSandboxRequest, opts?: RequestOptions): Promise<Sandbox> {
    return this.run("updateSandbox", () => this.raw.updateSandbox(id, req, this.withTimeout(opts)));
  }

  deleteSandbox(id: string, purge = false, opts?: RequestOptions): Promise<Sandbox> {
    return this.run("deleteSandbox", () =>
      this.raw.deleteSandbox(id, purge, this.withTimeout(opts)),
    );
  }

  startSandbox(id: string, opts?: RequestOptions): Promise<Sandbox> {
    return this.run("startSandbox", () => this.raw.startSandbox(id, this.withTimeout(opts)));
  }

  stopSandbox(id: string, opts?: RequestOptions): Promise<Sandbox> {
    return this.run("stopSandbox", () => this.raw.stopSandbox(id, this.withTimeout(opts)));
  }

  restartSandbox(id: string, opts?: RequestOptions): Promise<Sandbox> {
    return this.run("restartSandbox", () => this.raw.restartSandbox(id, this.withTimeout(opts)));
  }

  pauseSandbox(id: string, opts?: RequestOptions): Promise<Sandbox> {
    return this.run("pauseSandbox", () => this.raw.pauseSandbox(id, this.withTimeout(opts)));
  }

  resumeSandbox(id: string, opts?: RequestOptions): Promise<Sandbox> {
    return this.run("resumeSandbox", () => this.raw.resumeSandbox(id, this.withTimeout(opts)));
  }

  evictSandbox(id: string, opts?: RequestOptions): Promise<Sandbox> {
    return this.run("evictSandbox", () => this.raw.evictSandbox(id, this.withTimeout(opts)));
  }

  hydrateSandbox(id: string, opts?: RequestOptions): Promise<Sandbox> {
    return this.run("hydrateSandbox", () => this.raw.hydrateSandbox(id, this.withTimeout(opts)));
  }

  getSandboxStats(
    id: string,
    history = false,
    opts?: RequestOptions,
  ): Promise<SandboxStatsResponse> {
    return this.run("getSandboxStats", () =>
      this.raw.getSandboxStats(id, history, this.withTimeout(opts)),
    );
  }

  listStats(owner?: string, opts?: RequestOptions): Promise<OwnerStatsResponse> {
    return this.run("listStats", () => this.raw.listStats(owner, this.withTimeout(opts)));
  }

  getSandboxUsage(id: string, opts?: RequestOptions): Promise<SandboxUsage> {
    return this.run("getSandboxUsage", () => this.raw.getSandboxUsage(id, this.withTimeout(opts)));
  }

  getOwnerUsage(owner: string, opts?: RequestOptions): Promise<OwnerUsage> {
    return this.run("getOwnerUsage", () => this.raw.getOwnerUsage(owner, this.withTimeout(opts)));
  }

  listOOMEvents(id: string, opts?: RequestOptions): Promise<OOMHistoryResponse> {
    return this.run("listOOMEvents", () => this.raw.listOOMEvents(id, this.withTimeout(opts)));
  }

  listCheckpoints(sandboxId: string, opts?: RequestOptions): Promise<Checkpoint[]> {
    return this.run("listCheckpoints", () =>
      this.raw.listCheckpoints(sandboxId, this.withTimeout(opts)),
    );
  }

  createCheckpoint(
    sandboxId: string,
    req: CreateCheckpointRequest,
    opts?: RequestOptions,
  ): Promise<JobResponse> {
    return this.run("createCheckpoint", () =>
      this.raw.createCheckpoint(sandboxId, req, this.withTimeout(opts)),
    );
  }

  restoreCheckpoint(
    sandboxId: string,
    checkpointId: string,
    opts?: RequestOptions,
  ): Promise<JobResponse> {
    return this.run("restoreCheckpoint", () =>
      this.raw.restoreCheckpoint(sandboxId, checkpointId, this.withTimeout(opts)),
    );
  }

  deleteCheckpoint(
    sandboxId: string,
    checkpointId: string,
    opts?: RequestOptions,
  ): Promise<void> {
    return this.run("deleteCheckpoint", () =>
      this.raw.deleteCheckpoint(sandboxId, checkpointId, this.withTimeout(opts)),
    );
  }

  cloneSandbox(
    sandboxId: string,
    req: { owner_id: string; name: string; checkpoint_id?: string | undefined },
    opts?: RequestOptions,
  ): Promise<Sandbox> {
    return this.run("cloneSandbox", () =>
      this.raw.cloneSandbox(sandboxId, req, this.withTimeout(opts)),
    );
  }

  diffSandbox(sandboxId: string, against?: string, opts?: RequestOptions): Promise<unknown> {
    return this.run("diffSandbox", () =>
      this.raw.diffSandbox(sandboxId, against, this.withTimeout(opts)),
    );
  }

  getJob(jobId: string, opts?: RequestOptions): Promise<Job> {
    return this.run("getJob", () => this.raw.getJob(jobId, this.withTimeout(opts)));
  }

  cancelJob(jobId: string, opts?: RequestOptions): Promise<Job> {
    return this.run("cancelJob", () => this.raw.cancelJob(jobId, this.withTimeout(opts)));
  }

  listImages(opts?: RequestOptions): Promise<StrataImageCatalogEntry[]> {
    return this.run("listImages", () => this.raw.listImages(this.withTimeout(opts)));
  }

  commitTemplate(
    sandboxId: string,
    req: CommitTemplateRequest,
    opts?: RequestOptions,
  ): Promise<CommitTemplateResponse> {
    return this.run("commitTemplate", () =>
      this.raw.commitTemplate(sandboxId, req, this.withTimeout(opts)),
    );
  }

  deleteImage(idOrRef: string, opts?: RequestOptions): Promise<unknown> {
    return this.run("deleteImage", () => this.raw.deleteImage(idOrRef, this.withTimeout(opts)));
  }

  terminalURL(sandboxId: string): string {
    return this.raw.terminalURL(sandboxId);
  }

  /**
   * Builds the upstream Strata OpenAPI v1.0.0 WebSocket terminal URL
   * (`GET /v1/sandboxes/{id}/terminal`), supporting Unix sockets when configured.
   */
  terminalConnectURL(
    sandboxId: string,
    params?: {
      cols?: number | undefined;
      rows?: number | undefined;
      user?: string | undefined;
      cwd?: string | undefined;
      term?: string | undefined;
      sessionId?: string | undefined;
    },
  ): string {
    const qs = new URLSearchParams();
    if (params?.cols !== undefined) qs.set("cols", String(params.cols));
    if (params?.rows !== undefined) qs.set("rows", String(params.rows));
    if (params?.user) qs.set("user", params.user);
    if (params?.cwd) qs.set("cwd", params.cwd);
    if (params?.term) qs.set("term", params.term);
    if (params?.sessionId) qs.set("session_id", params.sessionId);
    const suffix = qs.toString() ? `?${qs.toString()}` : "";
    if (this.socketPath) {
      return `ws+unix://${this.socketPath}:/v1/sandboxes/${encodeURIComponent(sandboxId)}/terminal${suffix}`;
    }
    return `${this.raw.terminalURL(sandboxId)}${suffix}`;
  }

  /** Returns upstream auth headers for WebSocket upgrades. Never log the returned value. */
  getTerminalAuthHeaders(): Record<string, string> {
    return this.token ? { Authorization: `Bearer ${this.token}` } : {};
  }

  async rawFetch(path: string, init: RequestInit = {}): Promise<Response> {
    const headers: Record<string, string> = {
      ...this.getTerminalAuthHeaders(),
    };
    if (init.headers) {
      if (init.headers instanceof Headers) {
        init.headers.forEach((v, k) => {
          headers[k] = v;
        });
      } else if (Array.isArray(init.headers)) {
        for (const [k, v] of init.headers) {
          if (k !== undefined && v !== undefined) headers[k] = v;
        }
      } else {
        Object.assign(headers, init.headers);
      }
    }
    return this.fetchImpl(`${this.baseUrl}${path}`, {
      ...init,
      headers,
      signal: init.signal ?? AbortSignal.timeout(this.timeoutMs),
    });
  }

  portTunnelURL(sandboxId: string, port: number): string {
    return this.raw.portTunnelURL(sandboxId, port);
  }

  listSandboxPorts(sandboxId: string, opts?: RequestOptions): Promise<PortsListResponse> {
    return this.run("listSandboxPorts", () =>
      this.raw.listSandboxPorts(sandboxId, this.withTimeout(opts)),
    );
  }

  streamEvents(params?: {
    owner?: string | undefined;
    sandboxId?: string | undefined;
    lastEventId?: string | undefined;
    signal?: AbortSignal | undefined;
  }): AsyncGenerator<StrataEvent> {
    return this.raw.streamEvents(params);
  }
}

export function createStrataClientFromEnv(
  env: Pick<
    AppEnv,
    "STRATA_BASE_URL" | "STRATA_SOCKET_PATH" | "STRATA_TOKEN_FILE" | "STRATA_REQUEST_TIMEOUT_MS"
  >,
  logger?: Pick<FastifyBaseLogger, "debug" | "info" | "warn" | "error">,
): HearthStrataClient | undefined {
  if (!env.STRATA_BASE_URL && !env.STRATA_SOCKET_PATH) {
    return undefined;
  }
  return new HearthStrataClient({
    baseUrl: env.STRATA_BASE_URL,
    socketPath: env.STRATA_SOCKET_PATH,
    tokenFile: env.STRATA_TOKEN_FILE,
    timeoutMs: env.STRATA_REQUEST_TIMEOUT_MS,
    logger,
  });
}

export async function checkStrataHealth(
  client: Pick<HearthStrataClient, "healthz" | "readyz"> | undefined,
  timeoutMs = DEFAULT_HEALTH_TIMEOUT_MS,
): Promise<StrataHealthCheckResult> {
  if (!client) {
    return { configured: false, status: "unconfigured" };
  }
  const start = Date.now();
  try {
    const [healthz, readyz] = await Promise.all([
      client.healthz(timeoutMs),
      client.readyz(timeoutMs),
    ]);
    const isHealthy = healthz.status === "ok";
    const isReady = readyz.status === "ok" || readyz.status === "ready";
    return {
      configured: true,
      status: isHealthy && isReady ? "ok" : "degraded",
      healthz,
      readyz,
      latencyMs: Date.now() - start,
    };
  } catch (err) {
    const mapped = mapStrataError(err);
    return {
      configured: true,
      status: mapped.statusCode >= 500 || mapped.statusCode === 502 ? "unreachable" : "degraded",
      latencyMs: Date.now() - start,
      error: mapped.code,
    };
  }
}
