// Mirrored from @strata/client v0.1.0 (../strata/clients/ts/src/client.ts).
// Adapted for Hearth's strict tsconfig (exactOptionalPropertyTypes: true).

import type {
  Checkpoint,
  CommitTemplateRequest,
  CommitTemplateResponse,
  CreateCheckpointRequest,
  CreateSandboxRequest,
  ErrorEnvelope,
  HealthResponse,
  HostInfo,
  Job,
  JobResponse,
  OOMHistoryResponse,
  OwnerStatsResponse,
  OwnerUsage,
  PortsListResponse,
  Sandbox,
  SandboxStatsResponse,
  SandboxUsage,
  StrataClientOptions,
  StrataEvent,
  StrataImageCatalogEntry,
  StrataImageListResponse,
  UpdateSandboxRequest,
} from "./types.js";

export class StrataError extends Error {
  public readonly status: number;
  public readonly code: string;
  public readonly details?: unknown;
  public readonly requestId?: string | undefined;
  public readonly retryAfter?: number | undefined;

  constructor(status: number, body: ErrorEnvelope, retryAfter?: number) {
    super(
      body.request_id
        ? `strata api ${status} (${body.code}): ${body.message} [request_id=${body.request_id}]`
        : `strata api ${status} (${body.code}): ${body.message}`,
    );
    this.name = "StrataError";
    this.status = status;
    this.code = body.code;
    this.details = body.details;
    this.requestId = body.request_id;
    this.retryAfter = retryAfter;
  }
}

export interface RequestOptions {
  idempotencyKey?: string | undefined;
  signal?: AbortSignal | undefined;
  headers?: Record<string, string> | undefined;
}

export class StrataClient {
  private readonly baseUrl: string;
  private readonly token?: string | undefined;
  private readonly fetchImpl: typeof globalThis.fetch;
  private readonly defaultHeaders: Record<string, string>;

  constructor(opts: StrataClientOptions) {
    if (!opts.baseUrl) {
      throw new Error("StrataClient requires baseUrl");
    }
    this.baseUrl = opts.baseUrl.replace(/\/+$/, "");
    this.token = opts.token;
    this.fetchImpl = opts.fetch ?? globalThis.fetch;
    this.defaultHeaders = { ...(opts.headers ?? {}) };
  }

  private buildHeaders(extra?: RequestOptions): Record<string, string> {
    const h: Record<string, string> = {
      Accept: "application/json",
      ...this.defaultHeaders,
      ...(extra?.headers ?? {}),
    };
    if (this.token) {
      h.Authorization = `Bearer ${this.token}`;
    }
    if (extra?.idempotencyKey) {
      h["Idempotency-Key"] = extra.idempotencyKey;
    }
    return h;
  }

  async requestJSON<T>(
    method: string,
    path: string,
    body?: unknown,
    opts?: RequestOptions,
  ): Promise<T> {
    const headers = this.buildHeaders(opts);
    const init: RequestInit = {
      method,
      headers,
    };
    if (body !== undefined) {
      headers["Content-Type"] = "application/json";
      init.body = JSON.stringify(body);
    }
    if (opts?.signal !== undefined) {
      init.signal = opts.signal;
    }
    const res = await this.fetchImpl(`${this.baseUrl}${path}`, init);
    if (!res.ok) {
      let errBody: ErrorEnvelope = {
        code: "http_error",
        message: res.statusText || `HTTP ${res.status}`,
      };
      try {
        const parsed = (await res.json()) as Partial<ErrorEnvelope>;
        if (parsed && typeof parsed.code === "string") {
          errBody = {
            code: parsed.code,
            message: parsed.message ?? errBody.message,
            details: parsed.details,
            request_id: parsed.request_id,
          };
        }
      } catch {
        // Keep fallback envelope when response body is not JSON.
      }
      const rawRetryAfter = res.headers.get("retry-after");
      let retryAfter: number | undefined;
      if (rawRetryAfter !== null) {
        const parsedSeconds = Number(rawRetryAfter);
        if (Number.isFinite(parsedSeconds) && parsedSeconds >= 0) {
          retryAfter = parsedSeconds;
        }
      }
      if (retryAfter === undefined && errBody.details && typeof errBody.details === "object") {
        const candidate = (errBody.details as { retry_after?: unknown }).retry_after;
        if (typeof candidate === "number" && Number.isFinite(candidate) && candidate >= 0) {
          retryAfter = candidate;
        }
      }
      throw new StrataError(res.status, errBody, retryAfter);
    }
    if (res.status === 204) {
      return undefined as T;
    }
    return (await res.json()) as T;
  }

