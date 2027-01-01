import {
  ARGON2ID_TIME_COST,
  ARGON2ID_MEMORY_KIB,
  ARGON2ID_PARALLELISM,
  VaultCryptoV2,
  b64StdDecode,
  b64StdEncode,
  deriveArgon2idMaster,
  deriveLegacyV1BlindedBlobId,
  derivePbkdf2LegacyMaster,
  randomBytes as pqcRandomBytes,
  toHexLower,
  utf8Decode,
  utf8Encode,
  zeroize,
  type Argon2idParams,
  type EcosystemNamespace,
  type EncryptedEnvelopeV1,
  type EncryptedEnvelopeV2,
  type EncryptedEnvelopeV2ModeA,
  type EncryptedEnvelopeV2ModeB,
  type VaultBootstrapV2,
  decryptLegacyV1Envelope,
} from '@jklqw/ecosystem-pqc';
import type { EncryptedEnvelope, EnvelopeNamespace } from '../domain/types';

export type KeyDomain =
  | 'ecosystem:vault:verifier:v2'
  | 'ecosystem:calendar:data:v2'
  | 'ecosystem:drive:sync:v2'
  | 'ecosystem:memoir:bridge:v2'
  | 'ecosystem:vault:verifier:v1'
  | 'ecosystem:calendar:data:v1'
  | 'ecosystem:drive:sync:v1'
  | 'ecosystem:memoir:bridge:v1';

export interface MasterKdfProvider {
  readonly algorithm: 'PBKDF2-SHA256' | 'ARGON2ID';
  readonly iterations?: number;
  readonly memoryKiB?: number;
  readonly parallelism?: number;
  deriveMasterKeyBytes(passphrase: string, salt: Uint8Array): Promise<Uint8Array>;
}

/** Canonical v2 Argon2id provider (zero WASM, pure-TS via @noble/hashes). */
export const Argon2idKdfProvider: MasterKdfProvider = {
  algorithm: 'ARGON2ID',
  memoryKiB: ARGON2ID_MEMORY_KIB,
  iterations: ARGON2ID_TIME_COST,
  parallelism: ARGON2ID_PARALLELISM,
  async deriveMasterKeyBytes(passphrase: string, salt: Uint8Array): Promise<Uint8Array> {
    return deriveArgon2idMaster(passphrase, salt, {
      memoryKiB: ARGON2ID_MEMORY_KIB,
      iterations: ARGON2ID_TIME_COST,
      parallelism: ARGON2ID_PARALLELISM,
      hashLen: 32,
    });
  },
};

/** Legacy v1 PBKDF2-SHA256 provider (import-only for old .zkcal.json backups). */
export const WebCryptoPbkdf2Provider: MasterKdfProvider = {
  algorithm: 'PBKDF2-SHA256',
  iterations: 600_000,
  async deriveMasterKeyBytes(passphrase: string, salt: Uint8Array): Promise<Uint8Array> {
    return derivePbkdf2LegacyMaster(passphrase, salt, 600_000);
  },
};

export function toBase64(bytes: Uint8Array): string {
  return b64StdEncode(bytes);
}

export function fromBase64(b64: string): Uint8Array {
  return b64StdDecode(b64);
}

export function toHex(bytes: Uint8Array): string {
  return toHexLower(bytes);
}

export function randomBytes(length: number): Uint8Array {
  return pqcRandomBytes(length);
}

function namespaceForDomain(domain: KeyDomain): EcosystemNamespace {
  if (domain.includes('verifier')) return 'verifier';
  if (domain.includes('memoir')) return 'memoir';
  if (domain.includes('drive:sync')) return 'manifest';
  return 'calendar';
}

function prefixForNamespace(ns: EnvelopeNamespace): string {
  if (ns === 'memoir') return 'mem';
  if (ns === 'calendar') return 'cal';
  return 'cal';
}

/**
 * Unified Calendar Vault Crypto Engine backed by `@jklqw/ecosystem-pqc` `VaultCryptoV2`.
 * - Writes strictly `v=2` Hybrid PQC envelopes (Mode A for wraps/manifests, Mode B for records).
 * - Preserves dual-read compatibility for legacy `v=1` envelopes and PBKDF2 `.zkcal.json` backups.
 * - Zero WASM dependencies (CSP-safe under `script-src 'self'`).
 */
export class VaultCryptoEngine {
  public readonly v2 = new VaultCryptoV2();
  private legacyV1MasterKey: Uint8Array | null = null;
  private activeEpochId: string | null = null;
  private epochEnvelopes = new Map<string, EncryptedEnvelopeV2ModeA>();
  private bootstrap: VaultBootstrapV2 | null = null;
  private activeDomains = new Set<KeyDomain>();

  constructor(public readonly kdf: MasterKdfProvider = Argon2idKdfProvider) {}

  get isUnlocked(): boolean {
    return this.v2.isUnlocked || this.legacyV1MasterKey !== null;
  }

  get isV2Unlocked(): boolean {
    return this.v2.isUnlocked;
  }

