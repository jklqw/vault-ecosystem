/**
 * Hybrid Post-Quantum E2EE primitives for SyncBoard workspaces.
 * Powered by `@jklqw/ecosystem-pqc` (pure TypeScript, zero WASM, CSP-safe).
 *
 * - Per-board random 32-byte `BoardKey`, wrapped per member using Mode A
 *   (`ML-KEM-1024+X25519+AES-256-GCM`).
 * - Yjs binary updates encrypted client-side with `AES-256-GCM` under `BoardKey`
 *   with AAD `v2|syncboard|<boardId>|update|<updateId>`.
 * - Media assets encrypted client-side under `BoardKey` or Mode A-wrapped `FileKey`.
 */
import {
  VaultCryptoV2,
  aesGcmDecrypt,
  aesGcmEncrypt,
  b64urlDecode,
  b64urlEncode,
  constantTimeEqualAscii,
  randomBytes,
  sha256Hex,
  utf8Decode,
  utf8Encode,
  zeroize,
  type EncryptedEnvelopeV2ModeA,
  type HybridEncPrivateKey,
  type HybridEncPublicKey,
} from '@jklqw/ecosystem-pqc';
import { WS_MESSAGE } from '../constants/index.js';

export const E2EE_BOARD_VERSION = 2 as const;

export interface SerializedEncPublicKey {
  encAlg: 'ML-KEM-1024+X25519';
  encKid: string;
  x25519: string; // b64url 32B
  mlKem1024: string; // b64url 1568B
}

export function serializeEncPublicKey(pub: HybridEncPublicKey): string {
  const payload: SerializedEncPublicKey = {
    encAlg: 'ML-KEM-1024+X25519',
    encKid: pub.kid,
    x25519: b64urlEncode(pub.x25519Public),
    mlKem1024: b64urlEncode(pub.mlKem1024Public),
  };
  return JSON.stringify(payload);
}

export function parseEncPublicKey(json: string): HybridEncPublicKey {
  const parsed = JSON.parse(json) as SerializedEncPublicKey;
  if (parsed.encAlg !== 'ML-KEM-1024+X25519') {
    throw new Error(`Unsupported encryption public key alg: ${parsed.encAlg}`);
  }
  return {
    kid: parsed.encKid,
    x25519Public: b64urlDecode(parsed.x25519),
    mlKem1024Public: b64urlDecode(parsed.mlKem1024),
  };
}

/** Generate a fresh random 32-byte (256-bit) `BoardKey`. */
export function generateBoardKey(): Uint8Array {
  return randomBytes(32);
}

/**
 * Wraps a 32-byte `BoardKey` for a board member using **Mode A**
 * (`ML-KEM-1024+X25519+AES-256-GCM`). Returns JSON string suitable for
 * `BoardMember.wrappedBoardKey`.
 */
export async function wrapBoardKeyForMember(
  boardKey: Uint8Array,
  boardId: string,
  recipientEncPub: HybridEncPublicKey,
  vault = new VaultCryptoV2(),
): Promise<string> {
  if (boardKey.byteLength !== 32) {
    throw new Error('BoardKey must be exactly 32 bytes.');
  }
  const envelope = await vault.encryptEnvelopeModeA(
    'syncboard',
    `boardkey:${boardId}`,
    boardKey,
    recipientEncPub,
  );
  return JSON.stringify(envelope);
}

/** Unwraps `BoardMember.wrappedBoardKey` using the member's hybrid encryption private key. */
export async function unwrapBoardKeyForMember(
  wrappedBoardKeyJson: string,
  recipientEncPriv: HybridEncPrivateKey,
  vault = new VaultCryptoV2(),
): Promise<Uint8Array> {
  const envelope = JSON.parse(wrappedBoardKeyJson) as EncryptedEnvelopeV2ModeA;
  const key = await vault.decryptEnvelopeModeA(envelope, recipientEncPriv);
  if (key.byteLength !== 32) {
    throw new Error(`Unwrapped BoardKey has invalid length: ${key.byteLength}`);
  }
  return key;
}