  healthz(opts?: RequestOptions): Promise<HealthResponse> {
    return this.requestJSON("GET", "/healthz", undefined, opts);
  }

  readyz(opts?: RequestOptions): Promise<HealthResponse> {
    return this.requestJSON("GET", "/readyz", undefined, opts);
  }

  host(opts?: RequestOptions): Promise<HostInfo> {
    return this.requestJSON("GET", "/v1/host", undefined, opts);
  }

  listSandboxes(owner?: string, opts?: RequestOptions): Promise<Sandbox[]> {
    const qs = owner ? `?owner=${encodeURIComponent(owner)}` : "";
    return this.requestJSON("GET", `/v1/sandboxes${qs}`, undefined, opts);
  }

  getSandbox(id: string, opts?: RequestOptions): Promise<Sandbox> {
    return this.requestJSON("GET", `/v1/sandboxes/${encodeURIComponent(id)}`, undefined, opts);
  }

  createSandbox(req: CreateSandboxRequest, opts?: RequestOptions): Promise<Sandbox> {
    return this.requestJSON("POST", "/v1/sandboxes", req, opts);
  }

  updateSandbox(id: string, req: UpdateSandboxRequest, opts?: RequestOptions): Promise<Sandbox> {
    return this.requestJSON("PATCH", `/v1/sandboxes/${encodeURIComponent(id)}`, req, opts);
  }

  deleteSandbox(id: string, purge = false, opts?: RequestOptions): Promise<Sandbox> {
    const qs = purge ? "?purge=true" : "";
    return this.requestJSON(
      "DELETE",
      `/v1/sandboxes/${encodeURIComponent(id)}${qs}`,
      undefined,
      opts,
    );
  }

  startSandbox(id: string, opts?: RequestOptions): Promise<Sandbox> {
    return this.requestJSON(
      "POST",
      `/v1/sandboxes/${encodeURIComponent(id)}:start`,
      undefined,
      opts,
    );
  }

  stopSandbox(id: string, opts?: RequestOptions): Promise<Sandbox> {
    return this.requestJSON(
      "POST",
      `/v1/sandboxes/${encodeURIComponent(id)}:stop`,
      undefined,
      opts,
    );
  }

  restartSandbox(id: string, opts?: RequestOptions): Promise<Sandbox> {
    return this.requestJSON(
      "POST",
      `/v1/sandboxes/${encodeURIComponent(id)}:restart`,
      undefined,
      opts,
    );
  }

  pauseSandbox(id: string, opts?: RequestOptions): Promise<Sandbox> {
    return this.requestJSON(
      "POST",
      `/v1/sandboxes/${encodeURIComponent(id)}:pause`,
      undefined,
      opts,
    );
  }

  resumeSandbox(id: string, opts?: RequestOptions): Promise<Sandbox> {
    return this.requestJSON(
      "POST",
      `/v1/sandboxes/${encodeURIComponent(id)}:resume`,
      undefined,
      opts,
    );
  }

  evictSandbox(id: string, opts?: RequestOptions): Promise<Sandbox> {
    return this.requestJSON(
      "POST",
      `/v1/sandboxes/${encodeURIComponent(id)}:evict`,
      undefined,
      opts,
    );
  }

  hydrateSandbox(id: string, opts?: RequestOptions): Promise<Sandbox> {
    return this.requestJSON(
      "POST",
      `/v1/sandboxes/${encodeURIComponent(id)}:hydrate`,
      undefined,
      opts,
    );
  }

  getSandboxStats(
    id: string,
    history = false,
    opts?: RequestOptions,
  ): Promise<SandboxStatsResponse> {
    const qs = history ? "?history=true" : "";
    return this.requestJSON(
      "GET",
      `/v1/sandboxes/${encodeURIComponent(id)}/stats${qs}`,
      undefined,
      opts,
    );
  }

