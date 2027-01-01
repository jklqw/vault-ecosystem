import type {
  DriveBlobMeta,
  DriveSyncAdapter,
  MemoirBridgeAdapter,
  MemoirDaySummary,
} from '../../adapters/contracts';
import {
  fromBase64,
  VaultCryptoEngine,
} from '../crypto/engine';
import type {
  CalendarEvent,
  DayKey,
  EncryptedEnvelope,
  EncryptedEnvelopeV1,
  EncryptedEnvelopeV2ModeA,
  MemoirLink,
  PlannerTask,
  RecurrenceRule,
  SyncReport,
  VaultBootstrapV2,
  VaultExportBundle,
  VaultExportBundleV1,
  VaultExportBundleV2,
  VaultRecord,
} from '../domain/types';
import type { LocalVaultStore } from '../storage/vaultDb';
import { DriveSyncEngine } from '../sync/syncEngine';

export type VaultStatus = 'uninitialized' | 'locked' | 'unlocked';

const META_SALT = 'vault_salt_b64';
const META_VERIFIER = 'vault_verifier_env';
const META_VAULT_ID = 'vault_id';
const META_DEVICE_ID = 'device_id';
const META_LAST_SYNC = 'last_sync_report';
const META_BOOTSTRAP_V2 = 'vault_bootstrap_v2';
const META_EPOCHS_V2 = 'vault_epochs_v2';
const META_ACTIVE_EPOCH_V2 = 'vault_active_epoch_v2';

export interface CreateEventInput {
  title: string;
  description?: string;
  dayKey: DayKey;
  allDay: boolean;
  startTime?: string;
  endTime?: string;
  color?: string;
  tags?: string[];
  recurrence?: RecurrenceRule;
  memoirLinks?: MemoirLink[];
}

export interface CreateTaskInput {
  title: string;
  notes?: string;
  dayKey: DayKey | null;
  priority?: 1 | 2 | 3;
  tags?: string[];
  linkedEventId?: string;
  memoirLinks?: MemoirLink[];
}

export class VaultController {
  private readonly syncEngine: DriveSyncEngine;
  private records = new Map<string, VaultRecord>();
  private vaultId: string | null = null;
  private deviceId: string | null = null;
  private lastRecoveryKey: string | null = null;

  constructor(
    public readonly cryptoEngine: VaultCryptoEngine,
    private readonly store: LocalVaultStore,
    public readonly driveAdapter: DriveSyncAdapter,
    public readonly memoirAdapter: MemoirBridgeAdapter
  ) {
    this.syncEngine = new DriveSyncEngine(cryptoEngine, store, driveAdapter);
  }

  getLastRecoveryKey(): string | null {
    return this.lastRecoveryKey;
  }

  clearLastRecoveryKey(): void {
    this.lastRecoveryKey = null;
  }

  async getStatus(): Promise<VaultStatus> {
    const bootstrapV2 = await this.store.getMeta<VaultBootstrapV2>(META_BOOTSTRAP_V2);
    const saltV1 = await this.store.getMeta<string>(META_SALT);
    if (!bootstrapV2 && !saltV1) return 'uninitialized';
    return this.cryptoEngine.isUnlocked ? 'unlocked' : 'locked';
  }

  async getOrCreateDeviceId(): Promise<string> {
    if (this.deviceId) return this.deviceId;
    let id = await this.store.getMeta<string>(META_DEVICE_ID);
    if (!id) {
      id = `dev_${crypto.randomUUID().slice(0, 8)}`;
      await this.store.setMeta(META_DEVICE_ID, id);
    }
    this.deviceId = id;
    return id;
  }

