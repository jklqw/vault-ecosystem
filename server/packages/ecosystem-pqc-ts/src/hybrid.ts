import { ed25519, x25519 } from '@noble/curves/ed25519';
import { ml_dsa87 } from '@noble/post-quantum/ml-dsa';
import { ml_kem1024 } from '@noble/post-quantum/ml-kem';
import {
  DEFAULT_STREAM_CHUNK_SIZE,
  DOMAIN_KEM,
  DOMAIN_SEAL,
  DOMAIN_SIG,
  ED25519_KEY_LEN,
  ED25519_SIG_LEN,
  ML_DSA_87_SEED_LEN,
  ML_KEM_1024_CT_LEN,
  ML_KEM_1024_SEED_LEN,
  PQCV_MAGIC,
  PQCV_MODE_MESSAGE,
  PQCV_MODE_SEALED_MESSAGE,
  PQCV_MODE_STREAM_FILE,
  PQCV_VERSION,
  X25519_KEY_LEN,
} from './constants.js';
import {
  concatBytes,
  constantTimeEqual,
  randomBytes,
  readUint16Be,
  readUint32Be,
  toBufferSource,
  toHexLower,
  uint16Be,
  uint32Be,
  utf8Encode,
} from './encoding.js';
import { hkdfSha3_256, sha3_256, sha3_512 } from './kdf.js';
import type {
  HybridEncPrivateKey,
  HybridEncPublicKey,
  HybridSignPrivateKey,
  HybridSignPublicKey,
} from './types.js';

export function computeKid(prefix: string, p1: Uint8Array, p2: Uint8Array): string {
  const data = concatBytes(
    utf8Encode(prefix),
    uint32Be(p1.byteLength),
    p1,
    uint32Be(p2.byteLength),
    p2
  );
  return toHexLower(sha3_256(data)).slice(0, 16);
}

// =============================================================================
// AES-256-GCM Helpers (Web Crypto API — works identically in Browser & Node 22)
// =============================================================================
export async function aesGcmEncrypt(
  key32: Uint8Array,
  iv12: Uint8Array,
  plaintext: Uint8Array,
  aad: Uint8Array
): Promise<Uint8Array> {
  const key = await globalThis.crypto.subtle.importKey(
    'raw',
    toBufferSource(key32),
    'AES-GCM',
    false,
    ['encrypt']
  );
  const ct = await globalThis.crypto.subtle.encrypt(
    { name: 'AES-GCM', iv: toBufferSource(iv12), additionalData: toBufferSource(aad) },
    key,
    toBufferSource(plaintext)
  );
  return new Uint8Array(ct);
}

export async function aesGcmDecrypt(
  key32: Uint8Array,
  iv12: Uint8Array,
  ctWithTag: Uint8Array,
  aad: Uint8Array
): Promise<Uint8Array> {
  const key = await globalThis.crypto.subtle.importKey(
    'raw',
    toBufferSource(key32),
    'AES-GCM',
    false,
    ['decrypt']
  );
  const pt = await globalThis.crypto.subtle.decrypt(
    { name: 'AES-GCM', iv: toBufferSource(iv12), additionalData: toBufferSource(aad) },
    key,
    toBufferSource(ctWithTag)
  );
  return new Uint8Array(pt);
}

// =============================================================================
// Keypair Generation & Portable-Seed Derivation
// =============================================================================
export function encKeypairFromSeeds(
  x25519Private: Uint8Array,
  mlKem1024Seed: Uint8Array
): { priv: HybridEncPrivateKey; pub: HybridEncPublicKey } {
  if (x25519Private.byteLength !== X25519_KEY_LEN) {
    throw new Error(`X25519 private key must be ${X25519_KEY_LEN} bytes.`);
  }
  if (mlKem1024Seed.byteLength !== ML_KEM_1024_SEED_LEN) {
    throw new Error(`ML-KEM-1024 seed must be ${ML_KEM_1024_SEED_LEN} bytes.`);
  }
  const x25519Public = x25519.getPublicKey(x25519Private);
  const mlKem = ml_kem1024.keygen(mlKem1024Seed);
  const kid = computeKid('enc:', x25519Public, mlKem.publicKey);
  return {
    priv: {
      kid,
      x25519Private: x25519Private.slice(),
      x25519Public,
      mlKem1024Seed: mlKem1024Seed.slice(),
      mlKem1024SecretKey: mlKem.secretKey,
      mlKem1024Public: mlKem.publicKey,
    },
    pub: {
      kid,
      x25519Public,
      mlKem1024Public: mlKem.publicKey,
    },
  };
}

