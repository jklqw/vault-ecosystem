import { assertSafeSyncPath } from "./security.js";

export class SyncClientError extends Error {
  public readonly status: number;
  public readonly code: string;
  public readonly currentVersion?: number | undefined;
  public readonly usedBytes?: number | undefined;
  public readonly quotaBytes?: number | undefined;

  constructor(
    status: number,
    code: string,
    message: string,
    meta?: {
      currentVersion?: number | undefined;
      usedBytes?: number | undefined;
      quotaBytes?: number | undefined;
    },
  ) {
    super(`sync client ${status} (${code}): ${message}`);
    this.name = "SyncClientError";
    this.status = status;
    this.code = code;
    this.currentVersion = meta?.currentVersion;
    this.usedBytes = meta?.usedBytes;
    this.quotaBytes = meta?.quotaBytes;
  }
}

export interface DriveSyncChange {
  seq: number;
  version: number;
  op: "upsert" | "delete";
  path: string;
  size_bytes: number;
  sha256: string | null;
  created_at?: string | undefined;
}

export interface DriveSyncChangesResponse {
  current_version: number;
  changes: DriveSyncChange[];
  next_cursor: string | null;
}

export interface DriveCommitOp {
  op: "upsert" | "delete";
  path: string;
  size_bytes: number;
  sha256?: string | null | undefined;
}

export interface DriveCommitResponse {
  version: number;
  applied: number;
}

export interface DriveSyncClient {
  getChanges(
    sandboxId: string,
    ownerId: string,
    cursor?: number,
    limit?: number,
  ): Promise<DriveSyncChangesResponse>;
  downloadFile(sandboxId: string, ownerId: string, relPath: string): Promise<Buffer>;
  uploadFile(sandboxId: string, ownerId: string, relPath: string, data: Buffer): Promise<void>;
  commitChanges(
    sandboxId: string,
    ownerId: string,
    baseVersion: number,
    ops: DriveCommitOp[],
  ): Promise<DriveCommitResponse>;
}

export interface StrataHomeTreeEntry {
  path: string;
  type: "file" | "dir" | "symlink" | string;
  mode?: number | undefined;
  size?: number | undefined;
  sha256?: string | undefined;
  etag?: string | undefined;
  mtime?: string | undefined;
}

export interface StrataHomeEvent {
  id?: string | undefined;
  type: string;
  path?: string | undefined;
  op?: string | undefined;
  [key: string]: unknown;
}

export interface StrataHomeClient {
  listTree(sandboxId: string, prefix?: string): Promise<StrataHomeTreeEntry[]>;
  getFile(sandboxId: string, relPath: string): Promise<Buffer>;
  putFile(sandboxId: string, relPath: string, data: Buffer): Promise<void>;
  deleteFile(sandboxId: string, relPath: string): Promise<void>;
  streamHomeEvents(
    sandboxId: string,
    signal?: AbortSignal,
  ): AsyncGenerator<StrataHomeEvent>;
}

function encodePOSIXPath(relPath: string): string {
  return relPath
    .split("/")
    .map((seg) => encodeURIComponent(seg))
    .join("/");
}

async function parseError(res: Response): Promise<SyncClientError> {
  let code = "http_error";
  let message = res.statusText || `HTTP ${res.status}`;
  let currentVersion: number | undefined;
  let usedBytes: number | undefined;
  let quotaBytes: number | undefined;
  try {
    const body = (await res.json()) as {
      code?: unknown;
      message?: unknown;
      current_version?: unknown;
      used_bytes?: unknown;
      quota_bytes?: unknown;
    };
    if (typeof body.code === "string") code = body.code;
    if (typeof body.message === "string") message = body.message;
    if (typeof body.current_version === "number") currentVersion = body.current_version;
    if (typeof body.used_bytes === "number") usedBytes = body.used_bytes;
    if (typeof body.quota_bytes === "number") quotaBytes = body.quota_bytes;
  } catch {
    // Keep fallback error envelope.
  }
  return new SyncClientError(res.status, code, message, {
    currentVersion,
    usedBytes,
    quotaBytes,
  });
}

