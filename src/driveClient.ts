import { SERVER_SIG_ALG, type EcosystemNamespace } from './constants.js';
import {
  b64urlDecode,
  constantTimeEqualAscii,
  utf8Decode,
  utf8Encode,
} from './encoding.js';
import { sha256Hex } from './kdf.js';
import { verifyHttpServerResponse } from './serverSignature.js';
import type {
  DriveBlobMeta,
  EncryptedEnvelopeV2,
  HybridSignPublicKey,
  ManifestEntryV2,
  ServerPublicKeyResponse,
  SyncManifestV2,
  SyncableRecordBase,
  VaultBootstrapV2,
} from './types.js';
import type { VaultCryptoV2 } from './vault.js';

export interface DriveBlobSyncClientConfig {
  baseUrl: string;
  getAuthToken: () => Promise<string> | string;
  fetchImpl?: typeof fetch;
  serverPublicKey?: HybridSignPublicKey;
  strictServerSignature?: boolean;
}

export class SyncConflictError extends Error {
  constructor(message = 'SYNC_CONFLICT: ETag mismatch on Drive.') {
    super(message);
    this.name = 'SyncConflictError';
  }
}

export class HashMismatchError extends Error {
  constructor(message = 'HASH_MISMATCH: X-Ciphertext-SHA256 verification failed.') {
    super(message);
    this.name = 'HashMismatchError';
  }
}

export class ServerSignatureError extends Error {
  constructor(message = 'SERVER_SIGNATURE_INVALID: Hybrid response signature check failed.') {
    super(message);
    this.name = 'ServerSignatureError';
  }
}

/** Deterministic Last-Write-Wins comparator: updatedAt -> rev -> deviceId. */
export function compareRecordVersions(a: SyncableRecordBase, b: SyncableRecordBase): number {
  if (a.updatedAt !== b.updatedAt) {
    return a.updatedAt > b.updatedAt ? 1 : -1;
  }
  if (a.rev !== b.rev) {
    return a.rev - b.rev;
  }
  return a.deviceId.localeCompare(b.deviceId);
}

export class DriveBlobSyncClient {
  private readonly baseUrl: string;
  private readonly fetchFn: typeof fetch;
  private serverPublicKey: HybridSignPublicKey | null;
  private readonly strictServerSignature: boolean;

  constructor(private readonly config: DriveBlobSyncClientConfig) {
    this.baseUrl = config.baseUrl.replace(/\/+$/, '');
    this.fetchFn = config.fetchImpl ?? globalThis.fetch;
    this.serverPublicKey = config.serverPublicKey ?? null;
    this.strictServerSignature = config.strictServerSignature ?? false;
  }

  private async authHeaders(extra: Record<string, string> = {}): Promise<Record<string, string>> {
    const token = await this.config.getAuthToken();
    return {
      Authorization: `Bearer ${token}`,
      ...extra,
    };
  }

  private verifyResponse(method: string, pathWithQuery: string, res: Response, body: Uint8Array): void {
    const alg = res.headers.get('X-Server-Alg');
    const ts = res.headers.get('X-Server-Timestamp');
    const sig = res.headers.get('X-Server-Signature');

    if (!this.serverPublicKey) {
      if (this.strictServerSignature) {
        throw new ServerSignatureError('Strict signature mode enabled without serverPublicKey.');
      }
      return;
    }
    if (!alg && !sig && !this.strictServerSignature) {
      return;
    }
    const ok = verifyHttpServerResponse(
      method,
      pathWithQuery,
      { alg, timestamp: ts, signature: sig },
      body,
      this.serverPublicKey
    );
    if (!ok) {
      throw new ServerSignatureError();
    }
  }

  async fetchServerPublicKey(): Promise<ServerPublicKeyResponse> {
    const path = '/api/v1/vault/server-public-key';
    const res = await this.fetchFn(`${this.baseUrl}${path}`);
    if (!res.ok) throw new Error(`fetchServerPublicKey failed (${res.status})`);
    const info = (await res.json()) as ServerPublicKeyResponse;
    if (info.alg === SERVER_SIG_ALG && info.ed25519PublicKey && info.mlDsa87PublicKey) {
      this.serverPublicKey = {
        kid: info.kid,
        ed25519Public: b64urlDecode(info.ed25519PublicKey),
        mlDsa87Public: b64urlDecode(info.mlDsa87PublicKey),
      };
    }
    return info;
  }

