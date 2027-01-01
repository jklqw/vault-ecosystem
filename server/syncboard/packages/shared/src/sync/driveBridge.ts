/**
 * Canonical v2 Drive `sbd/` Bidirectional Sync Bridge for SyncBoard.
 * Matches `ECOSYSTEM_PQC_SPEC.md` §11.3 and `vault-sync-android-main`'s `SyncBoardPayloadMapper`.
 *
 * CRITICAL Phase 4 invariant:
 * Always scopes Mode B epoch IDs to `ep_sbd_<YYYY_MM_DD>` so epochs never collide
 * with `ep_cal_<date>` or `ep_mem_<date>` inside a shared `VaultCryptoV2` instance.
 */
import {
  DriveBlobSyncClient,
  utf8Encode,
  type HybridSignPublicKey,
  type SyncManifestV2,
  type SyncableRecordBase,
  type VaultBootstrapV2,
  type VaultCryptoV2,
} from '@jklqw/ecosystem-pqc';

export type SyncBoardDocTypeV2 =
  'MARKDOWN' | 'CODE' | 'WHITEBOARD' | 'DOC' | 'SHEET' | 'IMPORTED_FILE';

export interface SyncBoardDocRecordV2 extends SyncableRecordBase {
  kind: 'syncboard_doc';
  title: string;
  docType: SyncBoardDocTypeV2;
  content: string; // UTF-8 string or "base64:<b64url>"
  yjsSnapshotBase64?: string;
  mimeType: string;
  language?: string;
  folderPath: string;
  sizeBytes: number;
  sourceAppHint: string;
}

export interface SyncBoardFolderRecordV2 extends SyncableRecordBase {
  kind: 'drive_folder';
  name: string;
  parentPath: string;
}

export interface SyncBoardUnknownRecordV2 extends SyncableRecordBase {
  kind: string;
  [key: string]: unknown;
}

export type AnySyncBoardNamespaceRecord =
  SyncBoardDocRecordV2 | SyncBoardFolderRecordV2 | SyncBoardUnknownRecordV2;

export function defaultSbdEpochId(date = new Date()): string {
  return `ep_sbd_${date.toISOString().slice(0, 10).replace(/-/g, '_')}`;
}

export function normalizeFolderPath(folderPath?: string | null): string {
  if (!folderPath) return '/';
  const cleaned = folderPath.trim().replace(/\\/g, '/').replace(/\/+/g, '/');
  if (!cleaned || cleaned === '/') return '/';
  return cleaned.startsWith('/') ? cleaned.replace(/\/+$/, '') : `/${cleaned.replace(/\/+$/, '')}`;
}

export function buildCanonicalSyncBoardDocV2(input: {
  id: string;
  title: string;
  docType: SyncBoardDocTypeV2;
  content: string;
  yjsSnapshotBase64?: string;
  mimeType?: string;
  language?: string;
  folderPath?: string | null;
  sourceAppHint?: string;
  createdAt?: string;
  updatedAt?: string;
  deletedAt?: string | null;
  rev?: number;
  deviceId: string;
}): SyncBoardDocRecordV2 {
  const now = new Date().toISOString();
  const mimeType =
    input.mimeType ??
    (input.docType === 'MARKDOWN'
      ? 'text/markdown'
      : input.docType === 'CODE'
        ? 'text/plain'
        : input.docType === 'WHITEBOARD'
          ? 'application/vnd.syncboard.whiteboard+json'
          : 'application/octet-stream');
  const sizeBytes = utf8Encode(input.content).byteLength;

  return {
    id: input.id.startsWith('sbd_') ? input.id : `sbd_${input.id}`,
    kind: 'syncboard_doc',
    title: input.title,
    docType: input.docType,
    content: input.content,
    ...(input.yjsSnapshotBase64 !== undefined
      ? { yjsSnapshotBase64: input.yjsSnapshotBase64 }
      : {}),
    mimeType,
    ...(input.language !== undefined ? { language: input.language } : {}),
    folderPath: normalizeFolderPath(input.folderPath),
    sizeBytes,
    sourceAppHint: input.sourceAppHint ?? 'syncboard_web',
    createdAt: input.createdAt ?? now,
    updatedAt: input.updatedAt ?? now,
    deletedAt: input.deletedAt ?? null,
    rev: Math.max(1, input.rev ?? 1),
    deviceId: input.deviceId,
  };
}