export class HttpDriveSyncClient implements DriveSyncClient {
  private readonly baseUrl: string;
  private readonly serviceToken: string;
  private readonly fetchImpl: typeof globalThis.fetch;

  constructor(opts: {
    baseUrl: string;
    serviceToken: string;
    fetchImpl?: typeof globalThis.fetch | undefined;
  }) {
    this.baseUrl = opts.baseUrl.replace(/\/+$/, "");
    this.serviceToken = opts.serviceToken;
    this.fetchImpl = opts.fetchImpl ?? globalThis.fetch;
  }

  private headers(ownerId: string, extra?: Record<string, string>): Record<string, string> {
    return {
      Authorization: `Bearer ${this.serviceToken}`,
      "X-Strata-Owner": ownerId,
      ...extra,
    };
  }

  async getChanges(
    sandboxId: string,
    ownerId: string,
    cursor = 0,
    limit = 100,
  ): Promise<DriveSyncChangesResponse> {
    const res = await this.fetchImpl(
      `${this.baseUrl}/v1/sandbox-homes/${encodeURIComponent(sandboxId)}/sync/changes?cursor=${cursor}&limit=${limit}`,
      { method: "GET", headers: this.headers(ownerId), signal: AbortSignal.timeout(15_000) },
    );
    if (!res.ok) throw await parseError(res);
    return (await res.json()) as DriveSyncChangesResponse;
  }

  async downloadFile(sandboxId: string, ownerId: string, relPath: string): Promise<Buffer> {
    assertSafeSyncPath(relPath);
    const res = await this.fetchImpl(
      `${this.baseUrl}/v1/sandbox-homes/${encodeURIComponent(sandboxId)}/sync/files/${encodePOSIXPath(relPath)}`,
      { method: "GET", headers: this.headers(ownerId), signal: AbortSignal.timeout(30_000) },
    );
    if (!res.ok) throw await parseError(res);
    return Buffer.from(await res.arrayBuffer());
  }

  async uploadFile(
    sandboxId: string,
    ownerId: string,
    relPath: string,
    data: Buffer,
  ): Promise<void> {
    assertSafeSyncPath(relPath);
    const res = await this.fetchImpl(
      `${this.baseUrl}/v1/sandbox-homes/${encodeURIComponent(sandboxId)}/sync/files/${encodePOSIXPath(relPath)}`,
      {
        method: "PUT",
        headers: this.headers(ownerId, {
          "Content-Type": "application/octet-stream",
          "Content-Length": String(data.length),
        }),
        body: new Uint8Array(data),
        signal: AbortSignal.timeout(30_000),
      },
    );
    if (!res.ok) throw await parseError(res);
  }

  async commitChanges(
    sandboxId: string,
    ownerId: string,
    baseVersion: number,
    ops: DriveCommitOp[],
  ): Promise<DriveCommitResponse> {
    const res = await this.fetchImpl(
      `${this.baseUrl}/v1/sandbox-homes/${encodeURIComponent(sandboxId)}/sync/commit`,
      {
        method: "POST",
        headers: this.headers(ownerId, { "Content-Type": "application/json" }),
        body: JSON.stringify({ base_version: baseVersion, ops }),
        signal: AbortSignal.timeout(30_000),
      },
    );
    if (!res.ok) throw await parseError(res);
    return (await res.json()) as DriveCommitResponse;
  }
}

export class HttpStrataHomeClient implements StrataHomeClient {
  private readonly baseUrl: string;
  private readonly token?: string | undefined;
  private readonly fetchImpl: typeof globalThis.fetch;

  constructor(opts: {
    baseUrl: string;
    token?: string | undefined;
    fetchImpl?: typeof globalThis.fetch | undefined;
  }) {
    this.baseUrl = opts.baseUrl.replace(/\/+$/, "");
    this.token = opts.token;
    this.fetchImpl = opts.fetchImpl ?? globalThis.fetch;
  }

  private headers(extra?: Record<string, string>): Record<string, string> {
    return {
      ...(this.token ? { Authorization: `Bearer ${this.token}` } : {}),
      ...extra,
    };
  }