export interface EncryptedBoardUpdateEnvelope {
  v: 2;
  alg: 'AES-256-GCM';
  boardId: string;
  updateId: string;
  iv: string; // b64url 12B
  ciphertext: string; // b64url ct||16B_tag
  ciphertextSha256: string; // lowercase hex SHA-256(raw ct||tag)
  createdAt: string; // ISO-8601 UTC
}

export function buildBoardUpdateAad(boardId: string, updateId: string): Uint8Array {
  return utf8Encode(`v2|syncboard|${boardId}|update|${updateId}`);
}

/** Encrypts a raw Yjs binary update under `BoardKey` with AAD bound to `(boardId, updateId)`. */
export async function encryptBoardUpdate(
  boardId: string,
  updateBytes: Uint8Array,
  boardKey: Uint8Array,
  updateId: string = globalThis.crypto.randomUUID(),
): Promise<EncryptedBoardUpdateEnvelope> {
  if (boardKey.byteLength !== 32) {
    throw new Error('BoardKey must be exactly 32 bytes.');
  }
  const iv = randomBytes(12);
  const aad = buildBoardUpdateAad(boardId, updateId);
  const ctTag = await aesGcmEncrypt(boardKey, iv, updateBytes, aad);
  return {
    v: 2,
    alg: 'AES-256-GCM',
    boardId,
    updateId,
    iv: b64urlEncode(iv),
    ciphertext: b64urlEncode(ctTag),
    ciphertextSha256: sha256Hex(ctTag),
    createdAt: new Date().toISOString(),
  };
}

/** Decrypts and authenticates an `EncryptedBoardUpdateEnvelope` strictly client-side. */
export async function decryptBoardUpdate(
  envelope: EncryptedBoardUpdateEnvelope,
  boardKey: Uint8Array,
  expectedBoardId?: string,
): Promise<Uint8Array> {
  if (envelope.v !== 2 || envelope.alg !== 'AES-256-GCM') {
    throw new Error(`Unsupported encrypted board update format: v=${envelope.v}`);
  }
  if (expectedBoardId && envelope.boardId !== expectedBoardId) {
    throw new Error('Encrypted board update boardId mismatch.');
  }
  const ctTag = b64urlDecode(envelope.ciphertext);
  if (!constantTimeEqualAscii(sha256Hex(ctTag), envelope.ciphertextSha256.toLowerCase())) {
    throw new Error('Encrypted board update ciphertextSha256 mismatch.');
  }
  const iv = b64urlDecode(envelope.iv);
  const aad = buildBoardUpdateAad(envelope.boardId, envelope.updateId);
  return aesGcmDecrypt(boardKey, iv, ctTag, aad);
}

export interface EncryptedBoardAssetResult {
  ciphertextBytes: Uint8Array;
  iv: string; // b64url 12B
  ciphertextSha256: string;
  /** Optional Mode A envelope wrapping a dedicated per-asset 32B `FileKey`. */
  wrappedFileKeyJson?: string;
}

/**
 * Encrypts board media bytes client-side before uploading to MinIO/S3.
 * Uses a dedicated per-asset `FileKey` wrapped with Mode A when `recipientEncPub`
 * is provided; otherwise encrypts directly under `boardKey`.
 */
export async function encryptBoardAsset(
  boardId: string,
  assetId: string,
  rawBytes: Uint8Array,
  boardKey: Uint8Array,
  recipientEncPub?: HybridEncPublicKey,
): Promise<EncryptedBoardAssetResult> {
  const iv = randomBytes(12);
  const aad = utf8Encode(`v2|syncboard|${boardId}|asset|${assetId}`);

  if (recipientEncPub) {
    const fileKey = randomBytes(32);
    const vault = new VaultCryptoV2();
    const wrapped = await vault.encryptEnvelopeModeA(
      'syncboard',
      `assetkey:${boardId}:${assetId}`,
      fileKey,
      recipientEncPub,
    );
    const ciphertextBytes = await aesGcmEncrypt(fileKey, iv, rawBytes, aad);
    zeroize(fileKey);
    return {
      ciphertextBytes,
      iv: b64urlEncode(iv),
      ciphertextSha256: sha256Hex(ciphertextBytes),
      wrappedFileKeyJson: JSON.stringify(wrapped),
    };
  }

  const ciphertextBytes = await aesGcmEncrypt(boardKey, iv, rawBytes, aad);
  return {
    ciphertextBytes,
    iv: b64urlEncode(iv),
    ciphertextSha256: sha256Hex(ciphertextBytes),
  };
}

