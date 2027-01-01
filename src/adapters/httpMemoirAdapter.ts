import {
  DriveBlobSyncClient,
  utf8Decode,
  type EncryptedEnvelopeV2,
  type HybridSignPublicKey,
  type MemoirRecordV2,
} from '@jklqw/ecosystem-pqc';
import type { VaultCryptoEngine } from '../core/crypto/engine';
import type { DayKey, EncryptedEnvelope } from '../core/domain/types';
import type { MemoirBridgeAdapter, MemoirDaySummary } from './contracts';

const CANONICAL_MOODS = new Set([
  'peaceful',
  'reflective',
  'grateful',
  'melancholy',
  'turbulent',
  'focused',
]);

function normalizeMood(mood?: string | null): MemoirRecordV2['mood'] {
  if (!mood) return null;
  const trimmed = mood.trim().toLowerCase();
  if (CANONICAL_MOODS.has(trimmed)) {
    return trimmed as MemoirRecordV2['mood'];
  }
  const faMap: Record<string, MemoirRecordV2['mood']> = {
    'آرام': 'peaceful',
    'تامل‌برانگیز': 'reflective',
    'تأمل‌برانگیز': 'reflective',
    'سپاسگزار': 'grateful',
    'غمگین': 'melancholy',
    'آشفته': 'turbulent',
    'متمرکز': 'focused',
    'calm': 'peaceful',
  };
  return faMap[mood.trim()] ?? faMap[trimmed] ?? null;
}

export interface HttpMemoirConfig {
  /** Base URL of Drive backend serving `/api/v1/blobs` (`mem/` prefix). */
  driveBaseUrl: string;
  getDriveAuthToken: () => Promise<string> | string;
  fetchImpl?: typeof fetch;
  serverPublicKey?: HybridSignPublicKey;
  strictServerSignature?: boolean;
  /** Optional MEMOIR REST API base URL (uses real `/api/v1/memories`, never `/memories/envelopes`). */
  memoirApiBaseUrl?: string;
  getMemoirAuthToken?: () => Promise<string> | string;
  deviceId?: string;
}

/**
 * Production adapter for jklqw/MEMOIR ecosystem bridge.
 * Reads and writes canonical v2 `MemoirRecordV2` entries via Drive's encrypted `mem/`
 * blob namespace (`DriveBlobSyncClient`), matching `vault-sync-android-main` and `MEMOIR`.
 *
 * The nonexistent `/api/v1/memories/envelopes` endpoint has been removed.
 */
export class HttpMemoirAdapter implements MemoirBridgeAdapter {
  readonly adapterName = 'HttpMemoirAdapter (Drive mem/ ZK v2 Bridge)';
  public readonly syncClient: DriveBlobSyncClient;
  private readonly cache = new Map<string, MemoirRecordV2>();
  private readonly fetchFn: typeof fetch;

  constructor(
    private readonly config: HttpMemoirConfig,
    private readonly cryptoEngine: VaultCryptoEngine
  ) {
    this.fetchFn = config.fetchImpl ?? globalThis.fetch;
    this.syncClient = new DriveBlobSyncClient({
      baseUrl: config.driveBaseUrl,
      getAuthToken: config.getDriveAuthToken,
      fetchImpl: config.fetchImpl,
      serverPublicKey: config.serverPublicKey,
      strictServerSignature: config.strictServerSignature,
    });
  }

  private toSummary(rec: MemoirRecordV2): MemoirDaySummary {
    return {
      entryId: rec.id,
      dayKey: rec.dayKey,
      titlePreview: rec.title,
      excerpt: rec.bodyMarkdown,
      mood: rec.mood,
      updatedAt: rec.updatedAt,
      rev: rec.rev,
      deviceId: rec.deviceId,
      deletedAt: rec.deletedAt,
    };
  }

