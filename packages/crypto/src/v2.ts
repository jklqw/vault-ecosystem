/**
 * Unified Hybrid Post-Quantum Cryptography (v2) & Drive `mem/` Sync Bridge for MEMOIR.
 * Powered by `@jklqw/ecosystem-pqc` (pure TypeScript, zero WASM, CSP-safe under `script-src 'self'`).
 * Preserves 100% dual-read compatibility with MEMOIR v1 (256B-padded, 16B salt, `memoir:v1|...` AAD).
 */
import {
  DriveBlobSyncClient,
  VaultCryptoV2,
  aesGcmDecrypt,
  aesGcmEncrypt,
  b64urlDecode,
  b64urlEncode,
  decryptLegacyMemoirV1Envelope,
  randomBytes,
  utf8Decode,
  utf8Encode,
  zeroize,
  type Argon2idParams,
  type EncryptedEnvelopeV2,
  type EncryptedEnvelopeV2ModeA,
  type EncryptedEnvelopeV2ModeB,
  type HybridEncPublicKey,
  type HybridSignPublicKey,
  type MemoirEnvelopeV1,
  type MemoirRecordV2,
  type SyncManifestV2,
  type VaultBootstrapV2,
} from '@jklqw/ecosystem-pqc';

export type CanonicalMemoirMood =
  | 'peaceful'
  | 'reflective'
  | 'grateful'
  | 'melancholy'
  | 'turbulent'
  | 'focused';

const CANONICAL_MOODS = new Set<CanonicalMemoirMood>([
  'peaceful',
  'reflective',
  'grateful',
  'melancholy',
  'turbulent',
  'focused',
]);

/** Maps English, legacy aliases, and Persian UI mood labels to canonical v2 mood values. */
export function normalizeMemoirMood(mood?: string | null): CanonicalMemoirMood | null {
  if (!mood) return null;
  const trimmed = mood.trim();
  const lower = trimmed.toLowerCase();
  if (CANONICAL_MOODS.has(lower as CanonicalMemoirMood)) {
    return lower as CanonicalMemoirMood;
  }
  const map: Record<string, CanonicalMemoirMood> = {
    calm: 'peaceful',
    'آرام': 'peaceful',
    'تامل‌برانگیز': 'reflective',
    'تأمل‌برانگیز': 'reflective',
    'سپاسگزار': 'grateful',
    'غمگین': 'melancholy',
    'آشفته': 'turbulent',
    'متمرکز': 'focused',
  };
  return map[trimmed] ?? map[lower] ?? null;
}

/** Derives canonical Gregorian `YYYY-MM-DD` dayKey from an ISO timestamp or date string. */
export function toDayKey(entryDate: string): string {
  const match = /^(\d{4}-\d{2}-\d{2})/.exec(entryDate.trim());
  if (match) return match[1]!;
  return new Date(entryDate).toISOString().slice(0, 10);
}

/** Builds a canonical `ECOSYSTEM_PQC_SPEC.md` §11.1 `MemoirRecordV2` plaintext record. */
export function buildCanonicalMemoirRecordV2(input: {
  id: string;
  entryDate: string;
  dayKey?: string;
  title: string;
  bodyMarkdown: string;
  mood?: string | null;
  tags?: string[];
  isPinned?: boolean;
  isTimeCapsule?: boolean;
  unlockAt?: string | null;
  attachmentIds?: string[];
  createdAt?: string;
  updatedAt?: string;
  deletedAt?: string | null;
  rev?: number;
  deviceId: string;
}): MemoirRecordV2 {
  const now = new Date().toISOString();
  const entryDate = input.entryDate.includes('T')
    ? input.entryDate
    : `${toDayKey(input.entryDate)}T12:00:00.000Z`;
  return {
    id: input.id,
    dayKey: input.dayKey ?? toDayKey(entryDate),
    entryDate,
    title: input.title,
    bodyMarkdown: input.bodyMarkdown,
    mood: normalizeMemoirMood(input.mood),
    tags: input.tags ?? [],
    isPinned: input.isPinned ?? false,
    isTimeCapsule: input.isTimeCapsule ?? false,
    unlockAt: input.unlockAt ?? null,
    attachmentIds: input.attachmentIds ?? [],
    schemaVersion: 2,
    createdAt: input.createdAt ?? now,
    updatedAt: input.updatedAt ?? now,
    deletedAt: input.deletedAt ?? null,
    rev: Math.max(1, input.rev ?? 1),
    deviceId: input.deviceId,
  };
}

export interface MemoirVaultV2CreateResult {
  vault: VaultCryptoV2;
  bootstrap: VaultBootstrapV2;
  recoveryKeyFormatted: string;
  activeEpochId: string;
  wrappedEpochEnvelope: EncryptedEnvelopeV2ModeA;
}