export function generateEncryptionKeypair(): { priv: HybridEncPrivateKey; pub: HybridEncPublicKey } {
  return encKeypairFromSeeds(randomBytes(X25519_KEY_LEN), randomBytes(ML_KEM_1024_SEED_LEN));
}

export function signKeypairFromSeeds(
  ed25519Private: Uint8Array,
  mlDsa87Seed: Uint8Array
): { priv: HybridSignPrivateKey; pub: HybridSignPublicKey } {
  if (ed25519Private.byteLength !== ED25519_KEY_LEN) {
    throw new Error(`Ed25519 private key must be ${ED25519_KEY_LEN} bytes.`);
  }
  if (mlDsa87Seed.byteLength !== ML_DSA_87_SEED_LEN) {
    throw new Error(`ML-DSA-87 seed must be ${ML_DSA_87_SEED_LEN} bytes.`);
  }
  const ed25519Public = ed25519.getPublicKey(ed25519Private);
  const mlDsa = ml_dsa87.keygen(mlDsa87Seed);
  const kid = computeKid('sig:', ed25519Public, mlDsa.publicKey);
  return {
    priv: {
      kid,
      ed25519Private: ed25519Private.slice(),
      ed25519Public,
      mlDsa87Seed: mlDsa87Seed.slice(),
      mlDsa87SecretKey: mlDsa.secretKey,
      mlDsa87Public: mlDsa.publicKey,
    },
    pub: {
      kid,
      ed25519Public,
      mlDsa87Public: mlDsa.publicKey,
    },
  };
}

export function generateSigningKeypair(): { priv: HybridSignPrivateKey; pub: HybridSignPublicKey } {
  return signKeypairFromSeeds(randomBytes(ED25519_KEY_LEN), randomBytes(ML_DSA_87_SEED_LEN));
}

// =============================================================================
// Transcript-Bound Hybrid KEM Combiner (exact match with pqc_vault/core.py)
// =============================================================================
export function buildHybridKemContextInfo(
  ephX25519Public: Uint8Array,
  recipientX25519Public: Uint8Array,
  mlKemCt: Uint8Array,
  recipientMlKemPublic: Uint8Array
): Uint8Array {
  return concatBytes(
    utf8Encode(DOMAIN_KEM),
    ephX25519Public,
    recipientX25519Public,
    sha3_256(mlKemCt),
    sha3_256(recipientMlKemPublic)
  );
}

export function deriveHybridKemKey(
  ssPqc: Uint8Array,
  ssClassic: Uint8Array,
  salt: Uint8Array,
  ephX25519Public: Uint8Array,
  recipientX25519Public: Uint8Array,
  mlKemCt: Uint8Array,
  recipientMlKemPublic: Uint8Array
): Uint8Array {
  const ikm = concatBytes(ssPqc, ssClassic);
  const info = buildHybridKemContextInfo(
    ephX25519Public,
    recipientX25519Public,
    mlKemCt,
    recipientMlKemPublic
  );
  return hkdfSha3_256(ikm, salt, info, 32);
}