  async getVaultMetadata(): Promise<{
    vaultId: string | null;
    deviceId: string | null;
    lastSync: SyncReport | null;
    schemaVersion?: number;
    encKid?: string | null;
    signKid?: string | null;
  }> {
    const bootstrap = await this.store.getMeta<VaultBootstrapV2>(META_BOOTSTRAP_V2);
    return {
      vaultId: this.vaultId ?? bootstrap?.vaultId ?? (await this.store.getMeta<string>(META_VAULT_ID)),
      deviceId: this.deviceId ?? (await this.store.getMeta<string>(META_DEVICE_ID)),
      lastSync: await this.store.getMeta<SyncReport>(META_LAST_SYNC),
      schemaVersion: bootstrap ? 2 : 1,
      encKid: bootstrap?.publicKeys.encKid ?? null,
      signKid: bootstrap?.publicKeys.signKid ?? null,
    };
  }

  async initializeVault(passphrase: string): Promise<{ recoveryKey: string }> {
    if (passphrase.trim().length < 6) {
      throw new Error('رمز عبور باید حداقل ۶ کاراکتر باشد.');
    }

    const { bootstrap, recoveryKeyFormatted, activeEpochId } =
      await this.cryptoEngine.createVaultV2(passphrase);
    const verifier = await this.cryptoEngine.createVerifierEnvelope(bootstrap.vaultId);

    await this.store.setMeta(META_BOOTSTRAP_V2, bootstrap);
    await this.store.setMeta(META_EPOCHS_V2, this.cryptoEngine.getEpochEnvelopes());
    await this.store.setMeta(META_ACTIVE_EPOCH_V2, activeEpochId);
    await this.store.setMeta(META_VERIFIER, verifier);
    await this.store.setMeta(META_VAULT_ID, bootstrap.vaultId);
    await this.getOrCreateDeviceId();

    this.vaultId = bootstrap.vaultId;
    this.lastRecoveryKey = recoveryKeyFormatted;
    this.records.clear();

    // If connected to a real Drive adapter exposing bootstrap sync, publish automatically
    if (this.driveAdapter.putBootstrap) {
      try {
        await this.driveAdapter.putBootstrap(bootstrap);
      } catch {
        // Offline or unauthenticated during local setup — can retry on sync
      }
    }

    return { recoveryKey: recoveryKeyFormatted };
  }

  async unlock(passphrase: string): Promise<void> {
    const bootstrapV2 = await this.store.getMeta<VaultBootstrapV2>(META_BOOTSTRAP_V2);
    if (bootstrapV2) {
      const epochs = (await this.store.getMeta<Record<string, EncryptedEnvelopeV2ModeA>>(META_EPOCHS_V2)) ?? {};
      const activeEpochId = (await this.store.getMeta<string>(META_ACTIVE_EPOCH_V2)) ?? undefined;
      try {
        await this.cryptoEngine.unlockWithBootstrapPassphrase(
          passphrase,
          bootstrapV2,
          epochs,
          activeEpochId
        );
        this.vaultId = bootstrapV2.vaultId;
        await this.store.setMeta(META_EPOCHS_V2, this.cryptoEngine.getEpochEnvelopes());
        await this.store.setMeta(META_ACTIVE_EPOCH_V2, this.cryptoEngine.currentEpochId);
        await this.getOrCreateDeviceId();
        await this.reloadFromLocalStore();
        return;
      } catch (err) {
        this.cryptoEngine.lock();
        throw new Error(`رمز عبور اشتباه است یا داده رمزنگاری‌شده معتبر نیست: ${(err as Error).message}`);
      }
    }

    // Legacy v1 fallback: unlock PBKDF2 store and read existing envelopes
    const saltB64 = await this.store.getMeta<string>(META_SALT);
    const verifier = await this.store.getMeta<EncryptedEnvelope>(META_VERIFIER);
    if (!saltB64 || !verifier) {
      throw new Error('هنوز هیچ Vault محلی ساخته نشده است.');
    }

    await this.cryptoEngine.unlockLegacyV1WithPassphrase(passphrase, fromBase64(saltB64));
    try {
      const { vaultId } = await this.cryptoEngine.verifyPassphraseEnvelope(verifier);
      this.vaultId = vaultId;
      await this.getOrCreateDeviceId();
      await this.reloadFromLocalStore();
    } catch {
      this.cryptoEngine.lock();
      throw new Error('رمز عبور اشتباه است یا داده رمزنگاری‌شده معتبر نیست.');
    }
  }

