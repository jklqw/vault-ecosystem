import {
  ALG_MODE_A,
  ALG_MODE_B,
  ARGON2ID_HASH_LEN,
  ARGON2ID_MEMORY_KIB,
  ARGON2ID_PARALLELISM,
  ARGON2ID_SALT_LEN,
  ARGON2ID_TIME_COST,
  type EcosystemNamespace,
  ML_KEM_1024_CT_LEN,
} from './constants.js';
import {
  b64StdDecode,
  b64urlDecode,
  b64urlEncode,
  concatBytes,
  constantTimeEqualAscii,
  randomBytes,
  readUint32Be,
  utf8Decode,
  utf8Encode,
  zeroize,
} from './encoding.js';
import {
  aesGcmDecrypt,
  aesGcmEncrypt,
  decapsulateHybrid,
  encapsulateHybrid,
  encKeypairFromSeeds,
  generateEncryptionKeypair,
  generateSigningKeypair,
  signHybrid,
  signKeypairFromSeeds,
  verifyHybrid,
} from './hybrid.js';
import {
  type Argon2idParams,
  deriveArgon2idMaster,
  deriveBlindIdKey,
  deriveBlindedBlobId,
  deriveLegacyV1DomainKey,
  deriveModeBRecordKey,
  derivePassphraseKek,
  deriveRecoveryKek,
  sha256Hex,
} from './kdf.js';
import { decodeRecoveryKey, generateRecoveryKey } from './recovery.js';
import type {
  AnyEncryptedEnvelope,
  EncryptedEnvelopeV1,
  EncryptedEnvelopeV2,
  EncryptedEnvelopeV2ModeA,
  EncryptedEnvelopeV2ModeB,
  HybridEncPrivateKey,
  HybridEncPublicKey,
  HybridSignPrivateKey,
  HybridSignPublicKey,
  KeyBundleV2,
  MemoirEnvelopeV1,
  VaultBootstrapV2,
} from './types.js';

export function buildEnvelopeV2Aad(
  namespace: string,
  id: string,
  alg: string,
  keyId: string
): Uint8Array {
  return utf8Encode(`v2|${namespace}|${id}|${alg}|${keyId}`);
}

export function buildEnvelopeSignatureMessage(envelope: EncryptedEnvelopeV2): Uint8Array {
  return utf8Encode(
    `v2|${envelope.namespace}|${envelope.id}|${envelope.alg}|${envelope.keyId}|${envelope.ciphertextSha256}|${envelope.updatedAt}`
  );
}

/** Deterministic 256-byte block unpadding for legacy MEMOIR v1 envelopes. */
function unpadMemoirV1Block(padded: Uint8Array): Uint8Array {
  if (padded.byteLength === 0 || padded.byteLength % 256 !== 0) {
    throw new Error('Invalid MEMOIR v1 padded block length.');
  }
  const len = readUint32Be(padded, 0);
  if (4 + len > padded.byteLength) {
    throw new Error('Corrupted MEMOIR v1 padding header.');
  }
  for (let i = 4 + len; i < padded.byteLength; i += 1) {
    if (padded[i] !== 0) {
      throw new Error('Invalid MEMOIR v1 trailing padding byte.');
    }
  }
  return padded.subarray(4, 4 + len);
}

export function canonicalJsonBytes(obj: unknown): Uint8Array {
  return utf8Encode(JSON.stringify(obj));
}

export class VaultCryptoV2 {
  private vaultId: string | null = null;
  private dekRoot: Uint8Array | null = null;
  private blindIdKey: Uint8Array | null = null;
  private encPriv: HybridEncPrivateKey | null = null;
  private encPub: HybridEncPublicKey | null = null;
  private signPriv: HybridSignPrivateKey | null = null;
  private signPub: HybridSignPublicKey | null = null;
  private epochKeys = new Map<string, Uint8Array>();

  get isUnlocked(): boolean {
    return this.dekRoot !== null && this.encPriv !== null && this.signPriv !== null;
  }

