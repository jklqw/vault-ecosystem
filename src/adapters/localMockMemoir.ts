import type { VaultCryptoEngine } from '../core/crypto/engine';
import type { DayKey, EncryptedEnvelope, MemoirRecordV2 } from '../core/domain/types';
import type { MemoirBridgeAdapter, MemoirDaySummary } from './contracts';

const MEMOIR_STORAGE_KEY = 'jklqw_mock_memoir_envelopes';

/**
 * Encrypted local simulator for jklqw/MEMOIR integration.
 * Uses the dedicated HKDF v2 bridge domain (`ecosystem:memoir:bridge:v2`, Mode B)
 * with canonical v2 `MemoirRecordV2` plaintext records and dual-read compatibility
 * for older `MemoirDaySummary` mock entries.
 */
export class LocalMockMemoirAdapter implements MemoirBridgeAdapter {
  readonly adapterName = 'LocalMockMemoirAdapter (Encrypted v2 Bridge Simulator)';

  constructor(private readonly cryptoEngine: VaultCryptoEngine) {}

  private loadRawEnvelopes(): Record<string, EncryptedEnvelope> {
    const raw = localStorage.getItem(MEMOIR_STORAGE_KEY);
    if (!raw) return {};
    try {
      return JSON.parse(raw) as Record<string, EncryptedEnvelope>;
    } catch {
      return {};
    }
  }

  private saveRawEnvelopes(map: Record<string, EncryptedEnvelope>): void {
    localStorage.setItem(MEMOIR_STORAGE_KEY, JSON.stringify(map));
  }

  async getSummariesForRange(startDay: DayKey, endDay: DayKey): Promise<MemoirDaySummary[]> {
    if (!this.cryptoEngine.isUnlocked) return [];
    const map = this.loadRawEnvelopes();
    const results: MemoirDaySummary[] = [];

    for (const env of Object.values(map)) {
      try {
        const entry = await this.cryptoEngine.decryptEnvelope<MemoirRecordV2 | MemoirDaySummary>(
          'ecosystem:memoir:bridge:v2',
          env
        );
        if (entry.dayKey < startDay || entry.dayKey > endDay) continue;
        if ('bodyMarkdown' in entry) {
          if (entry.deletedAt !== null) continue;
          results.push({
            entryId: entry.id,
            dayKey: entry.dayKey,
            titlePreview: entry.title,
            excerpt: entry.bodyMarkdown,
            mood: entry.mood,
            updatedAt: entry.updatedAt,
            rev: entry.rev,
            deviceId: entry.deviceId,
            deletedAt: entry.deletedAt,
          });
        } else {
          results.push(entry);
        }
      } catch {
        // Ignore entries encrypted with a different vault key
      }
    }

    return results.sort((a, b) => b.updatedAt.localeCompare(a.updatedAt));
  }

  async createOrUpdateDayEntry(input: {
    dayKey: DayKey;
    title: string;
    excerpt?: string;
    mood?: string;
    linkedEventId?: string;
    entryId?: string;
  }): Promise<MemoirDaySummary> {
    const now = new Date().toISOString();
    const id = input.entryId ?? `mem_${crypto.randomUUID()}`;
    const record: MemoirRecordV2 = {
      id,
      dayKey: input.dayKey,
      entryDate: `${input.dayKey}T12:00:00.000Z`,
      title: input.title,
      bodyMarkdown: input.excerpt ?? '',
      mood: (input.mood as MemoirRecordV2['mood']) ?? null,
      tags: input.linkedEventId ? [`event:${input.linkedEventId}`] : [],
      isPinned: false,
      isTimeCapsule: false,
      unlockAt: null,
      attachmentIds: [],
      schemaVersion: 2,
      createdAt: now,
      updatedAt: now,
      deletedAt: null,
      rev: 1,
      deviceId: 'local_mock',
    };

    const envelope = await this.cryptoEngine.encryptEnvelope(
      'ecosystem:memoir:bridge:v2',
      'memoir',
      id,
      record,
      now
    );

    const map = this.loadRawEnvelopes();
    map[id] = envelope;
    this.saveRawEnvelopes(map);
    return {
      entryId: record.id,
      dayKey: record.dayKey,
      titlePreview: record.title,
      excerpt: record.bodyMarkdown,
      mood: record.mood,
      updatedAt: record.updatedAt,
      rev: record.rev,
      deviceId: record.deviceId,
      deletedAt: null,
    };
  }

  async fetchEncryptedEntry(entryId: string): Promise<EncryptedEnvelope | null> {
    const map = this.loadRawEnvelopes();
    return map[entryId] ?? null;
  }
}
