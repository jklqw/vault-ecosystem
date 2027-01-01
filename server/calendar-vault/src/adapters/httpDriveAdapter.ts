import {
  DriveBlobSyncClient,
  HashMismatchError,
  ServerSignatureError,
  SyncConflictError,
  type HybridSignPublicKey,
  type ServerPublicKeyResponse,
  type VaultBootstrapV2,
} from '@jklqw/ecosystem-pqc';
import type { DriveBlobMeta, DrivePutOptions, DriveSyncAdapter } from './contracts';

export interface HttpDriveConfig {
  baseUrl: string;
  getAuthToken: () => Promise<string> | string;
  fetchImpl?: typeof fetch;
  serverPublicKey?: HybridSignPublicKey;
  strictServerSignature?: boolean;
}

/**
 * Production adapter for jklqw/Drive Phase 2 Zero-Knowledge REST API.
 * Backed by `@jklqw/ecosystem-pqc` `DriveBlobSyncClient`:
 * - Uses unencoded `/` path separators for `/api/v1/blobs/{blob_id:path}`
 * - Enforces `ETag`/`If-Match` (`412` → `SYNC_CONFLICT`)
 * - Enforces `X-Ciphertext-SHA256` against exact raw HTTP body bytes
 * - Verifies `HYBRID-MLDSA87-ED25519` server response signatures
 */
export class HttpDriveAdapter implements DriveSyncAdapter {
  readonly adapterName = 'HttpDriveAdapter (jklqw/Drive ZK v2 REST)';
  public readonly syncClient: DriveBlobSyncClient;
  private readonly baseUrl: string;
  private readonly fetchFn: typeof fetch;

  constructor(config: HttpDriveConfig) {
    this.baseUrl = config.baseUrl.replace(/\/+$/, '');
    this.fetchFn = config.fetchImpl ?? globalThis.fetch;
    this.syncClient = new DriveBlobSyncClient({
      baseUrl: this.baseUrl,
      getAuthToken: config.getAuthToken,
      fetchImpl: config.fetchImpl,
      serverPublicKey: config.serverPublicKey,
      strictServerSignature: config.strictServerSignature,
    });
  }

  /** Convenience helper for Drive `POST /api/v1/auth/login`. */
  async login(
    email: string,
    password: string
  ): Promise<{ access_token: string; token_type: string }> {
    const res = await this.fetchFn(`${this.baseUrl}/api/v1/auth/login`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ email, password }),
    });
    if (!res.ok) {
      throw new Error(`Drive login failed (${res.status})`);
    }
    return (await res.json()) as { access_token: string; token_type: string };
  }

  async fetchServerPublicKey(): Promise<ServerPublicKeyResponse> {
    return this.syncClient.fetchServerPublicKey();
  }

  async getBootstrap(): Promise<{ bootstrap: VaultBootstrapV2; etag: string } | null> {
    return this.syncClient.getBootstrap();
  }

  async putBootstrap(
    bootstrap: VaultBootstrapV2,
    expectedEtag?: string
  ): Promise<{ etag: string }> {
    try {
      return await this.syncClient.putBootstrap(bootstrap, expectedEtag);
    } catch (err) {
      if (err instanceof SyncConflictError) {
        throw new Error('SYNC_CONFLICT: Bootstrap ETag mismatch on Drive.');
      }
      throw err;
    }
  }

  async listBlobs(prefix: string): Promise<DriveBlobMeta[]> {
    const list = await this.syncClient.listBlobs(prefix);
    return list.map((m) => ({
      blobId: m.blobId,
      etag: m.etag,
      updatedAt: m.updatedAt,
      sizeBytes: m.sizeBytes,
      dataType: m.dataType,
      blobKind: m.blobKind,
      ciphertextSha256: m.ciphertextSha256,
    }));
  }

  async getBlob(
    blobId: string
  ): Promise<{ data: Uint8Array; etag: string; wireSha256?: string } | null> {
    try {
      const res = await this.syncClient.getBlob(blobId);
      if (!res) return null;
      return {
        data: res.data,
        etag: res.etag,
        wireSha256: res.wireSha256,
      };
    } catch (err) {
      if (err instanceof HashMismatchError) {
        throw new Error(`HASH_MISMATCH: ${err.message}`);
      }
      if (err instanceof ServerSignatureError) {
        throw new Error(`SERVER_SIGNATURE_INVALID: ${err.message}`);
      }
      throw err;
    }
  }

  async putBlob(
    blobId: string,
    data: Uint8Array,
    expectedEtag?: string,
    options?: DrivePutOptions
  ): Promise<{ etag: string; wireSha256?: string }> {
    const isManifest = blobId.endsWith('/manifest.enc');
    const isChunk = /\/chunk_[0-9a-f]{24}_[0-9]+\.enc$/.test(blobId);
    const dataType =
      options?.dataType ??
      (isManifest
        ? 'manifest'
        : blobId.startsWith('mem/')
          ? 'memoir'
          : blobId.startsWith('sbd/')
            ? 'syncboard'
            : 'calendar');
    const blobKind = options?.blobKind ?? (isManifest ? 'manifest' : isChunk ? 'chunk' : 'record');

    try {
      return await this.syncClient.putBlob(blobId, data, {
        dataType,
        blobKind,
        expectedEtag,
      });
    } catch (err) {
      if (err instanceof SyncConflictError) {
        throw new Error('SYNC_CONFLICT: ETag mismatch on Drive.');
      }
      if (err instanceof HashMismatchError) {
        throw new Error(`HASH_MISMATCH: ${err.message}`);
      }
      if (err instanceof ServerSignatureError) {
        throw new Error(`SERVER_SIGNATURE_INVALID: ${err.message}`);
      }
      throw err;
    }
  }

  async deleteBlob(blobId: string, expectedEtag?: string): Promise<void> {
    try {
      await this.syncClient.deleteBlob(blobId, expectedEtag);
    } catch (err) {
      if (err instanceof SyncConflictError) {
        throw new Error('SYNC_CONFLICT: ETag mismatch on Drive.');
      }
      throw err;
    }
  }
}
