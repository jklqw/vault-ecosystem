import type {
  AnyEncryptedEnvelope,
  EncryptedEnvelopeV1,
  EncryptedEnvelopeV2,
  EncryptedEnvelopeV2ModeA,
  EncryptedEnvelopeV2ModeB,
  ManifestEntryV2,
  MemoirRecordV2,
  SyncManifestV2,
  VaultBootstrapV2,
} from '@jklqw/ecosystem-pqc';

export type {
  AnyEncryptedEnvelope,
  EncryptedEnvelopeV1,
  EncryptedEnvelopeV2,
  EncryptedEnvelopeV2ModeA,
  EncryptedEnvelopeV2ModeB,
  ManifestEntryV2,
  MemoirRecordV2,
  SyncManifestV2,
  VaultBootstrapV2,
};

export type ISODateString = string; // e.g., "2026-12-20T16:00:00.000Z"
export type DayKey = string;        // e.g., "2026-12-20" (canonical join key with MEMOIR)

export type CalendarSystem = 'jalali' | 'gregorian';
export type CalendarViewMode = 'month' | 'week' | 'agenda';

export type RecurrenceFrequency = 'DAILY' | 'WEEKLY' | 'MONTHLY' | 'YEARLY';

export interface RecurrenceRule {
  freq: RecurrenceFrequency;
  interval: number;
  until?: DayKey;
  count?: number;
  byWeekday?: number[]; // 0 (Sun) - 6 (Sat)
}

export interface SyncableRecord {
  id: string;
  createdAt: ISODateString;
  updatedAt: ISODateString;
  deletedAt: ISODateString | null; // Tombstone for multi-device delete sync
  rev: number;
  deviceId: string;
}

export interface MemoirLink {
  memoirEntryId: string;
  dayKey: DayKey;
  relation: 'REFLECTION' | 'ATTACHED_MEMORY' | 'DAILY_LOG';
  titleHint?: string;
}

export interface CalendarEvent extends SyncableRecord {
  kind: 'event';
  title: string;
  description: string;
  startTime: string; // "HH:MM" (empty when allDay)
  endTime: string;   // "HH:MM" (empty when allDay)
  allDay: boolean;
  dayKey: DayKey;
  color: string;
  tags: string[];
  recurrence?: RecurrenceRule;
  memoirLinks: MemoirLink[];
}

export interface PlannerTask extends SyncableRecord {
  kind: 'task';
  title: string;
  notes: string;
  dayKey: DayKey | null;
  completed: boolean;
  priority: 1 | 2 | 3; // 1 = Low, 2 = Medium, 3 = High
  tags: string[];
  linkedEventId?: string;
  memoirLinks: MemoirLink[];
}

export type VaultRecord = CalendarEvent | PlannerTask;

export interface EventOccurrence {
  occurrenceKey: string;
  event: CalendarEvent;
  dayKey: DayKey;
  isRecurringInstance: boolean;
}

export type EnvelopeNamespace = 'calendar' | 'memoir' | 'manifest' | 'verifier';

export type EncryptedEnvelope = AnyEncryptedEnvelope;

export interface ManifestEntry {
  recordId: string;
  blobId: string;
  dataType?: string;
  keyId?: string;
  wireSha256?: string;
  ciphertextSha256?: string;
  updatedAt: ISODateString;
  rev: number;
  deleted: boolean;
}

export interface SyncManifest {
  schemaVersion: 1 | 2;
  vaultId: string;
  module?: string;
  activeEpochId?: string;
  epochs?: Record<string, EncryptedEnvelopeV2ModeA>;
  updatedAt: ISODateString;
  records: Record<string, ManifestEntry>;
}

export interface SyncReport {
  pushed: number;
  pulled: number;
  conflictsResolved: number;
  syncedAt: ISODateString;
  remoteBlobCount: number;
}

export interface VaultExportBundleV1 {
  format: 'zk-calendar-vault-backup';
  version: 1;
  exportedAt: ISODateString;
  vaultId: string;
  saltBase64: string;
  kdf: {
    algorithm: 'PBKDF2-SHA256' | 'ARGON2ID';
    iterations?: number;
  };
  verifier: EncryptedEnvelopeV1;
  envelopes: EncryptedEnvelope[];
}

export interface VaultExportBundleV2 {
  format: 'zk-calendar-vault-backup';
  version: 2;
  exportedAt: ISODateString;
  vaultId: string;
  bootstrap: VaultBootstrapV2;
  activeEpochId: string;
  epochs: Record<string, EncryptedEnvelopeV2ModeA>;
  envelopes: EncryptedEnvelope[];
}

export type VaultExportBundle = VaultExportBundleV1 | VaultExportBundleV2;