  get currentVaultId(): string | null {
    return this.vaultId;
  }

  get encryptionPublicKey(): HybridEncPublicKey {
    if (!this.encPub) throw new Error('Vault is locked.');
    return this.encPub;
  }

  get signingPublicKey(): HybridSignPublicKey {
    if (!this.signPub) throw new Error('Vault is locked.');
    return this.signPub;
  }

  /**
   * Creates a brand-new v2 vault bootstrap object, unlocks this instance in RAM,
   * and returns the bootstrap JSON (safe to PUT to `/api/v1/vault/bootstrap`)
   * alongside the one-time formatted 53-char recovery key.
   */
  async createVault(
    passphrase: string,
    options: { vaultId?: string; argon2Params?: Argon2idParams } = {}
  ): Promise<{ bootstrap: VaultBootstrapV2; recoveryKeyFormatted: string }> {
    const vaultId = options.vaultId ?? `vault_${globalThis.crypto.randomUUID()}`;
    const kdfSalt = randomBytes(ARGON2ID_SALT_LEN);
    const recoverySalt = randomBytes(32);
    const dekRoot = randomBytes(32);
    const recovery = generateRecoveryKey();

    const memoryKiB = options.argon2Params?.memoryKiB ?? ARGON2ID_MEMORY_KIB;
    const iterations = options.argon2Params?.iterations ?? ARGON2ID_TIME_COST;
    const parallelism = options.argon2Params?.parallelism ?? ARGON2ID_PARALLELISM;
    const hashLen = options.argon2Params?.hashLen ?? ARGON2ID_HASH_LEN;

    const encKp = generateEncryptionKeypair();
    const signKp = generateSigningKeypair();

    const passphraseMaster = deriveArgon2idMaster(passphrase, kdfSalt, {
      memoryKiB,
      iterations,
      parallelism,
      hashLen,
    });
    const passphraseKek = derivePassphraseKek(passphraseMaster, kdfSalt);
    zeroize(passphraseMaster);

    const recoveryKek = deriveRecoveryKek(recovery.raw, recoverySalt);
    zeroize(recovery.raw);

    const wrappedDekNonce = randomBytes(12);
    const wrappedDek = await aesGcmEncrypt(
      passphraseKek,
      wrappedDekNonce,
      dekRoot,
      utf8Encode(`jklqw:zk:v2|dek-wrap|${vaultId}`)
    );
    zeroize(passphraseKek);

    const recoveryNonce = randomBytes(12);
    const recoveryWrappedDek = await aesGcmEncrypt(
      recoveryKek,
      recoveryNonce,
      dekRoot,
      utf8Encode(`jklqw:zk:v2|recovery-wrap|${vaultId}`)
    );
    zeroize(recoveryKek);

    const keyBundle: KeyBundleV2 = {
      v: 2,
      encAlg: 'ML-KEM-1024+X25519',
      signAlg: 'ML-DSA-87+Ed25519',
      encKid: encKp.pub.kid,
      signKid: signKp.pub.kid,
      encPriv: {
        x25519: b64urlEncode(encKp.priv.x25519Private),
        mlKem1024Seed: b64urlEncode(encKp.priv.mlKem1024Seed),
      },
      signPriv: {
        ed25519: b64urlEncode(signKp.priv.ed25519Private),
        mlDsa87Seed: b64urlEncode(signKp.priv.mlDsa87Seed),
      },
    };
    const wrappedKeyBundleNonce = randomBytes(12);
    const wrappedKeyBundle = await aesGcmEncrypt(
      dekRoot,
      wrappedKeyBundleNonce,
      canonicalJsonBytes(keyBundle),
      utf8Encode(`jklqw:zk:v2|keybundle|${vaultId}`)
    );

    const bootstrap: VaultBootstrapV2 = {
      schemaVersion: 2,
      vaultId,
      kdf: {
        algorithm: 'ARGON2ID',
        memoryKiB,
        iterations,
        parallelism,
        hashLen,
        salt: b64urlEncode(kdfSalt),
      },
      wrappedDek: b64urlEncode(wrappedDek),
      wrappedDekNonce: b64urlEncode(wrappedDekNonce),
      recovery: {
        salt: b64urlEncode(recoverySalt),
        fingerprint: recovery.fingerprint,
        wrappedDek: b64urlEncode(recoveryWrappedDek),
        nonce: b64urlEncode(recoveryNonce),
      },
      publicKeys: {
        encAlg: 'ML-KEM-1024+X25519',
        encKid: encKp.pub.kid,
        x25519: b64urlEncode(encKp.pub.x25519Public),
        mlKem1024: b64urlEncode(encKp.pub.mlKem1024Public),
        signAlg: 'ML-DSA-87+Ed25519',
        signKid: signKp.pub.kid,
        ed25519: b64urlEncode(signKp.pub.ed25519Public),
        mlDsa87: b64urlEncode(signKp.pub.mlDsa87Public),
      },
      wrappedKeyBundle: b64urlEncode(wrappedKeyBundle),
      wrappedKeyBundleNonce: b64urlEncode(wrappedKeyBundleNonce),
      updatedAt: new Date().toISOString(),
    };

    this.vaultId = vaultId;
    this.dekRoot = dekRoot;
    this.blindIdKey = deriveBlindIdKey(dekRoot);
    this.encPriv = encKp.priv;
    this.encPub = encKp.pub;
    this.signPriv = signKp.priv;
    this.signPub = signKp.pub;
    this.epochKeys.clear();

    return { bootstrap, recoveryKeyFormatted: recovery.formatted };
  }