export function encapsulateHybrid(
  recipientPub: HybridEncPublicKey,
  options: { salt?: Uint8Array; ephX25519Private?: Uint8Array; mlKemSeed?: Uint8Array } = {}
): {
  symKey: Uint8Array;
  salt: Uint8Array;
  ephX25519Public: Uint8Array;
  mlKemCt: Uint8Array;
  ssClassic: Uint8Array;
  ssPqc: Uint8Array;
} {
  const salt = options.salt ?? randomBytes(32);
  const ephPriv = options.ephX25519Private ?? randomBytes(32);
  const ephX25519Public = x25519.getPublicKey(ephPriv);
  const ssClassic = x25519.getSharedSecret(ephPriv, recipientPub.x25519Public);
  const { cipherText: mlKemCt, sharedSecret: ssPqc } = ml_kem1024.encapsulate(
    recipientPub.mlKem1024Public,
    options.mlKemSeed
  );
  const symKey = deriveHybridKemKey(
    ssPqc,
    ssClassic,
    salt,
    ephX25519Public,
    recipientPub.x25519Public,
    mlKemCt,
    recipientPub.mlKem1024Public
  );
  return { symKey, salt, ephX25519Public, mlKemCt, ssClassic, ssPqc };
}

export function decapsulateHybrid(
  recipientPriv: HybridEncPrivateKey,
  salt: Uint8Array,
  ephX25519Public: Uint8Array,
  mlKemCt: Uint8Array
): Uint8Array {
  const ssClassic = x25519.getSharedSecret(recipientPriv.x25519Private, ephX25519Public);
  const ssPqc = ml_kem1024.decapsulate(mlKemCt, recipientPriv.mlKem1024SecretKey);
  return deriveHybridKemKey(
    ssPqc,
    ssClassic,
    salt,
    ephX25519Public,
    recipientPriv.x25519Public,
    mlKemCt,
    recipientPriv.mlKem1024Public
  );
}

// =============================================================================
// Hybrid Digital Signatures (PQCV v1 binary format, 4700 bytes)
// =============================================================================
export function signHybrid(data: Uint8Array, signingPriv: HybridSignPrivateKey): Uint8Array {
  const digest = concatBytes(utf8Encode(DOMAIN_SIG), sha3_512(data));
  const sigEd = ed25519.sign(digest, signingPriv.ed25519Private);
  const sigPq = ml_dsa87.sign(signingPriv.mlDsa87SecretKey, digest);
  return concatBytes(
    PQCV_MAGIC,
    new Uint8Array([PQCV_VERSION]),
    uint16Be(sigEd.byteLength),
    uint16Be(sigPq.byteLength),
    sigEd,
    sigPq
  );
}

export function verifyHybrid(
  data: Uint8Array,
  signature: Uint8Array,
  signingPub: HybridSignPublicKey
): boolean {
  try {
    if (signature.byteLength < 9) return false;
    if (!constantTimeEqual(signature.subarray(0, 4), PQCV_MAGIC)) return false;
    const version = signature[4];
    const lenEd = readUint16Be(signature, 5);
    const lenPq = readUint16Be(signature, 7);
    if (version !== PQCV_VERSION || signature.byteLength !== 9 + lenEd + lenPq) return false;
    if (lenEd !== ED25519_SIG_LEN) return false;

    const sigEd = signature.subarray(9, 9 + lenEd);
    const sigPq = signature.subarray(9 + lenEd);
    const digest = concatBytes(utf8Encode(DOMAIN_SIG), sha3_512(data));

    const edOk = ed25519.verify(sigEd, digest, signingPub.ed25519Public);
    if (!edOk) return false;
    return ml_dsa87.verify(signingPub.mlDsa87Public, digest, sigPq);
  } catch {
    return false;
  }
}

// =============================================================================
// PQCV v1 Binary Wire Formats (MESSAGE=1, STREAM_FILE=2, SEALED_MESSAGE=3)
// =============================================================================
async function pqcvEncryptWithMode(
  plaintext: Uint8Array,
  recipientPub: HybridEncPublicKey,
  mode: number,
  aad: Uint8Array
): Promise<Uint8Array> {
  const { symKey, salt, ephX25519Public, mlKemCt } = encapsulateHybrid(recipientPub);
  const nonce = randomBytes(12);
  const header = concatBytes(
    PQCV_MAGIC,
    new Uint8Array([PQCV_VERSION, mode]),
    salt,
    nonce,
    ephX25519Public,
    uint16Be(mlKemCt.byteLength),
    mlKemCt
  );
  const ct = await aesGcmEncrypt(symKey, nonce, plaintext, concatBytes(header, aad));
  return concatBytes(header, ct);
}