  get currentBootstrap(): VaultBootstrapV2 | null {
    return this.bootstrap;
  }

  get currentEpochId(): string | null {
    return this.activeEpochId;
  }

  getEpochEnvelopes(): Record<string, EncryptedEnvelopeV2ModeA> {
    const out: Record<string, EncryptedEnvelopeV2ModeA> = {};
    for (const [id, env] of this.epochEnvelopes.entries()) {
      out[id] = env;
    }
    return out;
  }

  getActiveDomains(): KeyDomain[] {
    if (this.activeDomains.size > 0) return Array.from(this.activeDomains);
    if (this.v2.isUnlocked) {
      return [
        'ecosystem:vault:verifier:v2',
        'ecosystem:calendar:data:v2',
        'ecosystem:drive:sync:v2',
        'ecosystem:memoir:bridge:v2',
      ];
    }
    return [];
  }

  /** Creates a brand-new v2 Hybrid PQC vault bootstrap + initial Mode A-wrapped epoch key. */
  async createVaultV2(
    passphrase: string,
    options: { vaultId?: string; argon2Params?: Argon2idParams; epochId?: string } = {}
  ): Promise<{ bootstrap: VaultBootstrapV2; recoveryKeyFormatted: string; activeEpochId: string }> {
    const { bootstrap, recoveryKeyFormatted } = await this.v2.createVault(passphrase, options);
    this.bootstrap = bootstrap;
    this.activeDomains.clear();
    this.epochEnvelopes.clear();

    const epochId =
      options.epochId ?? `ep_cal_${new Date().toISOString().slice(0, 10).replace(/-/g, '_')}`;
    const created = await this.v2.createEpoch(epochId);
    this.activeEpochId = created.epochId;
    this.epochEnvelopes.set(created.epochId, created.wrappedEnvelope);
    return { bootstrap, recoveryKeyFormatted, activeEpochId: epochId };
  }

  async unlockWithBootstrapPassphrase(
    passphrase: string,
    bootstrap: VaultBootstrapV2,
    epochs?: Record<string, EncryptedEnvelopeV2ModeA>,
    activeEpochId?: string
  ): Promise<void> {
    await this.v2.unlockWithPassphrase(passphrase, bootstrap);
    this.bootstrap = bootstrap;
    this.activeDomains.clear();
    await this.hydrateEpochs(epochs, activeEpochId);
  }

  async unlockWithRecoveryKey(
    recoveryKeyFormatted: string,
    bootstrap: VaultBootstrapV2,
    epochs?: Record<string, EncryptedEnvelopeV2ModeA>,
    activeEpochId?: string
  ): Promise<void> {
    await this.v2.unlockWithRecoveryKey(recoveryKeyFormatted, bootstrap);
    this.bootstrap = bootstrap;
    this.activeDomains.clear();
    await this.hydrateEpochs(epochs, activeEpochId);
  }

  /** Unlocks a legacy v1 PBKDF2-SHA256 master key for read/migration only. */
  async unlockLegacyV1WithPassphrase(
    passphrase: string,
    salt: Uint8Array,
    iterations = 600_000
  ): Promise<void> {
    const master = await derivePbkdf2LegacyMaster(passphrase, salt, iterations);
    this.unlockLegacyV1WithRawKey(master);
  }

  unlockLegacyV1WithRawKey(masterBytes: Uint8Array): void {
    if (masterBytes.byteLength !== 32) {
      throw new Error('Legacy master key must be exactly 32 bytes (256-bit).');
    }
    if (this.legacyV1MasterKey) zeroize(this.legacyV1MasterKey);
    this.legacyV1MasterKey = masterBytes.slice();
  }

  async hydrateEpochs(
    epochs?: Record<string, EncryptedEnvelopeV2ModeA>,
    preferredEpochId?: string
  ): Promise<string> {
    if (epochs) {
      for (const [id, env] of Object.entries(epochs)) {
        await this.v2.loadEpochFromEnvelope(env);
        this.epochEnvelopes.set(id, env);
      }
    }
    if (preferredEpochId && this.v2.getEpochKey(preferredEpochId)) {
      this.activeEpochId = preferredEpochId;
      return preferredEpochId;
    }
    if (this.activeEpochId && this.v2.getEpochKey(this.activeEpochId)) {
      return this.activeEpochId;
    }
    const existingIds = Object.keys(epochs ?? {});
    if (existingIds.length > 0 && this.v2.getEpochKey(existingIds[0]!)) {
      this.activeEpochId = existingIds[0]!;
      return this.activeEpochId;
    }
    const freshId = `ep_cal_${new Date().toISOString().slice(0, 10).replace(/-/g, '_')}`;
    const created = await this.v2.createEpoch(freshId);
    this.activeEpochId = created.epochId;
    this.epochEnvelopes.set(created.epochId, created.wrappedEnvelope);
    return created.epochId;
  }

  async ensureActiveEpoch(): Promise<string> {
    if (this.activeEpochId && this.v2.getEpochKey(this.activeEpochId)) {
      return this.activeEpochId;
    }
    return this.hydrateEpochs(this.getEpochEnvelopes());
  }

