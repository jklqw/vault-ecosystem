import { sha256Hex } from '@jklqw/ecosystem-pqc';
import { fromBase64, toBase64 } from '../core/crypto/engine';
import type { DriveBlobMeta, DrivePutOptions, DriveSyncAdapter } from './contracts';

const STORAGE_PREFIX = 'jklqw_mock_drive::';

interface StoredBlobJson {
  dataBase64: string;
  etag: string;
  updatedAt: string;
  sizeBytes: number;
  dataType?: string;
  blobKind?: 'record' | 'manifest' | 'chunk';
  wireSha256?: string;
}

/**
 * Persistent local mock for jklqw/Drive (uses localStorage).
 * Lets you test end-to-end encrypted blob sync and inspect raw ciphertext offline.
 */
export class LocalMockDriveAdapter implements DriveSyncAdapter {
  readonly adapterName = 'LocalMockDriveAdapter (Encrypted localStorage Simulator)';

  async listBlobs(prefix: string): Promise<DriveBlobMeta[]> {
    const out: DriveBlobMeta[] = [];
    for (let i = 0; i < localStorage.length; i += 1) {
      const key = localStorage.key(i);
      if (!key || !key.startsWith(STORAGE_PREFIX)) continue;
      const blobId = key.slice(STORAGE_PREFIX.length);
      if (!blobId.startsWith(prefix)) continue;
      const raw = localStorage.getItem(key);
      if (!raw) continue;
      const parsed = JSON.parse(raw) as StoredBlobJson;
      out.push({
        blobId,
        etag: parsed.etag,
        updatedAt: parsed.updatedAt,
        sizeBytes: parsed.sizeBytes,
        dataType: parsed.dataType,
        blobKind: parsed.blobKind,
        ciphertextSha256: parsed.wireSha256,
      });
    }
    return out.sort((a, b) => a.blobId.localeCompare(b.blobId));
  }

  async getBlob(
    blobId: string
  ): Promise<{ data: Uint8Array; etag: string; wireSha256?: string } | null> {
    const raw = localStorage.getItem(STORAGE_PREFIX + blobId);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as StoredBlobJson;
    return {
      data: fromBase64(parsed.dataBase64),
      etag: parsed.etag,
      wireSha256: parsed.wireSha256,
    };
  }

  async putBlob(
    blobId: string,
    data: Uint8Array,
    expectedEtag?: string,
    options?: DrivePutOptions
  ): Promise<{ etag: string; wireSha256?: string }> {
    const key = STORAGE_PREFIX + blobId;
    const raw = localStorage.getItem(key);
    if (expectedEtag && raw) {
      const existing = JSON.parse(raw) as StoredBlobJson;
      if (existing.etag !== expectedEtag) {
        throw new Error('SYNC_CONFLICT: ETag mismatch on Drive.');
      }
    }

    const etag = `"${crypto.randomUUID().replace(/-/g, '').slice(0, 16)}"`;
    const wireSha256 = sha256Hex(data);
    const record: StoredBlobJson = {
      dataBase64: toBase64(data),
      etag,
      updatedAt: new Date().toISOString(),
      sizeBytes: data.byteLength,
      dataType: options?.dataType,
      blobKind: options?.blobKind,
      wireSha256,
    };
    localStorage.setItem(key, JSON.stringify(record));
    return { etag, wireSha256 };
  }

  async deleteBlob(blobId: string, expectedEtag?: string): Promise<void> {
    const key = STORAGE_PREFIX + blobId;
    const raw = localStorage.getItem(key);
    if (!raw) return;
    if (expectedEtag) {
      const existing = JSON.parse(raw) as StoredBlobJson;
      if (existing.etag !== expectedEtag) {
        throw new Error('SYNC_CONFLICT: ETag mismatch on Drive.');
      }
    }
    localStorage.removeItem(key);
  }
}