  async unlockWithPassphrase(passphrase: string, bootstrap: VaultBootstrapV2): Promise<void> {
    if (bootstrap.schemaVersion !== 2 || bootstrap.kdf.algorithm !== 'ARGON2ID') {
      throw new Error('Unsupported bootstrap schema or KDF algorithm.');
    }
    const kdfSalt = b64urlDecode(bootstrap.kdf.salt);
    const master = deriveArgon2idMaster(passphrase, kdfSalt, {
      memoryKiB: bootstrap.kdf.memoryKiB,
      iterations: bootstrap.kdf.iterations,
      parallelism: bootstrap.kdf.parallelism,
      hashLen: bootstrap.kdf.hashLen,
    });
    const kek = derivePassphraseKek(master, kdfSalt);
    zeroize(master);

    try {
      const dekRoot = await aesGcmDecrypt(
        kek,
        b64urlDecode(bootstrap.wrappedDekNonce),
        b64urlDecode(bootstrap.wrappedDek),
        utf8Encode(`jklqw:zk:v2|dek-wrap|${bootstrap.vaultId}`)
      );
      await this.finishUnlock(dekRoot, bootstrap);
    } finally {
      zeroize(kek);
    }
  }

  async unlockWithRecoveryKey(
    recoveryKeyFormatted: string,
    bootstrap: VaultBootstrapV2
  ): Promise<void> {
    const recoveryRaw = decodeRecoveryKey(recoveryKeyFormatted);
    const recoveryKek = deriveRecoveryKek(recoveryRaw, b64urlDecode(bootstrap.recovery.salt));
    zeroize(recoveryRaw);

    try {
      const dekRoot = await aesGcmDecrypt(
        recoveryKek,
        b64urlDecode(bootstrap.recovery.nonce),
        b64urlDecode(bootstrap.recovery.wrappedDek),
        utf8Encode(`jklqw:zk:v2|recovery-wrap|${bootstrap.vaultId}`)
      );
      await this.finishUnlock(dekRoot, bootstrap);
    } finally {
      zeroize(recoveryKek);
    }
  }