/** Creates a Hybrid PQC v2 MEMOIR vault (32B Argon2id salt, ML-KEM-1024+X25519, ML-DSA-87+Ed25519). */
export async function createMemoirVaultV2(
  passphrase: string,
  options: { vaultId?: string; argon2Params?: Argon2idParams; epochId?: string } = {},
): Promise<MemoirVaultV2CreateResult> {
  const vault = new VaultCryptoV2();
  const { bootstrap, recoveryKeyFormatted } = await vault.createVault(passphrase, options);
  const epochId =
    options.epochId ?? `ep_mem_${new Date().toISOString().slice(0, 10).replace(/-/g, '_')}`;
  const { wrappedEnvelope } = await vault.createEpoch(epochId);
  return {
    vault,
    bootstrap,
    recoveryKeyFormatted,
    activeEpochId: epochId,
    wrappedEpochEnvelope: wrappedEnvelope,
  };
}

export async function unlockMemoirVaultV2(
  passphrase: string,
  bootstrap: VaultBootstrapV2,
  wrappedEpochs: Record<string, EncryptedEnvelopeV2ModeA> = {},
): Promise<VaultCryptoV2> {
  const vault = new VaultCryptoV2();
  await vault.unlockWithPassphrase(passphrase, bootstrap);
  for (const env of Object.values(wrappedEpochs)) {
    await vault.loadEpochFromEnvelope(env);
  }
  return vault;
}

export async function recoverMemoirVaultV2(
  recoveryKeyFormatted: string,
  bootstrap: VaultBootstrapV2,
  wrappedEpochs: Record<string, EncryptedEnvelopeV2ModeA> = {},
): Promise<VaultCryptoV2> {
  const vault = new VaultCryptoV2();
  await vault.unlockWithRecoveryKey(recoveryKeyFormatted, bootstrap);
  for (const env of Object.values(wrappedEpochs)) {
    await vault.loadEpochFromEnvelope(env);
  }
  return vault;
}

/** Encrypts a canonical v2 memory record using Mode B (`PQC-EPOCH-AES-256-GCM`). */
export async function encryptMemoirMemoryV2(
  vault: VaultCryptoV2,
  record: MemoirRecordV2,
  epochId: string,
): Promise<EncryptedEnvelopeV2ModeB> {
  return vault.encryptEnvelopeModeB(
    'memoir',
    record.id,
    utf8Encode(JSON.stringify(record)),
    epochId,
    record.updatedAt,
  );
}

/** Decrypts a v2 memory envelope (Mode A or Mode B). */
export async function decryptMemoirMemoryV2(
  vault: VaultCryptoV2,
  envelope: EncryptedEnvelopeV2,
  expectedSignerPub?: HybridSignPublicKey,
): Promise<MemoirRecordV2> {
  const plain = await vault.decryptEnvelopeAuto(envelope, { expectedSignerPub });
  return JSON.parse(utf8Decode(plain)) as MemoirRecordV2;
}

/**
 * Dual-read memory decryptor: handles BOTH:
 * - Hybrid PQC v2 envelopes (Mode A & Mode B)
 * - Legacy MEMOIR v1 envelopes (256B-padded, base64url, `memoir:v1|memory|...` AAD)
 */
export async function decryptMemoirMemoryAuto(
  input: EncryptedEnvelopeV2 | MemoirEnvelopeV1,
  options: {
    vaultV2?: VaultCryptoV2;
    memoirV1DekRaw?: Uint8Array;
    expectedSignerPub?: HybridSignPublicKey;
    fallbackMeta?: { id: string; entryDate: string; updatedAt: string; deviceId?: string };
  },
): Promise<MemoirRecordV2> {
  if ('v' in input && input.v === 2) {
    if (!options.vaultV2) {
      throw new Error('vaultV2 is required to decrypt v2 Hybrid PQC memory envelopes.');
    }
    return decryptMemoirMemoryV2(options.vaultV2, input, options.expectedSignerPub);
  }

  if ('envelopeVersion' in input && input.envelopeVersion === 1) {
    if (!options.memoirV1DekRaw) {
      throw new Error('memoirV1DekRaw is required to decrypt legacy MEMOIR v1 envelopes.');
    }
    const plainBytes = await decryptLegacyMemoirV1Envelope(input, options.memoirV1DekRaw);
    const parsed = JSON.parse(utf8Decode(plainBytes)) as {
      title?: string;
      bodyMarkdown?: string;
      mood?: string | null;
      tags?: string[];
      dayKey?: string;
      rev?: number;
      deviceId?: string;
      attachmentIds?: string[];
      isPinned?: boolean;
      isTimeCapsule?: boolean;
      unlockAt?: string | null;
    };
    const entryDate = options.fallbackMeta?.entryDate ?? new Date().toISOString();
    return buildCanonicalMemoirRecordV2({
      id: input.memoryId,
      entryDate,
      dayKey: parsed.dayKey ?? toDayKey(entryDate),
      title: parsed.title ?? '',
      bodyMarkdown: parsed.bodyMarkdown ?? '',
      mood: parsed.mood ?? null,
      tags: Array.isArray(parsed.tags) ? parsed.tags : [],
      isPinned: parsed.isPinned ?? false,
      isTimeCapsule: parsed.isTimeCapsule ?? false,
      unlockAt: parsed.unlockAt ?? null,
      attachmentIds: parsed.attachmentIds ?? [],
      createdAt: options.fallbackMeta?.updatedAt ?? entryDate,
      updatedAt: options.fallbackMeta?.updatedAt ?? entryDate,
      rev: parsed.rev ?? 1,
      deviceId: parsed.deviceId ?? options.fallbackMeta?.deviceId ?? 'memoir_v1_legacy',
    });
  }

  throw new Error('Unsupported MEMOIR envelope format.');
}