  async getBootstrap(): Promise<{ bootstrap: VaultBootstrapV2; etag: string } | null> {
    const path = '/api/v1/vault/bootstrap';
    const res = await this.fetchFn(`${this.baseUrl}${path}`, {
      headers: await this.authHeaders(),
    });
    if (res.status === 404) return null;
    if (!res.ok) throw new Error(`getBootstrap failed (${res.status})`);
    const raw = new Uint8Array(await res.arrayBuffer());
    this.verifyResponse('GET', path, res, raw);
    return {
      bootstrap: JSON.parse(utf8Decode(raw)) as VaultBootstrapV2,
      etag: res.headers.get('ETag') ?? '',
    };
  }

  async putBootstrap(
    bootstrap: VaultBootstrapV2,
    expectedEtag?: string
  ): Promise<{ etag: string }> {
    const path = '/api/v1/vault/bootstrap';
    const body = utf8Encode(JSON.stringify(bootstrap));
    const headers = await this.authHeaders({
      'Content-Type': 'application/json',
      'X-Ciphertext-SHA256': sha256Hex(body),
      ...(expectedEtag ? { 'If-Match': expectedEtag } : {}),
    });
    const res = await this.fetchFn(`${this.baseUrl}${path}`, {
      method: 'PUT',
      headers,
      body: body as unknown as BodyInit,
    });
    if (res.status === 412) throw new SyncConflictError();
    if (res.status === 400 || res.status === 422) {
      const txt = await res.text();
      if (txt.includes('HASH_MISMATCH')) throw new HashMismatchError(txt);
      throw new Error(`putBootstrap failed (${res.status}): ${txt}`);
    }
    if (!res.ok) throw new Error(`putBootstrap failed (${res.status})`);
    const respBytes = new Uint8Array(await res.arrayBuffer());
    this.verifyResponse('PUT', path, res, respBytes);
    return { etag: res.headers.get('ETag') ?? '' };
  }

  async listBlobs(prefix: string, dataType?: string): Promise<DriveBlobMeta[]> {
    const params = new URLSearchParams({ prefix });
    if (dataType) params.set('dataType', dataType);
    const path = `/api/v1/blobs?${params.toString()}`;
    const res = await this.fetchFn(`${this.baseUrl}${path}`, {
      headers: await this.authHeaders(),
    });
    if (!res.ok) throw new Error(`listBlobs failed (${res.status})`);
    const raw = new Uint8Array(await res.arrayBuffer());
    this.verifyResponse('GET', path, res, raw);
    return JSON.parse(utf8Decode(raw)) as DriveBlobMeta[];
  }

  async getBlob(
    blobId: string
  ): Promise<{ data: Uint8Array; etag: string; dataType: string; wireSha256: string } | null> {
    const path = `/api/v1/blobs/${blobId}`;
    const res = await this.fetchFn(`${this.baseUrl}${path}`, {
      headers: await this.authHeaders(),
    });
    if (res.status === 404) return null;
    if (!res.ok) throw new Error(`getBlob failed (${res.status})`);
    const data = new Uint8Array(await res.arrayBuffer());
    this.verifyResponse('GET', path, res, data);

    const expectedSha = res.headers.get('X-Ciphertext-SHA256');
    const actualSha = sha256Hex(data);
    if (expectedSha && !constantTimeEqualAscii(actualSha, expectedSha.toLowerCase())) {
      throw new HashMismatchError();
    }
    return {
      data,
      etag: res.headers.get('ETag') ?? '',
      dataType: res.headers.get('X-Vault-Data-Type') ?? '',
      wireSha256: actualSha,
    };
  }

  async putBlob(
    blobId: string,
    data: Uint8Array,
    options: {
      dataType: string;
      blobKind: 'record' | 'manifest' | 'chunk';
      expectedEtag?: string;
      chunkIndex?: number;
      chunkTotal?: number;
    }
  ): Promise<{ etag: string; wireSha256: string }> {
    const path = `/api/v1/blobs/${blobId}`;
    const wireSha256 = sha256Hex(data);
    const headers = await this.authHeaders({
      'Content-Type': 'application/octet-stream',
      'X-Vault-Data-Type': options.dataType,
      'X-Blob-Kind': options.blobKind,
      'X-Ciphertext-SHA256': wireSha256,
      ...(options.expectedEtag ? { 'If-Match': options.expectedEtag } : {}),
      ...(options.chunkIndex !== undefined ? { 'X-Chunk-Index': String(options.chunkIndex) } : {}),
      ...(options.chunkTotal !== undefined ? { 'X-Chunk-Total': String(options.chunkTotal) } : {}),
    });

    const res = await this.fetchFn(`${this.baseUrl}${path}`, {
      method: 'PUT',
      headers,
      body: data as unknown as BodyInit,
    });
    if (res.status === 412) throw new SyncConflictError();
    if (res.status === 400 || res.status === 422) throw new HashMismatchError();
    if (!res.ok) throw new Error(`putBlob failed (${res.status})`);
    const respBytes = new Uint8Array(await res.arrayBuffer());
    this.verifyResponse('PUT', path, res, respBytes);
    return {
      etag: res.headers.get('ETag') ?? '',
      wireSha256,
    };
  }