  /** Unlock directly from known root & portable seeds (primarily for KAT testing / restore). */
  unlockWithRawKeys(
    vaultId: string,
    dekRoot: Uint8Array,
    encPriv: HybridEncPrivateKey,
    signPriv: HybridSignPrivateKey
  ): void {
    this.lock();
    this.vaultId = vaultId;
    this.dekRoot = dekRoot.slice();
    this.blindIdKey = deriveBlindIdKey(this.dekRoot);
    this.encPriv = encPriv;
    this.encPub = {
      kid: encPriv.kid,
      x25519Public: encPriv.x25519Public,
      mlKem1024Public: encPriv.mlKem1024Public,
    };
    this.signPriv = signPriv;
    this.signPub = {
      kid: signPriv.kid,
      ed25519Public: signPriv.ed25519Public,
      mlDsa87Public: signPriv.mlDsa87Public,
    };
  }

  private async finishUnlock(dekRoot: Uint8Array, bootstrap: VaultBootstrapV2): Promise<void> {
    const bundleBytes = await aesGcmDecrypt(
      dekRoot,
      b64urlDecode(bootstrap.wrappedKeyBundleNonce),
      b64urlDecode(bootstrap.wrappedKeyBundle),
      utf8Encode(`jklqw:zk:v2|keybundle|${bootstrap.vaultId}`)
    );
    const bundle = JSON.parse(utf8Decode(bundleBytes)) as KeyBundleV2;
    if (bundle.v !== 2) throw new Error('Unsupported KeyBundle version.');

    const encKp = encKeypairFromSeeds(
      b64urlDecode(bundle.encPriv.x25519),
      b64urlDecode(bundle.encPriv.mlKem1024Seed)
    );
    const signKp = signKeypairFromSeeds(
      b64urlDecode(bundle.signPriv.ed25519),
      b64urlDecode(bundle.signPriv.mlDsa87Seed)
    );

    if (encKp.pub.kid !== bootstrap.publicKeys.encKid) {
      throw new Error('Encryption keypair KID mismatch against bootstrap.');
    }
    if (signKp.pub.kid !== bootstrap.publicKeys.signKid) {
      throw new Error('Signing keypair KID mismatch against bootstrap.');
    }

    this.lock();
    this.vaultId = bootstrap.vaultId;
    this.dekRoot = dekRoot;
    this.blindIdKey = deriveBlindIdKey(dekRoot);
    this.encPriv = encKp.priv;
    this.encPub = encKp.pub;
    this.signPriv = signKp.priv;
    this.signPub = signKp.pub;
  }

  lock(): void {
    zeroize(this.dekRoot);
    zeroize(this.blindIdKey);
    if (this.encPriv) {
      zeroize(this.encPriv.x25519Private);
      zeroize(this.encPriv.mlKem1024Seed);
      zeroize(this.encPriv.mlKem1024SecretKey);
    }
    if (this.signPriv) {
      zeroize(this.signPriv.ed25519Private);
      zeroize(this.signPriv.mlDsa87Seed);
      zeroize(this.signPriv.mlDsa87SecretKey);
    }
    for (const k of this.epochKeys.values()) zeroize(k);
    this.epochKeys.clear();
    this.vaultId = null;
    this.dekRoot = null;
    this.blindIdKey = null;
    this.encPriv = null;
    this.encPub = null;
    this.signPriv = null;
    this.signPub = null;
  }

  private requireUnlocked(): {
    dekRoot: Uint8Array;
    blindIdKey: Uint8Array;
    encPriv: HybridEncPrivateKey;
    encPub: HybridEncPublicKey;
    signPriv: HybridSignPrivateKey;
  } {
    if (!this.dekRoot || !this.blindIdKey || !this.encPriv || !this.encPub || !this.signPriv) {
      throw new Error('Vault is locked.');
    }
    return {
      dekRoot: this.dekRoot,
      blindIdKey: this.blindIdKey,
      encPriv: this.encPriv,
      encPub: this.encPub,
      signPriv: this.signPriv,
    };
  }