  private async syncFromDrive(): Promise<void> {
    if (!this.cryptoEngine.isV2Unlocked) return;
    await this.syncClient.syncModule<MemoirRecordV2>({
      crypto: this.cryptoEngine.v2,
      namespace: 'memoir',
      prefix: 'mem',
      epochId: `ep_mem_${new Date().toISOString().slice(0, 10).replace(/-/g, '_')}`,
      localRecords: Array.from(this.cache.values()),
      saveRemoteRecord: (remoteRec) => {
        this.cache.set(remoteRec.id, remoteRec);
      },
    });
  }

  async getSummariesForRange(startDay: DayKey, endDay: DayKey): Promise<MemoirDaySummary[]> {
    await this.syncFromDrive();
    const out: MemoirDaySummary[] = [];
    for (const rec of this.cache.values()) {
      if (rec.deletedAt !== null) continue;
      if (rec.dayKey >= startDay && rec.dayKey <= endDay) {
        out.push(this.toSummary(rec));
      }
    }
    return out.sort((a, b) => b.updatedAt.localeCompare(a.updatedAt));
  }

  async createOrUpdateDayEntry(input: {
    dayKey: DayKey;
    title: string;
    excerpt?: string;
    mood?: string;
    linkedEventId?: string;
    entryId?: string;
  }): Promise<MemoirDaySummary> {
    if (!this.cryptoEngine.isV2Unlocked) {
      throw new Error('Vault must be unlocked to create MEMOIR entries.');
    }
    const now = new Date().toISOString();
    const id = input.entryId ?? crypto.randomUUID();
    const existing = this.cache.get(id);
    const deviceId = this.config.deviceId ?? 'cal_web';

    const record: MemoirRecordV2 = {
      id,
      dayKey: input.dayKey,
      entryDate: `${input.dayKey}T12:00:00.000Z`,
      title: input.title,
      bodyMarkdown: input.excerpt ?? '',
      mood: normalizeMood(input.mood),
      tags: input.linkedEventId ? [`event:${input.linkedEventId}`] : [],
      isPinned: existing?.isPinned ?? false,
      isTimeCapsule: existing?.isTimeCapsule ?? false,
      unlockAt: existing?.unlockAt ?? null,
      attachmentIds: existing?.attachmentIds ?? [],
      schemaVersion: 2,
      createdAt: existing?.createdAt ?? now,
      updatedAt: now,
      deletedAt: null,
      rev: (existing?.rev ?? 0) + 1,
      deviceId,
    };

    this.cache.set(id, record);
    await this.syncFromDrive();

    // Optional mirror to MEMOIR API's real `/api/v1/memories` endpoint when configured
    if (this.config.memoirApiBaseUrl && this.config.getMemoirAuthToken) {
      const env = (await this.cryptoEngine.encryptModeBEnvelope(
        'memoir',
        id,
        record,
        now
      )) as EncryptedEnvelopeV2;
      const token = await this.config.getMemoirAuthToken();
      const base = this.config.memoirApiBaseUrl.replace(/\/+$/, '');
      const res = await this.fetchFn(`${base}/api/v1/memories`, {
        method: 'POST',
        headers: {
          Authorization: `Bearer ${token}`,
          'Content-Type': 'application/json',
        },
        body: JSON.stringify({
          id,
          entryDate: record.entryDate,
          isPinned: record.isPinned,
          isTimeCapsule: record.isTimeCapsule,
          unlockAt: record.unlockAt,
          envelopeVersion: 2,
          algorithm: env.alg,
          ciphertext: JSON.stringify(env),
          nonce: env.iv,
        }),
      });
      if (!res.ok) {
        throw new Error(`MEMOIR /api/v1/memories mirror failed (${res.status})`);
      }
    }

    return this.toSummary(record);
  }

  async fetchEncryptedEntry(entryId: string): Promise<EncryptedEnvelope | null> {
    if (!this.cryptoEngine.isV2Unlocked) return null;
    const blobId = this.cryptoEngine.deriveBlindBlobId(entryId, 'mem');
    const blob = await this.syncClient.getBlob(blobId);
    if (!blob) return null;
    return JSON.parse(utf8Decode(blob.data)) as EncryptedEnvelope;
  }
}
