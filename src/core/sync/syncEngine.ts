import type { DriveSyncAdapter } from '../../adapters/contracts';
import type { VaultCryptoEngine } from '../crypto/engine';
import type {
  EncryptedEnvelope,
  EncryptedEnvelopeV2ModeA,
  ManifestEntry,
  SyncManifest,
  SyncReport,
  VaultRecord,
} from '../domain/types';
import type { LocalVaultStore } from '../storage/vaultDb';

const MANIFEST_BLOB_ID = 'cal/manifest.enc';

/**
 * Deterministic Last-Write-Wins comparator.
 * Returns > 0 if `a` wins over `b`, < 0 if `b` wins, 0 if identical.
 */
export function compareRecordVersions(a: VaultRecord, b: VaultRecord): number {
  if (a.updatedAt !== b.updatedAt) {
    return a.updatedAt > b.updatedAt ? 1 : -1;
  }
  if (a.rev !== b.rev) {
    return a.rev - b.rev;
  }
  return a.deviceId.localeCompare(b.deviceId);
}

export class DriveSyncEngine {
  constructor(
    private readonly cryptoEngine: VaultCryptoEngine,
    private readonly localStore: LocalVaultStore,
    private readonly drive: DriveSyncAdapter
  ) {}

  async sync(vaultId: string): Promise<SyncReport> {
    if (!this.cryptoEngine.isUnlocked) {
      throw new Error('Cannot sync while vault is locked.');
    }

    // Retry once on optimistic concurrency conflict (ETag mismatch)
    for (let attempt = 0; attempt < 2; attempt += 1) {
      try {
        return await this.performSyncPass(vaultId);
      } catch (err) {
        const isConflict =
          err instanceof Error && err.message.includes('SYNC_CONFLICT');
        if (!isConflict || attempt === 1) throw err;
      }
    }

    throw new Error('Sync failed after retry.');
  }