  async unlockWithRecoveryKey(recoveryKeyFormatted: string): Promise<void> {
    const bootstrapV2 = await this.store.getMeta<VaultBootstrapV2>(META_BOOTSTRAP_V2);
    if (!bootstrapV2) {
      throw new Error('Recovery Key فقط برای Vault نسخه ۲ پشتیبانی می‌شود.');
    }
    const epochs = (await this.store.getMeta<Record<string, EncryptedEnvelopeV2ModeA>>(META_EPOCHS_V2)) ?? {};
    const activeEpochId = (await this.store.getMeta<string>(META_ACTIVE_EPOCH_V2)) ?? undefined;
    try {
      await this.cryptoEngine.unlockWithRecoveryKey(
        recoveryKeyFormatted,
        bootstrapV2,
        epochs,
        activeEpochId
      );
      this.vaultId = bootstrapV2.vaultId;
      await this.getOrCreateDeviceId();
      await this.reloadFromLocalStore();
    } catch {
      this.cryptoEngine.lock();
      throw new Error('کلید بازیابی نامعتبر است.');
    }
  }

  /** Pulls remote v2 bootstrap from Drive (if present) or uploads the local one. */
  async syncRemoteBootstrap(passphrase: string): Promise<'pulled' | 'pushed' | 'unsupported'> {
    if (!this.driveAdapter.getBootstrap || !this.driveAdapter.putBootstrap) {
      return 'unsupported';
    }
    const remote = await this.driveAdapter.getBootstrap();
    if (remote) {
      await this.cryptoEngine.unlockWithBootstrapPassphrase(passphrase, remote.bootstrap);
      await this.store.setMeta(META_BOOTSTRAP_V2, remote.bootstrap);
      await this.store.setMeta(META_VAULT_ID, remote.bootstrap.vaultId);
      await this.store.setMeta(META_EPOCHS_V2, this.cryptoEngine.getEpochEnvelopes());
      await this.store.setMeta(META_ACTIVE_EPOCH_V2, this.cryptoEngine.currentEpochId);
      this.vaultId = remote.bootstrap.vaultId;
      await this.reloadFromLocalStore();
      return 'pulled';
    }

    const localBootstrap = await this.store.getMeta<VaultBootstrapV2>(META_BOOTSTRAP_V2);
    if (!localBootstrap) {
      throw new Error('هیچ Vault محلی برای آپلود وجود ندارد.');
    }
    await this.driveAdapter.putBootstrap(localBootstrap);
    return 'pushed';
  }

  lock(): void {
    this.cryptoEngine.lock();
    this.records.clear();
  }

  async wipeLocalVault(): Promise<void> {
    this.lock();
    await this.store.clearAll();
    this.vaultId = null;
    this.lastRecoveryKey = null;
  }

  private async reloadFromLocalStore(): Promise<void> {
    const envelopes = await this.store.getAllEnvelopes();
    this.records.clear();
    for (const env of envelopes) {
      if (env.namespace !== 'calendar') continue;
      const rec = await this.cryptoEngine.decryptEnvelope<VaultRecord>(
        'ecosystem:calendar:data:v2',
        env
      );
      this.records.set(rec.id, rec);
    }
  }

  private async persistRecord(record: VaultRecord): Promise<void> {
    const envelope = await this.cryptoEngine.encryptEnvelope(
      'ecosystem:calendar:data:v2',
      'calendar',
      record.id,
      record,
      record.updatedAt
    );
    await this.store.putEnvelope(envelope);
    await this.store.setMeta(META_EPOCHS_V2, this.cryptoEngine.getEpochEnvelopes());
    await this.store.setMeta(META_ACTIVE_EPOCH_V2, this.cryptoEngine.currentEpochId);
    this.records.set(record.id, record);
  }