  async deleteBlob(blobId: string, expectedEtag?: string): Promise<void> {
    const path = `/api/v1/blobs/${blobId}`;
    const headers = await this.authHeaders(expectedEtag ? { 'If-Match': expectedEtag } : {});
    const res = await this.fetchFn(`${this.baseUrl}${path}`, {
      method: 'DELETE',
      headers,
    });
    if (res.status === 412) throw new SyncConflictError();
    if (!res.ok && res.status !== 404) throw new Error(`deleteBlob failed (${res.status})`);
    const respBytes = new Uint8Array(await res.arrayBuffer());
    this.verifyResponse('DELETE', path, res, respBytes);
  }

  /**
   * Reconciles local records with Drive `<prefix>/manifest.enc` using Mode B envelopes
   * (with Mode A wrapped EpochKeys inside the manifest) and deterministic LWW.
   * Preserves unknown remote records without deleting them.
   */
  async syncModule<T extends SyncableRecordBase>(options: {
    crypto: VaultCryptoV2;
    namespace: EcosystemNamespace;
    prefix: string;
    localRecords: T[];
    saveRemoteRecord: (record: T) => Promise<void> | void;
    epochId?: string;
    maxRetries?: number;
  }): Promise<{ pushed: number; pulled: number; conflictsResolved: number; manifest: SyncManifestV2 }> {
    const maxRetries = options.maxRetries ?? 2;
    for (let attempt = 0; attempt < maxRetries; attempt += 1) {
      try {
        return await this.syncModuleOnce(options);
      } catch (err) {
        if (err instanceof SyncConflictError && attempt + 1 < maxRetries) continue;
        throw err;
      }
    }
    throw new SyncConflictError('Sync failed after maximum retries.');
  }