/** Decrypts board media bytes client-side after downloading ciphertext from MinIO/S3. */
export async function decryptBoardAsset(
  boardId: string,
  assetId: string,
  ciphertextBytes: Uint8Array,
  ivB64u: string,
  boardKey: Uint8Array,
  options: { wrappedFileKeyJson?: string; recipientEncPriv?: HybridEncPrivateKey } = {},
): Promise<Uint8Array> {
  const aad = utf8Encode(`v2|syncboard|${boardId}|asset|${assetId}`);
  const iv = b64urlDecode(ivB64u);

  if (options.wrappedFileKeyJson) {
    if (!options.recipientEncPriv) {
      throw new Error('recipientEncPriv is required to unwrap Mode A asset FileKey.');
    }
    const vault = new VaultCryptoV2();
    const wrapped = JSON.parse(options.wrappedFileKeyJson) as EncryptedEnvelopeV2ModeA;
    const fileKey = await vault.decryptEnvelopeModeA(wrapped, options.recipientEncPriv);
    try {
      return await aesGcmDecrypt(fileKey, iv, ciphertextBytes, aad);
    } finally {
      zeroize(fileKey);
    }
  }

  return aesGcmDecrypt(boardKey, iv, ciphertextBytes, aad);
}

// ------------------------------------------------ Binary WS framing (lib0-compatible)

function writeVarUint(out: number[], value: number): void {
  let n = value >>> 0;
  while (n > 0x7f) {
    out.push(0x80 | (n & 0x7f));
    n >>>= 7;
  }
  out.push(n & 0x7f);
}

function readVarUint(buf: Uint8Array, offset: number): { value: number; next: number } {
  let value = 0;
  let mult = 1;
  let pos = offset;
  while (pos < buf.byteLength) {
    const byte = buf[pos++]!;
    value += (byte & 0x7f) * mult;
    if ((byte & 0x80) === 0) {
      return { value, next: pos };
    }
    mult *= 128;
  }
  throw new Error('Truncated varUint in encrypted WS frame.');
}

/**
 * Encodes an `EncryptedBoardUpdateEnvelope` into a `lib0`-compatible binary WS frame:
 * `[varUint(WS_MESSAGE.ENCRYPTED_UPDATE = 4), varUint8Array(utf8(JSON))]`.
 */
export function encodeEncryptedWsFrame(envelope: EncryptedBoardUpdateEnvelope): Uint8Array {
  const payload = utf8Encode(JSON.stringify(envelope));
  const header: number[] = [];
  writeVarUint(header, WS_MESSAGE.ENCRYPTED_UPDATE);
  writeVarUint(header, payload.byteLength);
  const frame = new Uint8Array(header.length + payload.byteLength);
  frame.set(header, 0);
  frame.set(payload, header.length);
  return frame;
}

/** Decodes a `MSG_ENCRYPTED_UPDATE (4)` binary WS frame without touching Yjs CRDT state. */
export function decodeEncryptedWsFrame(frame: Uint8Array): EncryptedBoardUpdateEnvelope | null {
  try {
    const op = readVarUint(frame, 0);
    if (op.value !== WS_MESSAGE.ENCRYPTED_UPDATE) return null;
    const len = readVarUint(frame, op.next);
    const end = len.next + len.value;
    if (end > frame.byteLength) return null;
    const jsonBytes = frame.subarray(len.next, end);
    const parsed = JSON.parse(utf8Decode(jsonBytes)) as EncryptedBoardUpdateEnvelope;
    if (parsed.v !== 2 || parsed.alg !== 'AES-256-GCM' || !parsed.boardId || !parsed.ciphertext) {
      return null;
    }
    return parsed;
  } catch {
    return null;
  }
}