async function pqcvDecryptWithMode(
  envelope: Uint8Array,
  recipientPriv: HybridEncPrivateKey,
  expectedMode: number,
  aad: Uint8Array
): Promise<Uint8Array> {
  if (envelope.byteLength < 84) throw new Error('PQCV envelope truncated or malformed.');
  if (!constantTimeEqual(envelope.subarray(0, 4), PQCV_MAGIC)) {
    throw new Error('Invalid PQCV magic header.');
  }
  const version = envelope[4];
  const mode = envelope[5];
  if (version !== PQCV_VERSION || mode !== expectedMode) {
    throw new Error(`Unsupported PQCV version (${version}) or mode (${mode}).`);
  }
  const salt = envelope.subarray(6, 38);
  const nonce = envelope.subarray(38, 50);
  const ephPub = envelope.subarray(50, 82);
  const kemCtLen = readUint16Be(envelope, 82);
  const headerEnd = 84 + kemCtLen;
  if (envelope.byteLength < headerEnd + 16) {
    throw new Error('Invalid PQCV KEM ciphertext length or missing GCM tag.');
  }
  const mlKemCt = envelope.subarray(84, headerEnd);
  const header = envelope.subarray(0, headerEnd);
  const ct = envelope.subarray(headerEnd);

  const symKey = decapsulateHybrid(recipientPriv, salt, ephPub, mlKemCt);
  return aesGcmDecrypt(symKey, nonce, ct, concatBytes(header, aad));
}

export async function pqcvEncryptMessage(
  plaintext: Uint8Array,
  recipientPub: HybridEncPublicKey,
  aad: Uint8Array = new Uint8Array(0)
): Promise<Uint8Array> {
  return pqcvEncryptWithMode(plaintext, recipientPub, PQCV_MODE_MESSAGE, aad);
}

export async function pqcvDecryptMessage(
  envelope: Uint8Array,
  recipientPriv: HybridEncPrivateKey,
  aad: Uint8Array = new Uint8Array(0)
): Promise<Uint8Array> {
  return pqcvDecryptWithMode(envelope, recipientPriv, PQCV_MODE_MESSAGE, aad);
}

export async function pqcvSeal(
  plaintext: Uint8Array,
  recipientPub: HybridEncPublicKey,
  senderSignPriv: HybridSignPrivateKey,
  aad: Uint8Array = new Uint8Array(0)
): Promise<Uint8Array> {
  const binding = concatBytes(
    utf8Encode(DOMAIN_SEAL),
    utf8Encode(recipientPub.kid),
    sha3_256(aad),
    sha3_256(plaintext)
  );
  const sig = signHybrid(binding, senderSignPriv);
  const inner = concatBytes(uint32Be(sig.byteLength), sig, plaintext);
  return pqcvEncryptWithMode(inner, recipientPub, PQCV_MODE_SEALED_MESSAGE, aad);
}

export async function pqcvOpenSealed(
  envelope: Uint8Array,
  recipientPriv: HybridEncPrivateKey,
  senderSignPub: HybridSignPublicKey,
  aad: Uint8Array = new Uint8Array(0)
): Promise<Uint8Array> {
  const inner = await pqcvDecryptWithMode(envelope, recipientPriv, PQCV_MODE_SEALED_MESSAGE, aad);
  if (inner.byteLength < 4) throw new Error('Malformed PQCV sealed payload.');
  const sigLen = readUint32Be(inner, 0);
  if (inner.byteLength < 4 + sigLen) throw new Error('Truncated signature in PQCV sealed payload.');
  const sig = inner.subarray(4, 4 + sigLen);
  const plaintext = inner.subarray(4 + sigLen);

  const binding = concatBytes(
    utf8Encode(DOMAIN_SEAL),
    utf8Encode(recipientPriv.kid),
    sha3_256(aad),
    sha3_256(plaintext)
  );
  if (!verifyHybrid(binding, sig, senderSignPub)) {
    throw new Error('Sender hybrid signature verification failed for sealed message.');
  }
  return plaintext;
}