  deriveBlindBlobId(prefix: string, recordId: string): string {
    const { blindIdKey } = this.requireUnlocked();
    return deriveBlindedBlobId(blindIdKey, prefix, recordId);
  }

  /** Create and cache a fresh 32B EpochKey, returning its Mode A wrapped envelope. */
  async createEpoch(
    epochId: string,
    updatedAt = new Date().toISOString()
  ): Promise<{ epochId: string; epochKey: Uint8Array; wrappedEnvelope: EncryptedEnvelopeV2ModeA }> {
    const { encPub } = this.requireUnlocked();
    const epochKey = randomBytes(32);
    const wrappedEnvelope = await this.encryptEnvelopeModeA(
      'manifest',
      epochId,
      epochKey,
      encPub,
      updatedAt
    );
    this.epochKeys.set(epochId, epochKey);
    return { epochId, epochKey, wrappedEnvelope };
  }

  async loadEpochFromEnvelope(wrappedEnvelope: EncryptedEnvelopeV2ModeA): Promise<Uint8Array> {
    const key = await this.decryptEnvelopeModeA(wrappedEnvelope);
    if (key.byteLength !== 32) throw new Error('EpochKey must be 32 bytes.');
    this.epochKeys.set(wrappedEnvelope.id, key);
    return key;
  }

  registerEpochKey(epochId: string, epochKey: Uint8Array): void {
    if (epochKey.byteLength !== 32) throw new Error('EpochKey must be 32 bytes.');
    this.epochKeys.set(epochId, epochKey.slice());
  }

  getEpochKey(epochId: string): Uint8Array | undefined {
    return this.epochKeys.get(epochId);
  }

  async encryptEnvelopeModeA(
    namespace: EcosystemNamespace,
    id: string,
    plaintext: Uint8Array,
    recipientPub?: HybridEncPublicKey,
    updatedAt = new Date().toISOString(),
    options: {
      salt?: Uint8Array;
      ephX25519Private?: Uint8Array;
      mlKemSeed?: Uint8Array;
      iv?: Uint8Array;
      sign?: boolean;
    } = {}
  ): Promise<EncryptedEnvelopeV2ModeA> {
    const pub = recipientPub ?? this.requireUnlocked().encPub;
    const { symKey, salt, ephX25519Public, mlKemCt } = encapsulateHybrid(pub, {
      salt: options.salt,
      ephX25519Private: options.ephX25519Private,
      mlKemSeed: options.mlKemSeed,
    });
    const iv = options.iv ?? randomBytes(12);
    const aad = buildEnvelopeV2Aad(namespace, id, ALG_MODE_A, pub.kid);
    const ctTag = await aesGcmEncrypt(symKey, iv, plaintext, aad);
    zeroize(symKey);

    const envelope: EncryptedEnvelopeV2ModeA = {
      v: 2,
      id,
      namespace,
      dataType: namespace,
      alg: ALG_MODE_A,
      keyId: pub.kid,
      kemCiphertext: b64urlEncode(concatBytes(salt, ephX25519Public, mlKemCt)),
      iv: b64urlEncode(iv),
      ciphertext: b64urlEncode(ctTag),
      ciphertextSha256: sha256Hex(ctTag),
      updatedAt,
    };
    if (options.sign) {
      const { signPriv } = this.requireUnlocked();
      envelope.signature = b64urlEncode(signHybrid(buildEnvelopeSignatureMessage(envelope), signPriv));
      envelope.signerKid = signPriv.kid;
    }
    return envelope;
  }

