import type {
  DayKey,
  EncryptedEnvelope,
  MemoirRecordV2,
  VaultBootstrapV2,
} from '../core/domain/types';

export interface DriveBlobMeta {
  blobId: string;
  etag: string;
  updatedAt: string;
  sizeBytes: number;
  dataType?: string;
  blobKind?: 'record' | 'manifest' | 'chunk';
  ciphertextSha256?: string;
}

export interface DrivePutOptions {
  dataType?: string;
  blobKind?: 'record' | 'manifest' | 'chunk';
}

/**
 * Contract for jklqw/Drive.
 * Drive only receives opaque encrypted bytes and never has access to user keys.
 */
export interface DriveSyncAdapter {
  readonly adapterName: string;
  listBlobs(prefix: string): Promise<DriveBlobMeta[]>;
  getBlob(blobId: string): Promise<{ data: Uint8Array; etag: string; wireSha256?: string } | null>;
  putBlob(
    blobId: string,
    data: Uint8Array,
    expectedEtag?: string,
    options?: DrivePutOptions
  ): Promise<{ etag: string; wireSha256?: string }>;
  deleteBlob(blobId: string, expectedEtag?: string): Promise<void>;
  getBootstrap?(): Promise<{ bootstrap: VaultBootstrapV2; etag: string } | null>;
  putBootstrap?(bootstrap: VaultBootstrapV2, expectedEtag?: string): Promise<{ etag: string }>;
}

export interface MemoirDaySummary {
  entryId: string;
  dayKey: DayKey;
  titlePreview: string;
  excerpt?: string;
  mood?: MemoirRecordV2['mood'] | string | null;
  updatedAt: string;
  rev?: number;
  deviceId?: string;
  deletedAt?: string | null;
}

/**
 * Contract for jklqw/MEMOIR.
 * Decryption happens exclusively client-side via the shared ecosystem bridge key.
 */
export interface MemoirBridgeAdapter {
  readonly adapterName: string;
  getSummariesForRange(startDay: DayKey, endDay: DayKey): Promise<MemoirDaySummary[]>;
  createOrUpdateDayEntry(input: {
    dayKey: DayKey;
    title: string;
    excerpt?: string;
    mood?: string;
    linkedEventId?: string;
    entryId?: string;
  }): Promise<MemoirDaySummary>;
  fetchEncryptedEntry?(entryId: string): Promise<EncryptedEnvelope | null>;
}