export interface SyncBoardDriveBridgeConfig {
  driveBaseUrl: string;
  getAuthToken: () => Promise<string> | string;
  fetchImpl?: typeof fetch;
  serverPublicKey?: HybridSignPublicKey;
  strictServerSignature?: boolean;
}

export interface SyncBoardBridgeResult {
  pushed: number;
  pulled: number;
  conflictsResolved: number;
  manifest: SyncManifestV2;
  /** Parsed `kind: "syncboard_doc"` records received from remote. */
  documents: SyncBoardDocRecordV2[];
  /** Parsed `kind: "drive_folder"` records received from remote. */
  folders: SyncBoardFolderRecordV2[];
  /** Non-document records (e.g. Android `launcher_layout`) preserved untouched. */
  ignoredCount: number;
}

/**
 * Bidirectional Drive `sbd/` sync bridge using `@jklqw/ecosystem-pqc` `DriveBlobSyncClient`.
 * Enforces `ETag`/`If-Match`, `X-Ciphertext-SHA256`, `HYBRID-MLDSA87-ED25519` verification,
 * `ep_sbd_<date>` epoch scoping, and preserves unknown `kind` records (like `launcher_layout`).
 */
export class SyncBoardDriveBridge {
  public readonly client: DriveBlobSyncClient;

  constructor(config: SyncBoardDriveBridgeConfig) {
    this.client = new DriveBlobSyncClient({
      baseUrl: config.driveBaseUrl,
      getAuthToken: config.getAuthToken,
      ...(config.fetchImpl !== undefined ? { fetchImpl: config.fetchImpl } : {}),
      ...(config.serverPublicKey !== undefined ? { serverPublicKey: config.serverPublicKey } : {}),
      ...(config.strictServerSignature !== undefined
        ? { strictServerSignature: config.strictServerSignature }
        : {}),
    });
  }

  async fetchServerPublicKey() {
    return this.client.fetchServerPublicKey();
  }

  async getBootstrap() {
    return this.client.getBootstrap();
  }

  async putBootstrap(bootstrap: VaultBootstrapV2, expectedEtag?: string) {
    return this.client.putBootstrap(bootstrap, expectedEtag);
  }

  async syncNamespace(options: {
    vault: VaultCryptoV2;
    localRecords: AnySyncBoardNamespaceRecord[];
    onDocument?: (doc: SyncBoardDocRecordV2) => Promise<void> | void;
    onFolder?: (folder: SyncBoardFolderRecordV2) => Promise<void> | void;
    epochId?: string;
    maxRetries?: number;
  }): Promise<SyncBoardBridgeResult> {
    const documents: SyncBoardDocRecordV2[] = [];
    const folders: SyncBoardFolderRecordV2[] = [];
    let ignoredCount = 0;

    const result = await this.client.syncModule<AnySyncBoardNamespaceRecord>({
      crypto: options.vault,
      namespace: 'syncboard',
      prefix: 'sbd',
      localRecords: options.localRecords,
      epochId: options.epochId ?? defaultSbdEpochId(),
      ...(options.maxRetries !== undefined ? { maxRetries: options.maxRetries } : {}),
      saveRemoteRecord: async (remoteRec) => {
        if (remoteRec.kind === 'syncboard_doc') {
          const doc = remoteRec as SyncBoardDocRecordV2;
          documents.push(doc);
          await options.onDocument?.(doc);
        } else if (remoteRec.kind === 'drive_folder') {
          const folder = remoteRec as SyncBoardFolderRecordV2;
          folders.push(folder);
          await options.onFolder?.(folder);
        } else {
          // Preserve & ignore Android-only records such as `launcher_layout`
          ignoredCount += 1;
        }
      },
    });

    return {
      pushed: result.pushed,
      pulled: result.pulled,
      conflictsResolved: result.conflictsResolved,
      manifest: result.manifest,
      documents,
      folders,
      ignoredCount,
    };
  }
}