  listStats(owner?: string, opts?: RequestOptions): Promise<OwnerStatsResponse> {
    const qs = owner ? `?owner=${encodeURIComponent(owner)}` : "";
    return this.requestJSON("GET", `/v1/stats${qs}`, undefined, opts);
  }

  getSandboxUsage(id: string, opts?: RequestOptions): Promise<SandboxUsage> {
    return this.requestJSON(
      "GET",
      `/v1/sandboxes/${encodeURIComponent(id)}/usage`,
      undefined,
      opts,
    );
  }

  getOwnerUsage(owner: string, opts?: RequestOptions): Promise<OwnerUsage> {
    return this.requestJSON(
      "GET",
      `/v1/owners/${encodeURIComponent(owner)}/usage`,
      undefined,
      opts,
    );
  }

  listOOMEvents(id: string, opts?: RequestOptions): Promise<OOMHistoryResponse> {
    return this.requestJSON("GET", `/v1/sandboxes/${encodeURIComponent(id)}/oom`, undefined, opts);
  }

  listCheckpoints(sandboxId: string, opts?: RequestOptions): Promise<Checkpoint[]> {
    return this.requestJSON(
      "GET",
      `/v1/sandboxes/${encodeURIComponent(sandboxId)}/checkpoints`,
      undefined,
      opts,
    );
  }

  createCheckpoint(
    sandboxId: string,
    req: CreateCheckpointRequest,
    opts?: RequestOptions,
  ): Promise<JobResponse> {
    return this.requestJSON(
      "POST",
      `/v1/sandboxes/${encodeURIComponent(sandboxId)}/checkpoints`,
      req,
      opts,
    );
  }

  restoreCheckpoint(
    sandboxId: string,
    checkpointId: string,
    opts?: RequestOptions,
  ): Promise<JobResponse> {
    return this.requestJSON(
      "POST",
      `/v1/sandboxes/${encodeURIComponent(sandboxId)}/checkpoints/${encodeURIComponent(checkpointId)}:restore`,
      undefined,
      opts,
    );
  }

  deleteCheckpoint(
    sandboxId: string,
    checkpointId: string,
    opts?: RequestOptions,
  ): Promise<void> {
    return this.requestJSON(
      "DELETE",
      `/v1/sandboxes/${encodeURIComponent(sandboxId)}/checkpoints/${encodeURIComponent(checkpointId)}`,
      undefined,
      opts,
    );
  }

  cloneSandbox(
    sandboxId: string,
    req: { owner_id: string; name: string; checkpoint_id?: string | undefined },
    opts?: RequestOptions,
  ): Promise<Sandbox> {
    return this.requestJSON(
      "POST",
      `/v1/sandboxes/${encodeURIComponent(sandboxId)}:clone`,
      req,
      opts,
    );
  }

  diffSandbox(
    sandboxId: string,
    against?: string,
    opts?: RequestOptions,
  ): Promise<unknown> {
    const qs = against ? `?against=${encodeURIComponent(against)}` : "";
    return this.requestJSON(
      "GET",
      `/v1/sandboxes/${encodeURIComponent(sandboxId)}/diff${qs}`,
      undefined,
      opts,
    );
  }

  getJob(jobId: string, opts?: RequestOptions): Promise<Job> {
    return this.requestJSON("GET", `/v1/jobs/${encodeURIComponent(jobId)}`, undefined, opts);
  }

  cancelJob(jobId: string, opts?: RequestOptions): Promise<Job> {
    return this.requestJSON(
      "POST",
      `/v1/jobs/${encodeURIComponent(jobId)}:cancel`,
      undefined,
      opts,
    );
  }

  terminalURL(sandboxId: string): string {
    const wsBase = this.baseUrl.replace(/^http/, "ws");
    return `${wsBase}/v1/sandboxes/${encodeURIComponent(sandboxId)}/terminal`;
  }

