import type { ALG_MODE_A, ALG_MODE_B, EcosystemNamespace, SERVER_SIG_ALG } from './constants.js';

export type ISODateString = string;
export type DayKey = string; // "YYYY-MM-DD"

export interface HybridEncPublicKey {
  kid: string;
  x25519Public: Uint8Array; // 32B
  mlKem1024Public: Uint8Array; // 1568B
}

export interface HybridEncPrivateKey {
  kid: string;
  x25519Private: Uint8Array; // 32B
  x25519Public: Uint8Array; // 32B
  mlKem1024Seed: Uint8Array; // 64B FIPS 203 d||z
  mlKem1024SecretKey: Uint8Array; // 3168B expanded dk
  mlKem1024Public: Uint8Array; // 1568B
}

export interface HybridSignPublicKey {
  kid: string;
  ed25519Public: Uint8Array; // 32B
  mlDsa87Public: Uint8Array; // 2592B
}

export interface HybridSignPrivateKey {
  kid: string;
  ed25519Private: Uint8Array; // 32B
  ed25519Public: Uint8Array; // 32B
  mlDsa87Seed: Uint8Array; // 32B FIPS 204 xi
  mlDsa87SecretKey: Uint8Array; // 4896B expanded sk
  mlDsa87Public: Uint8Array; // 2592B
}

export interface KeyBundleV2 {
  v: 2;
  encAlg: 'ML-KEM-1024+X25519';
  signAlg: 'ML-DSA-87+Ed25519';
  encKid: string;
  signKid: string;
  encPriv: {
    x25519: string; // b64url 32B
    mlKem1024Seed: string; // b64url 64B
  };
  signPriv: {
    ed25519: string; // b64url 32B
    mlDsa87Seed: string; // b64url 32B
  };
}

export interface VaultBootstrapV2 {
  schemaVersion: 2;
  vaultId: string;
  kdf: {
    algorithm: 'ARGON2ID';
    memoryKiB: number;
    iterations: number;
    parallelism: number;
    hashLen: number;
    salt: string; // b64url 32B
  };
  wrappedDek: string; // b64url ct||tag
  wrappedDekNonce: string; // b64url 12B
  recovery: {
    salt: string; // b64url 32B
    fingerprint: string; // b64url SHA256(raw)[:12]
    wrappedDek: string; // b64url ct||tag
    nonce: string; // b64url 12B
  };
  publicKeys: {
    encAlg: 'ML-KEM-1024+X25519';
    encKid: string;
    x25519: string; // b64url 32B
    mlKem1024: string; // b64url 1568B
    signAlg: 'ML-DSA-87+Ed25519';
    signKid: string;
    ed25519: string; // b64url 32B
    mlDsa87: string; // b64url 2592B
  };
  wrappedKeyBundle: string; // b64url ct||tag
  wrappedKeyBundleNonce: string; // b64url 12B
  updatedAt: ISODateString;
}

export interface EncryptedEnvelopeV2ModeA {
  v: 2;
  id: string;
  namespace: EcosystemNamespace;
  dataType: EcosystemNamespace;
  alg: typeof ALG_MODE_A;
  keyId: string; // recipientEncKid
  kemCiphertext: string; // b64url 1632B
  iv: string; // b64url 12B
  ciphertext: string; // b64url ct||16B_tag
  ciphertextSha256: string; // lowercase hex SHA-256(raw ct||tag)
  updatedAt: ISODateString;
  signature?: string;
  signerKid?: string;
}

export interface EncryptedEnvelopeV2ModeB {
  v: 2;
  id: string;
  namespace: EcosystemNamespace;
  dataType: EcosystemNamespace;
  alg: typeof ALG_MODE_B;
  keyId: string; // epochId
  iv: string; // b64url 12B
  ciphertext: string; // b64url ct||16B_tag
  ciphertextSha256: string; // lowercase hex SHA-256(raw ct||tag)
  updatedAt: ISODateString;
  signature?: string;
  signerKid?: string;
}

export type EncryptedEnvelopeV2 = EncryptedEnvelopeV2ModeA | EncryptedEnvelopeV2ModeB;

/** Legacy calendar-vault / Android v1 envelope (standard Base64). */
export interface EncryptedEnvelopeV1 {
  v: 1;
  id: string;
  namespace: string;
  dataType?: string;
  iv: string; // standard base64 12B
  ciphertext: string; // standard base64 ct||16B_tag
  ciphertextSha256?: string;
  updatedAt: ISODateString;
}

/** Legacy MEMOIR v1 envelope (base64url + 256B block padding). */
export interface MemoirEnvelopeV1 {
  envelopeVersion: 1;
  algorithm: 'AES-256-GCM';
  userId: string;
  memoryId: string;
  nonce: string; // b64url 12B
  ciphertext: string; // b64url ct||16B_tag
}

export type AnyEncryptedEnvelope = EncryptedEnvelopeV2 | EncryptedEnvelopeV1;

export interface ManifestEntryV2 {
  recordId: string;
  blobId: string;
  dataType: string;
  keyId: string;
  wireSha256: string;
  ciphertextSha256?: string;
  updatedAt: ISODateString;
  rev: number;
  deleted: boolean;
}

export interface SyncManifestV2 {
  schemaVersion: 2;
  vaultId: string;
  module: string;
  activeEpochId: string;
  epochs: Record<string, EncryptedEnvelopeV2ModeA>;
  updatedAt: ISODateString;
  records: Record<string, ManifestEntryV2>;
}

export interface SyncableRecordBase {
  id: string;
  createdAt: ISODateString;
  updatedAt: ISODateString;
  deletedAt: ISODateString | null;
  rev: number;
  deviceId: string;
}

export interface MemoirRecordV2 extends SyncableRecordBase {
  dayKey: DayKey;
  entryDate: ISODateString;
  title: string;
  bodyMarkdown: string;
  mood: 'peaceful' | 'reflective' | 'grateful' | 'melancholy' | 'turbulent' | 'focused' | null;
  tags: string[];
  isPinned: boolean;
  isTimeCapsule: boolean;
  unlockAt: ISODateString | null;
  attachmentIds: string[];
  schemaVersion: 2;
}

export interface ServerPublicKeyResponse {
  alg: typeof SERVER_SIG_ALG | 'ECDSA-P256' | 'ED25519';
  kid: string;
  ed25519PublicKey?: string; // b64url 32B
  mlDsa87PublicKey?: string; // b64url 2592B
  ecdsaP256PublicKey?: string; // optional legacy X.509 DER b64url
}

export interface DriveBlobMeta {
  blobId: string;
  dataType: string;
  blobKind: 'record' | 'manifest' | 'chunk';
  ciphertextSha256: string; // wire SHA-256 hex
  etag: string;
  updatedAt: ISODateString;
  sizeBytes: number;
}