export interface EncryptedAttachmentV2Result {
  fileCiphertextBytes: Uint8Array;
  fileNonce: string; // b64url 12B
  wrappedFileKeyEnvelope: EncryptedEnvelopeV2ModeA; // Mode A ML-KEM-1024+X25519
}

/**
 * Encrypts attachment binary bytes with a fresh 32B `FileKey` and wraps the `FileKey`
 * using Hybrid PQC **Mode A** (`ML-KEM-1024+X25519+AES-256-GCM`).
 */
export async function encryptMemoirAttachmentV2(
  vault: VaultCryptoV2,
  attachmentId: string,
  rawFileBytes: Uint8Array,
  recipientPub?: HybridEncPublicKey,
): Promise<EncryptedAttachmentV2Result> {
  const fileKey = randomBytes(32);
  const fileNonce = randomBytes(12);
  const aad = utf8Encode(`v2|memoir|attachment:${attachmentId}`);
  const fileCiphertextBytes = await aesGcmEncrypt(fileKey, fileNonce, rawFileBytes, aad);
  const wrappedFileKeyEnvelope = await vault.encryptEnvelopeModeA(
    'memoir',
    `filekey:${attachmentId}`,
    fileKey,
    recipientPub ?? vault.encryptionPublicKey,
  );
  zeroize(fileKey);
  return {
    fileCiphertextBytes,
    fileNonce: b64urlEncode(fileNonce),
    wrappedFileKeyEnvelope,
  };
}

/** Unwraps Mode A `FileKey` and decrypts v2 attachment bytes. */
export async function decryptMemoirAttachmentV2(
  vault: VaultCryptoV2,
  attachmentId: string,
  fileCiphertextBytes: Uint8Array,
  fileNonceB64u: string,
  wrappedFileKeyEnvelope: EncryptedEnvelopeV2ModeA,
): Promise<Uint8Array> {
  const fileKey = await vault.decryptEnvelopeModeA(wrappedFileKeyEnvelope);
  try {
    const aad = utf8Encode(`v2|memoir|attachment:${attachmentId}`);
    return await aesGcmDecrypt(fileKey, b64urlDecode(fileNonceB64u), fileCiphertextBytes, aad);
  } finally {
    zeroize(fileKey);
  }
}

export interface MemoirDriveSyncBridgeConfig {
  driveBaseUrl: string;
  getAuthToken: () => Promise<string> | string;
  fetchImpl?: typeof fetch;
  serverPublicKey?: HybridSignPublicKey;
  strictServerSignature?: boolean;
}

/**
 * Bidirectional Zero-Knowledge Drive `mem/` sync bridge using `DriveBlobSyncClient`
 * (`ETag`/`If-Match` optimistic locking, `X-Ciphertext-SHA256`, `HYBRID-MLDSA87-ED25519`
 * server response signature verification, deterministic LWW `updatedAt -> rev -> deviceId`).
 */
export class MemoirDriveSyncBridge {
  public readonly client: DriveBlobSyncClient;

  constructor(config: MemoirDriveSyncBridgeConfig) {
    this.client = new DriveBlobSyncClient({
      baseUrl: config.driveBaseUrl,
      getAuthToken: config.getAuthToken,
      fetchImpl: config.fetchImpl,
      serverPublicKey: config.serverPublicKey,
      strictServerSignature: config.strictServerSignature,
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

  async syncMemories(options: {
    vault: VaultCryptoV2;
    localRecords: MemoirRecordV2[];
    saveRemoteRecord: (record: MemoirRecordV2) => Promise<void> | void;
    epochId?: string;
    maxRetries?: number;
  }): Promise<{ pushed: number; pulled: number; conflictsResolved: number; manifest: SyncManifestV2 }> {
    return this.client.syncModule<MemoirRecordV2>({
      crypto: options.vault,
      namespace: 'memoir',
      prefix: 'mem',
      localRecords: options.localRecords,
      saveRemoteRecord: options.saveRemoteRecord,
      epochId: options.epochId ?? `ep_mem_${new Date().toISOString().slice(0, 10).replace(/-/g, '_')}`,
      maxRetries: options.maxRetries,
    });
  }
}