  getEvents(): CalendarEvent[] {
    const list: CalendarEvent[] = [];
    for (const rec of this.records.values()) {
      if (rec.kind === 'event' && rec.deletedAt === null) {
        list.push(rec);
      }
    }
    return list;
  }

  getTasks(): PlannerTask[] {
    const list: PlannerTask[] = [];
    for (const rec of this.records.values()) {
      if (rec.kind === 'task' && rec.deletedAt === null) {
        list.push(rec);
      }
    }
    return list.sort((a, b) => {
      if (a.completed !== b.completed) return a.completed ? 1 : -1;
      if (b.priority !== a.priority) return b.priority - a.priority;
      return b.updatedAt.localeCompare(a.updatedAt);
    });
  }

  async createEvent(input: CreateEventInput): Promise<CalendarEvent> {
    const now = new Date().toISOString();
    const deviceId = await this.getOrCreateDeviceId();
    const event: CalendarEvent = {
      id: crypto.randomUUID(),
      kind: 'event',
      title: input.title.trim(),
      description: input.description?.trim() ?? '',
      dayKey: input.dayKey,
      allDay: input.allDay,
      startTime: input.allDay ? '' : (input.startTime ?? '09:00'),
      endTime: input.allDay ? '' : (input.endTime ?? '10:00'),
      color: input.color ?? '#6366f1',
      tags: input.tags ?? [],
      recurrence: input.recurrence,
      memoirLinks: input.memoirLinks ?? [],
      createdAt: now,
      updatedAt: now,
      deletedAt: null,
      rev: 1,
      deviceId,
    };
    await this.persistRecord(event);
    return event;
  }

  async updateEvent(id: string, patch: Partial<CreateEventInput>): Promise<CalendarEvent> {
    const existing = this.records.get(id);
    if (!existing || existing.kind !== 'event') {
      throw new Error('Event not found.');
    }
    const deviceId = await this.getOrCreateDeviceId();
    const allDay = patch.allDay ?? existing.allDay;
    const updated: CalendarEvent = {
      ...existing,
      title: patch.title !== undefined ? patch.title.trim() : existing.title,
      description:
        patch.description !== undefined ? patch.description.trim() : existing.description,
      dayKey: patch.dayKey ?? existing.dayKey,
      allDay,
      startTime: allDay ? '' : (patch.startTime ?? existing.startTime),
      endTime: allDay ? '' : (patch.endTime ?? existing.endTime),
      color: patch.color ?? existing.color,
      tags: patch.tags ?? existing.tags,
      recurrence: 'recurrence' in patch ? patch.recurrence : existing.recurrence,
      memoirLinks: patch.memoirLinks ?? existing.memoirLinks,
      updatedAt: new Date().toISOString(),
      rev: existing.rev + 1,
      deviceId,
    };
    await this.persistRecord(updated);
    return updated;
  }

  async deleteRecord(id: string): Promise<void> {
    const existing = this.records.get(id);
    if (!existing) return;
    const now = new Date().toISOString();
    const deviceId = await this.getOrCreateDeviceId();
    const tombstone: VaultRecord = {
      ...existing,
      deletedAt: now,
      updatedAt: now,
      rev: existing.rev + 1,
      deviceId,
    };
    await this.persistRecord(tombstone);
  }