  private async performSyncPass(vaultId: string): Promise<SyncReport> {
    let pushed = 0;
    let pulled = 0;
    let conflictsResolved = 0;

    // 1. Load & decrypt remote manifest if it exists (supports v2 Mode A and legacy v1)
    const remoteManifestBlob = await this.drive.getBlob(MANIFEST_BLOB_ID);
    let remoteManifest: SyncManifest | null = null;
    let remoteManifestEtag: string | undefined;

    if (remoteManifestBlob) {
      remoteManifestEtag = remoteManifestBlob.etag;
      const env = this.cryptoEngine.decodeEnvelopeBytes(remoteManifestBlob.data);
      remoteManifest = await this.cryptoEngine.decryptEnvelope<SyncManifest>(
        'ecosystem:drive:sync:v2',
        env
      );
      if (remoteManifest.epochs && this.cryptoEngine.isV2Unlocked) {
        await this.cryptoEngine.hydrateEpochs(
          remoteManifest.epochs as Record<string, EncryptedEnvelopeV2ModeA>,
          remoteManifest.activeEpochId
        );
      }
    }

    const activeEpochId = this.cryptoEngine.isV2Unlocked
      ? await this.cryptoEngine.ensureActiveEpoch()
      : 'ep_legacy';

    // 2. Load & decrypt local envelopes
    const localEnvelopes = await this.localStore.getAllEnvelopes();
    const localMap = new Map<string, { envelope: EncryptedEnvelope; record: VaultRecord }>();

    for (const env of localEnvelopes) {
      if (env.namespace !== 'calendar') continue;
      const record = await this.cryptoEngine.decryptEnvelope<VaultRecord>(
        'ecosystem:calendar:data:v2',
        env
      );
      localMap.set(record.id, { envelope: env, record });
    }

    const mergedRecords: Record<string, ManifestEntry> = {};
    const remoteEntries = remoteManifest?.records ?? {};
    const allIds = new Set<string>([
      ...localMap.keys(),
      ...Object.keys(remoteEntries),
    ]);

    // 3. Reconcile every record ID
    for (const recordId of allIds) {
      const localItem = localMap.get(recordId);
      const remoteMeta = remoteEntries[recordId];
      const blobId =
        remoteMeta?.blobId ?? this.cryptoEngine.deriveBlindBlobId(recordId, 'cal');

      if (localItem && !remoteMeta) {
        const bytes = this.cryptoEngine.encodeEnvelopeBytes(localItem.envelope);
        const putRes = await this.drive.putBlob(blobId, bytes, undefined, {
          dataType: 'calendar',
          blobKind: 'record',
        });
        pushed += 1;
        mergedRecords[recordId] = {
          recordId,
          blobId,
          dataType: 'calendar',
          keyId: localItem.envelope.v === 2 ? localItem.envelope.keyId : activeEpochId,
          wireSha256: putRes.wireSha256,
          ciphertextSha256: localItem.envelope.ciphertextSha256,
          updatedAt: localItem.record.updatedAt,
          rev: localItem.record.rev,
          deleted: localItem.record.deletedAt !== null,
        };
      } else if (!localItem && remoteMeta) {
        const remoteBlob = await this.drive.getBlob(remoteMeta.blobId);
        if (remoteBlob) {
          const remoteEnv = this.cryptoEngine.decodeEnvelopeBytes(remoteBlob.data);
          await this.cryptoEngine.decryptEnvelope<VaultRecord>(
            'ecosystem:calendar:data:v2',
            remoteEnv
          );
          await this.localStore.putEnvelope(remoteEnv);
          pulled += 1;
          mergedRecords[recordId] = remoteMeta;
        }
      } else if (localItem && remoteMeta) {
        if (
          localItem.record.updatedAt === remoteMeta.updatedAt &&
          localItem.record.rev === remoteMeta.rev
        ) {
          mergedRecords[recordId] = remoteMeta;
          continue;
        }

        const remoteBlob = await this.drive.getBlob(remoteMeta.blobId);
        if (!remoteBlob) {
          const bytes = this.cryptoEngine.encodeEnvelopeBytes(localItem.envelope);
          const putRes = await this.drive.putBlob(blobId, bytes, undefined, {
            dataType: 'calendar',
            blobKind: 'record',
          });
          pushed += 1;
          mergedRecords[recordId] = {
            recordId,
            blobId,
            dataType: 'calendar',
            keyId: localItem.envelope.v === 2 ? localItem.envelope.keyId : activeEpochId,
            wireSha256: putRes.wireSha256,
            ciphertextSha256: localItem.envelope.ciphertextSha256,
            updatedAt: localItem.record.updatedAt,
            rev: localItem.record.rev,
            deleted: localItem.record.deletedAt !== null,
          };
          continue;
        }

        const remoteEnv = this.cryptoEngine.decodeEnvelopeBytes(remoteBlob.data);
        const remoteRec = await this.cryptoEngine.decryptEnvelope<VaultRecord>(
          'ecosystem:calendar:data:v2',
          remoteEnv
        );

        const cmp = compareRecordVersions(localItem.record, remoteRec);
        conflictsResolved += 1;

        if (cmp >= 0) {
          const bytes = this.cryptoEngine.encodeEnvelopeBytes(localItem.envelope);
          const putRes = await this.drive.putBlob(blobId, bytes, remoteBlob.etag, {
            dataType: 'calendar',
            blobKind: 'record',
          });
          pushed += 1;
          mergedRecords[recordId] = {
            recordId,
            blobId,
            dataType: 'calendar',
            keyId: localItem.envelope.v === 2 ? localItem.envelope.keyId : activeEpochId,
            wireSha256: putRes.wireSha256,
            ciphertextSha256: localItem.envelope.ciphertextSha256,
            updatedAt: localItem.record.updatedAt,
            rev: localItem.record.rev,
            deleted: localItem.record.deletedAt !== null,
          };
        } else {
          await this.localStore.putEnvelope(remoteEnv);
          pulled += 1;
          mergedRecords[recordId] = remoteMeta;
        }
      }
    }

    // 4. Encrypt & publish updated v2 manifest (Mode A with Mode A-wrapped EpochKeys)
    const syncedAt = new Date().toISOString();
    const nextManifest: SyncManifest = {
      schemaVersion: 2,
      vaultId,
      module: 'calendar',
      activeEpochId,
      epochs: this.cryptoEngine.getEpochEnvelopes(),
      updatedAt: syncedAt,
      records: mergedRecords,
    };

    const manifestEnv = await this.cryptoEngine.encryptEnvelope(
      'ecosystem:drive:sync:v2',
      'manifest',
      'manifest',
      nextManifest,
      syncedAt,
      { forceModeA: true }
    );

    await this.drive.putBlob(
      MANIFEST_BLOB_ID,
      this.cryptoEngine.encodeEnvelopeBytes(manifestEnv),
      remoteManifestEtag,
      { dataType: 'manifest', blobKind: 'manifest' }
    );

    const blobs = await this.drive.listBlobs('cal/');
    return {
      pushed,
      pulled,
      conflictsResolved,
      syncedAt,
      remoteBlobCount: blobs.length,
    };
  }
}