  async decryptEnvelopeModeA(
    envelope: EncryptedEnvelopeV2ModeA,
    recipientPriv?: HybridEncPrivateKey,
    expectedSignerPub?: HybridSignPublicKey
  ): Promise<Uint8Array> {
    if (envelope.v !== 2 || envelope.alg !== ALG_MODE_A) {
      throw new Error('Envelope is not EncryptedEnvelope v2 Mode A.');
    }
    const priv = recipientPriv ?? this.requireUnlocked().encPriv;
    const kemRaw = b64urlDecode(envelope.kemCiphertext);
    if (kemRaw.byteLength !== 32 + 32 + ML_KEM_1024_CT_LEN) {
      throw new Error(`Invalid kemCiphertext length: ${kemRaw.byteLength}`);
    }
    const salt = kemRaw.subarray(0, 32);
    const ephPub = kemRaw.subarray(32, 64);
    const mlKemCt = kemRaw.subarray(64);
    const iv = b64urlDecode(envelope.iv);
    const ctTag = b64urlDecode(envelope.ciphertext);

    if (!constantTimeEqualAscii(sha256Hex(ctTag), envelope.ciphertextSha256)) {
      throw new Error('Envelope ciphertextSha256 mismatch.');
    }
    if (expectedSignerPub) {
      if (!envelope.signature) throw new Error('Missing expected envelope signature.');
      const sigOk = verifyHybrid(
        buildEnvelopeSignatureMessage(envelope),
        b64urlDecode(envelope.signature),
        expectedSignerPub
      );
      if (!sigOk) throw new Error('Envelope hybrid signature verification failed.');
    }

    const symKey = decapsulateHybrid(priv, salt, ephPub, mlKemCt);
    const aad = buildEnvelopeV2Aad(envelope.namespace, envelope.id, ALG_MODE_A, envelope.keyId);
    try {
      return await aesGcmDecrypt(symKey, iv, ctTag, aad);
    } finally {
      zeroize(symKey);
    }
  }

  async encryptEnvelopeModeB(
    namespace: EcosystemNamespace,
    id: string,
    plaintext: Uint8Array,
    epochId: string,
    updatedAt = new Date().toISOString(),
    options: { epochKey?: Uint8Array; iv?: Uint8Array; sign?: boolean } = {}
  ): Promise<EncryptedEnvelopeV2ModeB> {
    const { dekRoot } = this.requireUnlocked();
    const epochKey = options.epochKey ?? this.epochKeys.get(epochId);
    if (!epochKey) throw new Error(`Unknown epochId: ${epochId}`);

    const recordKey = deriveModeBRecordKey(epochKey, dekRoot, namespace);
    const iv = options.iv ?? randomBytes(12);
    const aad = buildEnvelopeV2Aad(namespace, id, ALG_MODE_B, epochId);
    const ctTag = await aesGcmEncrypt(recordKey, iv, plaintext, aad);
    zeroize(recordKey);

    const envelope: EncryptedEnvelopeV2ModeB = {
      v: 2,
      id,
      namespace,
      dataType: namespace,
      alg: ALG_MODE_B,
      keyId: epochId,
      iv: b64urlEncode(iv),
      ciphertext: b64urlEncode(ctTag),
      ciphertextSha256: sha256Hex(ctTag),
      updatedAt,
    };
    if (options.sign) {
      const { signPriv } = this.requireUnlocked();
      envelope.signature = b64urlEncode(signHybrid(buildEnvelopeSignatureMessage(envelope), signPriv));
      envelope.signerKid = signPriv.kid;
    }
    return envelope;
  }