  async createTask(input: CreateTaskInput): Promise<PlannerTask> {
    const now = new Date().toISOString();
    const deviceId = await this.getOrCreateDeviceId();
    const task: PlannerTask = {
      id: crypto.randomUUID(),
      kind: 'task',
      title: input.title.trim(),
      notes: input.notes?.trim() ?? '',
      dayKey: input.dayKey,
      completed: false,
      priority: input.priority ?? 2,
      tags: input.tags ?? [],
      linkedEventId: input.linkedEventId,
      memoirLinks: input.memoirLinks ?? [],
      createdAt: now,
      updatedAt: now,
      deletedAt: null,
      rev: 1,
      deviceId,
    };
    await this.persistRecord(task);
    return task;
  }

  async toggleTask(id: string): Promise<PlannerTask> {
    const existing = this.records.get(id);
    if (!existing || existing.kind !== 'task') {
      throw new Error('Task not found.');
    }
    const deviceId = await this.getOrCreateDeviceId();
    const updated: PlannerTask = {
      ...existing,
      completed: !existing.completed,
      updatedAt: new Date().toISOString(),
      rev: existing.rev + 1,
      deviceId,
    };
    await this.persistRecord(updated);
    return updated;
  }

  async linkMemoirToEvent(eventId: string, link: MemoirLink): Promise<CalendarEvent> {
    const existing = this.records.get(eventId);
    if (!existing || existing.kind !== 'event') {
      throw new Error('Event not found.');
    }
    const dedup = existing.memoirLinks.filter(
      (l) => l.memoirEntryId !== link.memoirEntryId
    );
    return this.updateEvent(eventId, { memoirLinks: [...dedup, link] });
  }

  async syncWithDrive(): Promise<SyncReport> {
    if (!this.vaultId) throw new Error('Vault is not initialized.');
    const report = await this.syncEngine.sync(this.vaultId);
    await this.store.setMeta(META_LAST_SYNC, report);
    await this.store.setMeta(META_EPOCHS_V2, this.cryptoEngine.getEpochEnvelopes());
    await this.store.setMeta(META_ACTIVE_EPOCH_V2, this.cryptoEngine.currentEpochId);
    await this.reloadFromLocalStore();
    return report;
  }

  async listRemoteDriveBlobs(): Promise<
    Array<DriveBlobMeta & { previewJson: string }>
  > {
    const metas = await this.driveAdapter.listBlobs('cal/');
    const detailed = [];
    for (const meta of metas) {
      const blob = await this.driveAdapter.getBlob(meta.blobId);
      let previewJson = '';
      if (blob) {
        previewJson = new TextDecoder().decode(blob.data);
      }
      detailed.push({ ...meta, previewJson });
    }
    return detailed;
  }

  async getMemoirSummaries(startDay: DayKey, endDay: DayKey): Promise<MemoirDaySummary[]> {
    return this.memoirAdapter.getSummariesForRange(startDay, endDay);
  }

  async createMemoirEntryForDay(input: {
    dayKey: DayKey;
    title: string;
    excerpt?: string;
    mood?: string;
    linkedEventId?: string;
  }): Promise<MemoirDaySummary> {
    const created = await this.memoirAdapter.createOrUpdateDayEntry(input);
    if (input.linkedEventId) {
      await this.linkMemoirToEvent(input.linkedEventId, {
        memoirEntryId: created.entryId,
        dayKey: input.dayKey,
        relation: 'REFLECTION',
        titleHint: created.titlePreview,
      });
    }
    return created;
  }

  async exportEncryptedBackup(): Promise<string> {
    const bootstrap = await this.store.getMeta<VaultBootstrapV2>(META_BOOTSTRAP_V2);
    const vaultId = this.vaultId ?? bootstrap?.vaultId ?? (await this.store.getMeta<string>(META_VAULT_ID));
    if (!bootstrap || !vaultId) {
      throw new Error('Vault metadata is incomplete.');
    }

    const envelopes = await this.store.getAllEnvelopes();
    const activeEpochId = (await this.store.getMeta<string>(META_ACTIVE_EPOCH_V2)) ?? (await this.cryptoEngine.ensureActiveEpoch());
    const bundle: VaultExportBundleV2 = {
      format: 'zk-calendar-vault-backup',
      version: 2,
      exportedAt: new Date().toISOString(),
      vaultId,
      bootstrap,
      activeEpochId,
      epochs: this.cryptoEngine.getEpochEnvelopes(),
      envelopes,
    };
    return JSON.stringify(bundle, null, 2);
  }