  lock(): void {
    this.v2.lock();
    zeroize(this.legacyV1MasterKey);
    this.legacyV1MasterKey = null;
    this.bootstrap = null;
    this.activeEpochId = null;
    this.epochEnvelopes.clear();
    this.activeDomains.clear();
  }

  /** Blinded Drive blob filename (`<prefix>/rec_<hmac32>.enc`). */
  deriveBlindBlobId(recordId: string, prefix = 'cal'): string {
    if (this.v2.isUnlocked) {
      return this.v2.deriveBlindBlobId(prefix, recordId);
    }
    if (this.legacyV1MasterKey) {
      return deriveLegacyV1BlindedBlobId(this.legacyV1MasterKey, prefix, recordId);
    }
    throw new Error('Vault is locked.');
  }

  async createVerifierEnvelope(vaultId: string): Promise<EncryptedEnvelopeV2ModeA> {
    this.activeDomains.add('ecosystem:vault:verifier:v2');
    return this.v2.encryptEnvelopeModeA(
      'verifier',
      'vault-verifier',
      utf8Encode(JSON.stringify({ magic: 'ZK_CALENDAR_OK', vaultId })),
      this.v2.encryptionPublicKey,
      new Date().toISOString()
    );
  }

  async verifyPassphraseEnvelope(envelope: EncryptedEnvelope): Promise<{ vaultId: string }> {
    const plain = await this.decryptEnvelopeBytesAuto(envelope);
    const parsed = JSON.parse(utf8Decode(plain)) as { magic: string; vaultId: string };
    if (parsed.magic !== 'ZK_CALENDAR_OK') {
      throw new Error('Invalid vault verifier payload.');
    }
    return { vaultId: parsed.vaultId };
  }

  /**
   * Encrypts an envelope using `v=2` Hybrid PQC:
   * - `verifier` & `manifest` use **Mode A** (`ML-KEM-1024+X25519+AES-256-GCM`)
   * - record namespaces (`calendar`, `memoir`) use **Mode B** (`PQC-EPOCH-AES-256-GCM`)
   */
  async encryptEnvelope<T>(
    domain: KeyDomain,
    namespace: EnvelopeNamespace,
    id: string,
    payload: T,
    updatedAt: string,
    options: { forceModeA?: boolean; epochId?: string } = {}
  ): Promise<EncryptedEnvelopeV2> {
    if (!this.v2.isUnlocked) {
      throw new Error('v2 Hybrid PQC vault is not unlocked.');
    }
    this.activeDomains.add(domain);
    const ns = namespace || namespaceForDomain(domain);
    const plaintext = utf8Encode(JSON.stringify(payload));

    if (options.forceModeA || ns === 'verifier' || ns === 'manifest') {
      return this.v2.encryptEnvelopeModeA(ns, id, plaintext, this.v2.encryptionPublicKey, updatedAt);
    }

    const epochId = options.epochId ?? (await this.ensureActiveEpoch());
    return this.v2.encryptEnvelopeModeB(ns, id, plaintext, epochId, updatedAt);
  }

  async encryptModeBEnvelope<T>(
    namespace: EcosystemNamespace,
    id: string,
    payload: T,
    updatedAt: string,
    epochId?: string
  ): Promise<EncryptedEnvelopeV2ModeB> {
    const resolvedEpoch = epochId ?? (await this.ensureActiveEpoch());
    return this.v2.encryptEnvelopeModeB(
      namespace,
      id,
      utf8Encode(JSON.stringify(payload)),
      resolvedEpoch,
      updatedAt
    );
  }

  async decryptEnvelopeBytesAuto(envelope: EncryptedEnvelope): Promise<Uint8Array> {
    if (envelope.v === 2) {
      return this.v2.decryptEnvelopeAuto(envelope);
    }
    if (envelope.v === 1) {
      if (!this.legacyV1MasterKey) {
        throw new Error('Legacy v1 master key is required to decrypt v=1 envelopes.');
      }
      return decryptLegacyV1Envelope(envelope as EncryptedEnvelopeV1, this.legacyV1MasterKey);
    }
    throw new Error(`Unsupported envelope version: ${(envelope as { v?: number }).v}`);
  }

  async decryptEnvelope<T>(domain: KeyDomain, envelope: EncryptedEnvelope): Promise<T> {
    this.activeDomains.add(domain);
    const plain = await this.decryptEnvelopeBytesAuto(envelope);
    return JSON.parse(utf8Decode(plain)) as T;
  }

  encodeEnvelopeBytes(envelope: EncryptedEnvelope): Uint8Array {
    return utf8Encode(JSON.stringify(envelope));
  }

  decodeEnvelopeBytes(bytes: Uint8Array): EncryptedEnvelope {
    return JSON.parse(utf8Decode(bytes)) as EncryptedEnvelope;
  }

  getNamespacePrefix(ns: EnvelopeNamespace): string {
    return prefixForNamespace(ns);
  }
}