export async function pqcvEncryptStream(
  plaintext: Uint8Array,
  recipientPub: HybridEncPublicKey,
  chunkSize = DEFAULT_STREAM_CHUNK_SIZE
): Promise<Uint8Array> {
  if (chunkSize < 1024) throw new Error('chunkSize must be at least 1024 bytes.');
  const { symKey, salt, ephX25519Public, mlKemCt } = encapsulateHybrid(recipientPub);
  const noncePrefix = randomBytes(8);
  const header = concatBytes(
    PQCV_MAGIC,
    new Uint8Array([PQCV_VERSION, PQCV_MODE_STREAM_FILE]),
    salt,
    noncePrefix,
    ephX25519Public,
    uint16Be(mlKemCt.byteLength),
    mlKemCt
  );
  const headerHash = sha3_256(header);
  const parts: Uint8Array[] = [header];

  let offset = 0;
  let chunkIdx = 0;
  while (true) {
    const end = Math.min(offset + chunkSize, plaintext.byteLength);
    const chunk = plaintext.subarray(offset, end);
    const isLast = end >= plaintext.byteLength ? 1 : 0;
    const chunkNonce = concatBytes(noncePrefix, uint32Be(chunkIdx));
    const chunkAad = concatBytes(headerHash, uint32Be(chunkIdx), new Uint8Array([isLast]));
    const ctChunk = await aesGcmEncrypt(symKey, chunkNonce, chunk, chunkAad);
    parts.push(uint32Be(ctChunk.byteLength), new Uint8Array([isLast]), ctChunk);
    if (isLast === 1) break;
    offset = end;
    chunkIdx += 1;
  }
  return concatBytes(...parts);
}

export async function pqcvDecryptStream(
  archive: Uint8Array,
  recipientPriv: HybridEncPrivateKey
): Promise<Uint8Array> {
  if (archive.byteLength < 80) throw new Error('Invalid PQCV stream header.');
  if (!constantTimeEqual(archive.subarray(0, 4), PQCV_MAGIC)) {
    throw new Error('Invalid PQCV magic header.');
  }
  const version = archive[4];
  const mode = archive[5];
  if (version !== PQCV_VERSION || mode !== PQCV_MODE_STREAM_FILE) {
    throw new Error('Archive is not a PQCV stream file.');
  }
  const salt = archive.subarray(6, 38);
  const noncePrefix = archive.subarray(38, 46);
  const ephPub = archive.subarray(46, 78);
  const kemCtLen = readUint16Be(archive, 78);
  const headerEnd = 80 + kemCtLen;
  if (archive.byteLength < headerEnd) {
    throw new Error('Incomplete KEM header in PQCV stream archive.');
  }
  const mlKemCt = archive.subarray(80, headerEnd);
  const header = archive.subarray(0, headerEnd);
  const headerHash = sha3_256(header);
  const symKey = decapsulateHybrid(recipientPriv, salt, ephPub, mlKemCt);

  const chunks: Uint8Array[] = [];
  let offset = headerEnd;
  let chunkIdx = 0;
  let finished = false;
  while (offset < archive.byteLength) {
    if (offset + 5 > archive.byteLength) throw new Error('Corrupted chunk metadata.');
    const ctLen = readUint32Be(archive, offset);
    const isLast = archive[offset + 4];
    offset += 5;
    if (offset + ctLen > archive.byteLength) throw new Error('Truncated chunk payload.');
    const ctChunk = archive.subarray(offset, offset + ctLen);
    offset += ctLen;

    const chunkNonce = concatBytes(noncePrefix, uint32Be(chunkIdx));
    const chunkAad = concatBytes(headerHash, uint32Be(chunkIdx), new Uint8Array([isLast ?? 0]));
    const ptChunk = await aesGcmDecrypt(symKey, chunkNonce, ctChunk, chunkAad);
    chunks.push(ptChunk);

    if (isLast === 1) {
      if (offset !== archive.byteLength) {
        throw new Error('Unexpected trailing bytes after final chunk.');
      }
      finished = true;
      break;
    }
    chunkIdx += 1;
  }
  if (!finished) {
    throw new Error('PQCV stream archive truncated before final chunk.');
  }
  return concatBytes(...chunks);
}

export { ML_KEM_1024_CT_LEN };