  async decryptEnvelopeModeB(
    envelope: EncryptedEnvelopeV2ModeB,
    options: { epochKey?: Uint8Array; expectedSignerPub?: HybridSignPublicKey } = {}
  ): Promise<Uint8Array> {
    if (envelope.v !== 2 || envelope.alg !== ALG_MODE_B) {
      throw new Error('Envelope is not EncryptedEnvelope v2 Mode B.');
    }
    const { dekRoot } = this.requireUnlocked();
    const epochKey = options.epochKey ?? this.epochKeys.get(envelope.keyId);
    if (!epochKey) throw new Error(`Missing EpochKey for keyId: ${envelope.keyId}`);

    const iv = b64urlDecode(envelope.iv);
    const ctTag = b64urlDecode(envelope.ciphertext);
    if (!constantTimeEqualAscii(sha256Hex(ctTag), envelope.ciphertextSha256)) {
      throw new Error('Envelope ciphertextSha256 mismatch.');
    }
    if (options.expectedSignerPub) {
      if (!envelope.signature) throw new Error('Missing expected envelope signature.');
      const sigOk = verifyHybrid(
        buildEnvelopeSignatureMessage(envelope),
        b64urlDecode(envelope.signature),
        options.expectedSignerPub
      );
      if (!sigOk) throw new Error('Envelope hybrid signature verification failed.');
    }

    const recordKey = deriveModeBRecordKey(epochKey, dekRoot, envelope.namespace);
    const aad = buildEnvelopeV2Aad(envelope.namespace, envelope.id, ALG_MODE_B, envelope.keyId);
    try {
      return await aesGcmDecrypt(recordKey, iv, ctTag, aad);
    } finally {
      zeroize(recordKey);
    }
  }

  /**
   * Dual-read dispatcher: handles EncryptedEnvelope v2 (Mode A & Mode B) AND
   * legacy calendar-vault/Android v1 envelopes (standard Base64, HKDF-SHA256).
   */
  async decryptEnvelopeAuto(
    envelope: AnyEncryptedEnvelope,
    options: { legacyV1MasterKey?: Uint8Array; expectedSignerPub?: HybridSignPublicKey } = {}
  ): Promise<Uint8Array> {
    if (envelope.v === 2) {
      if (envelope.alg === ALG_MODE_A) {
        return this.decryptEnvelopeModeA(envelope, undefined, options.expectedSignerPub);
      }
      if (envelope.alg === ALG_MODE_B) {
        return this.decryptEnvelopeModeB(envelope, { expectedSignerPub: options.expectedSignerPub });
      }
      throw new Error(`Unsupported v2 algorithm: ${(envelope as { alg?: string }).alg}`);
    }
    if (envelope.v === 1) {
      if (!options.legacyV1MasterKey) {
        throw new Error('legacyV1MasterKey is required to decrypt legacy v1 envelopes.');
      }
      return decryptLegacyV1Envelope(envelope, options.legacyV1MasterKey);
    }
    throw new Error(`Unsupported envelope version: ${(envelope as { v?: number }).v}`);
  }
}

/** Legacy calendar-vault / Android v1 envelope decryptor (dual-read). */
export async function decryptLegacyV1Envelope(
  envelope: EncryptedEnvelopeV1,
  legacyMasterKey: Uint8Array
): Promise<Uint8Array> {
  const ns = envelope.namespace as EcosystemNamespace;
  const domainKey = deriveLegacyV1DomainKey(legacyMasterKey, ns);
  const iv = b64StdDecode(envelope.iv);
  const ctTag = b64StdDecode(envelope.ciphertext);
  if (envelope.ciphertextSha256) {
    if (!constantTimeEqualAscii(sha256Hex(ctTag), envelope.ciphertextSha256.toLowerCase())) {
      throw new Error('Legacy v1 envelope ciphertextSha256 mismatch.');
    }
  }
  const aad = utf8Encode(`v1|${envelope.namespace}|${envelope.id}`);
  try {
    return await aesGcmDecrypt(domainKey, iv, ctTag, aad);
  } finally {
    zeroize(domainKey);
  }
}

/** Legacy MEMOIR v1 envelope decryptor (dual-read, base64url + 256B block unpadding). */
export async function decryptLegacyMemoirV1Envelope(
  envelope: MemoirEnvelopeV1,
  memoirDekRaw: Uint8Array
): Promise<Uint8Array> {
  const iv = b64urlDecode(envelope.nonce);
  const ctTag = b64urlDecode(envelope.ciphertext);
  const aad = utf8Encode(`memoir:v1|memory|user:${envelope.userId}|id:${envelope.memoryId}`);
  const padded = await aesGcmDecrypt(memoirDekRaw, iv, ctTag, aad);
  return unpadMemoirV1Block(padded);
}