  /**
   * Imports either:
   * - `version: 2` Hybrid PQC `.zkcal.json` bundle, OR
   * - `version: 1` legacy PBKDF2-SHA256 `.zkcal.json` bundle (migrating all records to v2 Mode B!).
   */
  async importEncryptedBackup(jsonText: string, passphrase: string): Promise<number> {
    const bundle = JSON.parse(jsonText) as VaultExportBundle;
    if (bundle.format !== 'zk-calendar-vault-backup') {
      throw new Error('فرمت فایل پشتیبان معتبر نیست.');
    }

    if (bundle.version === 2) {
      const testEngine = new VaultCryptoEngine();
      await testEngine.unlockWithBootstrapPassphrase(
        passphrase,
        bundle.bootstrap,
        bundle.epochs,
        bundle.activeEpochId
      );
      testEngine.lock();

      await this.store.clearAll();
      await this.store.setMeta(META_BOOTSTRAP_V2, bundle.bootstrap);
      await this.store.setMeta(META_EPOCHS_V2, bundle.epochs);
      await this.store.setMeta(META_ACTIVE_EPOCH_V2, bundle.activeEpochId);
      await this.store.setMeta(META_VAULT_ID, bundle.vaultId);
      for (const env of bundle.envelopes) {
        await this.store.putEnvelope(env);
      }
      await this.unlock(passphrase);
      return bundle.envelopes.length;
    }

    if (bundle.version === 1) {
      const legacyBundle = bundle as VaultExportBundleV1;
      const legacyTest = new VaultCryptoEngine();
      await legacyTest.unlockLegacyV1WithPassphrase(
        passphrase,
        fromBase64(legacyBundle.saltBase64),
        legacyBundle.kdf.iterations ?? 600_000
      );
      await legacyTest.verifyPassphraseEnvelope(legacyBundle.verifier as EncryptedEnvelopeV1);

      // Decrypt legacy records in RAM before clearing local store
      const migratedRecords: VaultRecord[] = [];
      for (const env of legacyBundle.envelopes) {
        if (env.namespace !== 'calendar') continue;
        const rec = await legacyTest.decryptEnvelope<VaultRecord>(
          'ecosystem:calendar:data:v1',
          env
        );
        migratedRecords.push(rec);
      }
      legacyTest.lock();

      // Upgrade cleanly into a fresh v2 Hybrid PQC vault keeping the original vaultId
      await this.store.clearAll();
      const { bootstrap, recoveryKeyFormatted, activeEpochId } =
        await this.cryptoEngine.createVaultV2(passphrase, { vaultId: legacyBundle.vaultId });
      const verifier = await this.cryptoEngine.createVerifierEnvelope(bootstrap.vaultId);

      await this.store.setMeta(META_BOOTSTRAP_V2, bootstrap);
      await this.store.setMeta(META_EPOCHS_V2, this.cryptoEngine.getEpochEnvelopes());
      await this.store.setMeta(META_ACTIVE_EPOCH_V2, activeEpochId);
      await this.store.setMeta(META_VERIFIER, verifier);
      await this.store.setMeta(META_VAULT_ID, bootstrap.vaultId);
      await this.getOrCreateDeviceId();

      this.vaultId = bootstrap.vaultId;
      this.lastRecoveryKey = recoveryKeyFormatted;
      this.records.clear();

      for (const rec of migratedRecords) {
        await this.persistRecord(rec);
      }
      return migratedRecords.length;
    }

    throw new Error('نسخه فایل پشتیبان پشتیبانی نمی‌شود.');
  }
}