  portTunnelURL(sandboxId: string, port: number): string {
    const wsBase = this.baseUrl.replace(/^http/, "ws");
    return `${wsBase}/v1/sandboxes/${encodeURIComponent(sandboxId)}/ports/${port}/tunnel`;
  }

  listSandboxPorts(sandboxId: string, opts?: RequestOptions): Promise<PortsListResponse> {
    return this.requestJSON(
      "GET",
      `/v1/sandboxes/${encodeURIComponent(sandboxId)}/ports`,
      undefined,
      opts,
    );
  }

  async *streamEvents(params?: {
    owner?: string | undefined;
    sandboxId?: string | undefined;
    lastEventId?: string | undefined;
    signal?: AbortSignal | undefined;
  }): AsyncGenerator<StrataEvent> {
    const q = new URLSearchParams();
    if (params?.owner) q.set("owner", params.owner);
    if (params?.sandboxId) q.set("sandbox_id", params.sandboxId);
    const qs = q.toString() ? `?${q.toString()}` : "";
    const headers: Record<string, string> = { Accept: "text/event-stream" };
    if (params?.lastEventId) {
      headers["Last-Event-ID"] = params.lastEventId;
    }
    const init: RequestInit = {
      method: "GET",
      headers: this.buildHeaders({ headers }),
    };
    if (params?.signal !== undefined) {
      init.signal = params.signal;
    }
    const res = await this.fetchImpl(`${this.baseUrl}/v1/events${qs}`, init);
    if (!res.ok || !res.body) {
      throw new StrataError(res.status, {
        code: "stream_error",
        message: `SSE failed: ${res.status}`,
      });
    }
    const reader = res.body.getReader();
    const decoder = new TextDecoder();
    const signal = params?.signal;
    const onAbort = () => {
      void reader.cancel().catch(() => {});
    };
    if (signal) {
      if (signal.aborted) {
        onAbort();
      } else {
        signal.addEventListener("abort", onAbort, { once: true });
      }
    }
    let buffer = "";
    try {
      while (!signal?.aborted) {
        const { done, value } = await reader.read();
        if (done || signal?.aborted) break;
        buffer += decoder.decode(value, { stream: true }).replaceAll("\r\n", "\n");
        let idx = buffer.indexOf("\n\n");
        while (idx !== -1) {
          const chunk = buffer.slice(0, idx);
          buffer = buffer.slice(idx + 2);
          idx = buffer.indexOf("\n\n");
          let frameId: string | undefined;
          const dataLines: string[] = [];
          for (const line of chunk.split("\n")) {
            if (line.startsWith("id:")) {
              frameId = line.slice(3).trim();
            } else if (line.startsWith("data:")) {
              dataLines.push(line.slice(5).trim());
            }
          }
          if (dataLines.length === 0) continue;
          const raw = dataLines.join("\n");
          try {
            const event = JSON.parse(raw) as StrataEvent;
            if (frameId && !event.id) {
              event.id = frameId;
            }
            yield event;
          } catch {
            // Skip non-JSON heartbeat/comment frames.
          }
        }
      }
    } finally {
      if (signal) {
        signal.removeEventListener("abort", onAbort);
      }
      reader.releaseLock();
    }
  }

  async listImages(opts?: RequestOptions): Promise<StrataImageCatalogEntry[]> {
    const res = await this.requestJSON<StrataImageListResponse | StrataImageCatalogEntry[]>(
      "GET",
      "/v1/images",
      undefined,
      opts,
    );
    if (Array.isArray(res)) return res;
    return Array.isArray(res?.images) ? res.images : [];
  }

  commitTemplate(
    sandboxId: string,
    req: CommitTemplateRequest,
    opts?: RequestOptions,
  ): Promise<CommitTemplateResponse> {
    return this.requestJSON<CommitTemplateResponse>(
      "POST",
      `/v1/sandboxes/${encodeURIComponent(sandboxId)}/commit-template`,
      req,
      opts,
    );
  }

  deleteImage(idOrRef: string, opts?: RequestOptions): Promise<unknown> {
    return this.requestJSON<unknown>(
      "DELETE",
      `/v1/images/${encodeURIComponent(idOrRef)}`,
      undefined,
      opts,
    );
  }
}
