/**
 * Clean KeyDerivationProvider interface (R7 — Zero-Knowledge forward compatibility).
 *
 * A future unified Zero-Knowledge + Passkey (WebAuthn PRF) SessionKeyProvider
 * can implement this interface and plug into `strataKeysRoutes` without rewriting
 * sandbox orchestration.
 */

export type KeyPurpose = "owner" | "chunk" | "manifest";

export interface DeriveKeyInput {
  ownerId: string;
  purpose: KeyPurpose;
  keyVersion: number | null;
}

export interface DeriveKeyResult {
  key_id: string;
  key_version: number;
  key: string;
}

export interface KeyDerivationProvider {
  deriveKey(input: DeriveKeyInput): Promise<DeriveKeyResult>;
}

export class KeyProviderError extends Error {
  public readonly statusCode: number;
  public readonly code: string;

  constructor(statusCode: number, code: string, message: string) {
    super(message);
    this.name = "KeyProviderError";
    this.statusCode = statusCode;
    this.code = code;
  }
}

export interface DriveKeyProviderOptions {
  driveApiUrl: string;
  driveServiceToken: string;
  fetchImpl?: typeof globalThis.fetch | undefined;
  timeoutMs?: number | undefined;
}

/**
 * Drive-backed implementation calling Drive's `POST /v1/keys:derive` (Contract A.2).
 * Never logs or persists derived key bytes or bearer tokens.
 */
export class DriveKeyDerivationProvider implements KeyDerivationProvider {
  private readonly baseUrl: string;
  private readonly token: string;
  private readonly fetchImpl: typeof globalThis.fetch;
  private readonly timeoutMs: number;

  constructor(opts: DriveKeyProviderOptions) {
    this.baseUrl = opts.driveApiUrl.replace(/\/+$/, "");
    this.token = opts.driveServiceToken;
    this.fetchImpl = opts.fetchImpl ?? globalThis.fetch;
    this.timeoutMs = opts.timeoutMs ?? 10_000;
  }

  async deriveKey(input: DeriveKeyInput): Promise<DeriveKeyResult> {
    let res: Response;
    try {
      res = await this.fetchImpl(`${this.baseUrl}/v1/keys:derive`, {
        method: "POST",
        headers: {
          Authorization: `Bearer ${this.token}`,
          "Content-Type": "application/json",
          Accept: "application/json",
        },
        body: JSON.stringify({
          owner_id: input.ownerId,
          purpose: input.purpose,
          key_version: input.keyVersion,
        }),
        signal: AbortSignal.timeout(this.timeoutMs),
      });
    } catch {
      throw new KeyProviderError(503, "key_provider_unavailable", "Key provider unreachable");
    }

    if (!res.ok) {
      let code = "key_provider_error";
      let message = "Key derivation failed";
      try {
        const body = (await res.json()) as { code?: unknown; message?: unknown };
        if (typeof body.code === "string") code = body.code;
        if (typeof body.message === "string") message = body.message;
      } catch {
        // Keep safe generic error message.
      }
      const mappedStatus = res.status >= 500 ? 503 : res.status;
      throw new KeyProviderError(mappedStatus, code, message);
    }

    const parsed = (await res.json()) as Partial<DeriveKeyResult>;
    if (
      typeof parsed.key_id !== "string" ||
      typeof parsed.key_version !== "number" ||
      typeof parsed.key !== "string"
    ) {
      throw new KeyProviderError(503, "key_provider_invalid_response", "Invalid key response");
    }
    return {
      key_id: parsed.key_id,
      key_version: parsed.key_version,
      key: parsed.key,
    };
  }
}