  async listTree(sandboxId: string, prefix = ""): Promise<StrataHomeTreeEntry[]> {
    const entries: StrataHomeTreeEntry[] = [];
    let cursor = "";
    do {
      const qs = new URLSearchParams({ recursive: "true", limit: "500" });
      if (prefix) qs.set("prefix", prefix);
      if (cursor) qs.set("cursor", cursor);
      const res = await this.fetchImpl(
        `${this.baseUrl}/v1/sandboxes/${encodeURIComponent(sandboxId)}/home/tree?${qs.toString()}`,
        { method: "GET", headers: this.headers(), signal: AbortSignal.timeout(15_000) },
      );
      if (!res.ok) throw await parseError(res);
      const body = (await res.json()) as {
        entries?: StrataHomeTreeEntry[];
        next_cursor?: string;
        next?: string;
      };
      entries.push(...(body.entries ?? []));
      cursor = body.next_cursor ?? body.next ?? "";
    } while (cursor);
    return entries;
  }

  async getFile(sandboxId: string, relPath: string): Promise<Buffer> {
    assertSafeSyncPath(relPath);
    const res = await this.fetchImpl(
      `${this.baseUrl}/v1/sandboxes/${encodeURIComponent(sandboxId)}/home/files/${encodePOSIXPath(relPath)}`,
      { method: "GET", headers: this.headers(), signal: AbortSignal.timeout(30_000) },
    );
    if (!res.ok) throw await parseError(res);
    return Buffer.from(await res.arrayBuffer());
  }

  async putFile(sandboxId: string, relPath: string, data: Buffer): Promise<void> {
    assertSafeSyncPath(relPath);
    const res = await this.fetchImpl(
      `${this.baseUrl}/v1/sandboxes/${encodeURIComponent(sandboxId)}/home/files/${encodePOSIXPath(relPath)}?mkdirs=true`,
      {
        method: "PUT",
        headers: this.headers({
          "Content-Type": "application/octet-stream",
          "Content-Length": String(data.length),
        }),
        body: new Uint8Array(data),
        signal: AbortSignal.timeout(30_000),
      },
    );
    if (!res.ok) throw await parseError(res);
  }

  async deleteFile(sandboxId: string, relPath: string): Promise<void> {
    assertSafeSyncPath(relPath);
    const res = await this.fetchImpl(
      `${this.baseUrl}/v1/sandboxes/${encodeURIComponent(sandboxId)}/home/files/${encodePOSIXPath(relPath)}`,
      { method: "DELETE", headers: this.headers(), signal: AbortSignal.timeout(15_000) },
    );
    if (!res.ok && res.status !== 404) throw await parseError(res);
  }

  async *streamHomeEvents(
    sandboxId: string,
    signal?: AbortSignal,
  ): AsyncGenerator<StrataHomeEvent> {
    const init: RequestInit = {
      method: "GET",
      headers: this.headers({ Accept: "text/event-stream" }),
    };
    if (signal !== undefined) {
      init.signal = signal;
    }
    const res = await this.fetchImpl(
      `${this.baseUrl}/v1/sandboxes/${encodeURIComponent(sandboxId)}/home/events`,
      init,
    );
    if (!res.ok || !res.body) throw await parseError(res);

    const reader = res.body.getReader();
    const decoder = new TextDecoder();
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
          let frameEvent: string | undefined;
          let frameId: string | undefined;
          const dataLines: string[] = [];
          for (const line of chunk.split("\n")) {
            if (line.startsWith("event:")) {
              frameEvent = line.slice(6).trim();
            } else if (line.startsWith("id:")) {
              frameId = line.slice(3).trim();
            } else if (line.startsWith("data:")) {
              dataLines.push(line.slice(5).trim());
            }
          }
          if (dataLines.length === 0) continue;
          try {
            const parsed = JSON.parse(dataLines.join("\n")) as StrataHomeEvent;
            if (frameEvent && !parsed.type) parsed.type = frameEvent;
            if (frameId && !parsed.id) parsed.id = frameId;
            yield parsed;
          } catch {
            if (frameEvent) {
              yield { type: frameEvent, ...(frameId ? { id: frameId } : {}) };
            }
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
}