  private async syncModuleOnce<T extends SyncableRecordBase>(options: {
    crypto: VaultCryptoV2;
    namespace: EcosystemNamespace;
    prefix: string;
    localRecords: T[];
    saveRemoteRecord: (record: T) => Promise<void> | void;
    epochId?: string;
  }): Promise<{ pushed: number; pulled: number; conflictsResolved: number; manifest: SyncManifestV2 }> {
    const { crypto, namespace, prefix, localRecords, saveRemoteRecord } = options;
    const vaultId = crypto.currentVaultId;
    if (!vaultId || !crypto.isUnlocked) throw new Error('Vault is locked.');

    const manifestBlobId = `${prefix}/manifest.enc`;
    const remoteManifestBlob = await this.getBlob(manifestBlobId);
    let remoteManifest: SyncManifestV2 | null = null;
    let remoteManifestEtag: string | undefined;

    if (remoteManifestBlob) {
      remoteManifestEtag = remoteManifestBlob.etag;
      const manifestEnv = JSON.parse(utf8Decode(remoteManifestBlob.data)) as EncryptedEnvelopeV2;
      const manifestPlain = await crypto.decryptEnvelopeAuto(manifestEnv);
      remoteManifest = JSON.parse(utf8Decode(manifestPlain)) as SyncManifestV2;
      for (const wrappedEpoch of Object.values(remoteManifest.epochs)) {
        await crypto.loadEpochFromEnvelope(wrappedEpoch);
      }
    }

    const epochs = { ...(remoteManifest?.epochs ?? {}) };
    let activeEpochId = remoteManifest?.activeEpochId ?? options.epochId ?? `ep_${new Date().toISOString().slice(0, 10).replace(/-/g, '_')}`;
    if (!epochs[activeEpochId] || !crypto.getEpochKey(activeEpochId)) {
      const created = await crypto.createEpoch(activeEpochId);
      activeEpochId = created.epochId;
      epochs[activeEpochId] = created.wrappedEnvelope;
    }

    const localMap = new Map(localRecords.map((r) => [r.id, r]));
    const remoteEntries = remoteManifest?.records ?? {};
    const mergedEntries: Record<string, ManifestEntryV2> = {};
    const allIds = new Set<string>([...localMap.keys(), ...Object.keys(remoteEntries)]);

    let pushed = 0;
    let pulled = 0;
    let conflictsResolved = 0;

    for (const recordId of allIds) {
      const localRec = localMap.get(recordId);
      const remoteMeta = remoteEntries[recordId];
      const blobId = remoteMeta?.blobId ?? crypto.deriveBlindBlobId(prefix, recordId);

      if (localRec && !remoteMeta) {
        const env = await crypto.encryptEnvelopeModeB(
          namespace,
          recordId,
          utf8Encode(JSON.stringify(localRec)),
          activeEpochId,
          localRec.updatedAt
        );
        const wireBytes = utf8Encode(JSON.stringify(env));
        const res = await this.putBlob(blobId, wireBytes, {
          dataType: namespace,
          blobKind: 'record',
        });
        pushed += 1;
        mergedEntries[recordId] = {
          recordId,
          blobId,
          dataType: namespace,
          keyId: activeEpochId,
          wireSha256: res.wireSha256,
          ciphertextSha256: env.ciphertextSha256,
          updatedAt: localRec.updatedAt,
          rev: localRec.rev,
          deleted: localRec.deletedAt !== null,
        };
      } else if (!localRec && remoteMeta) {
        const remoteBlob = await this.getBlob(remoteMeta.blobId);
        if (!remoteBlob) {
          mergedEntries[recordId] = remoteMeta;
          continue;
        }
        const env = JSON.parse(utf8Decode(remoteBlob.data)) as EncryptedEnvelopeV2;
        const plain = await crypto.decryptEnvelopeAuto(env);
        const remoteRec = JSON.parse(utf8Decode(plain)) as T;
        await saveRemoteRecord(remoteRec);
        pulled += 1;
        mergedEntries[recordId] = remoteMeta;
      } else if (localRec && remoteMeta) {
        if (localRec.updatedAt === remoteMeta.updatedAt && localRec.rev === remoteMeta.rev) {
          mergedEntries[recordId] = remoteMeta;
          continue;
        }
        const remoteBlob = await this.getBlob(remoteMeta.blobId);
        if (!remoteBlob) {
          const env = await crypto.encryptEnvelopeModeB(
            namespace,
            recordId,
            utf8Encode(JSON.stringify(localRec)),
            activeEpochId,
            localRec.updatedAt
          );
          const wireBytes = utf8Encode(JSON.stringify(env));
          const res = await this.putBlob(blobId, wireBytes, {
            dataType: namespace,
            blobKind: 'record',
          });
          pushed += 1;
          mergedEntries[recordId] = {
            recordId,
            blobId,
            dataType: namespace,
            keyId: activeEpochId,
            wireSha256: res.wireSha256,
            ciphertextSha256: env.ciphertextSha256,
            updatedAt: localRec.updatedAt,
            rev: localRec.rev,
            deleted: localRec.deletedAt !== null,
          };
          continue;
        }
        const remoteEnv = JSON.parse(utf8Decode(remoteBlob.data)) as EncryptedEnvelopeV2;
        const remotePlain = await crypto.decryptEnvelopeAuto(remoteEnv);
        const remoteRec = JSON.parse(utf8Decode(remotePlain)) as T;

        conflictsResolved += 1;
        if (compareRecordVersions(localRec, remoteRec) >= 0) {
          const env = await crypto.encryptEnvelopeModeB(
            namespace,
            recordId,
            utf8Encode(JSON.stringify(localRec)),
            activeEpochId,
            localRec.updatedAt
          );
          const wireBytes = utf8Encode(JSON.stringify(env));
          const res = await this.putBlob(blobId, wireBytes, {
            dataType: namespace,
            blobKind: 'record',
            expectedEtag: remoteBlob.etag,
          });
          pushed += 1;
          mergedEntries[recordId] = {
            recordId,
            blobId,
            dataType: namespace,
            keyId: activeEpochId,
            wireSha256: res.wireSha256,
            ciphertextSha256: env.ciphertextSha256,
            updatedAt: localRec.updatedAt,
            rev: localRec.rev,
            deleted: localRec.deletedAt !== null,
          };
        } else {
          await saveRemoteRecord(remoteRec);
          pulled += 1;
          mergedEntries[recordId] = remoteMeta;
        }
      }
    }

    const now = new Date().toISOString();
    const manifest: SyncManifestV2 = {
      schemaVersion: 2,
      vaultId,
      module: namespace,
      activeEpochId,
      epochs,
      updatedAt: now,
      records: mergedEntries,
    };
    const manifestEnv = await crypto.encryptEnvelopeModeA(
      'manifest',
      'manifest',
      utf8Encode(JSON.stringify(manifest)),
      crypto.encryptionPublicKey,
      now
    );
    await this.putBlob(manifestBlobId, utf8Encode(JSON.stringify(manifestEnv)), {
      dataType: 'manifest',
      blobKind: 'manifest',
      expectedEtag: remoteManifestEtag,
    });

    return { pushed, pulled, conflictsResolved, manifest };
  }
}
