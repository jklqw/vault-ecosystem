import { argon2id } from '@noble/hashes/argon2';
import { hkdf } from '@noble/hashes/hkdf';
import { hmac } from '@noble/hashes/hmac';
import { sha256 as nobleSha256 } from '@noble/hashes/sha2';
import { sha3_256 as nobleSha3_256, sha3_512 as nobleSha3_512 } from '@noble/hashes/sha3';
import {
  ARGON2ID_HASH_LEN,
  ARGON2ID_MEMORY_KIB,
  ARGON2ID_PARALLELISM,
  ARGON2ID_SALT_LEN,
  ARGON2ID_TIME_COST,
  ECOSYSTEM_HKDF_SALT_V1,
  ECOSYSTEM_HKDF_SALT_V2,
  type EcosystemNamespace,
  INFO_BLIND_ID_V1,
  INFO_BLIND_ID_V2,
  INFO_PASSPHRASE_KEK,
  INFO_RECOVERY_KEK,
  LEGACY_PBKDF2_ITERATIONS,
  MODULE_DOMAIN_INFO_V1,
  MODULE_DOMAIN_INFO_V2,
} from './constants.js';
import { concatBytes, toBufferSource, toHexLower, utf8Encode } from './encoding.js';

export function sha256(data: Uint8Array): Uint8Array {
  return nobleSha256(data);
}

export function sha256Hex(data: Uint8Array): string {
  return toHexLower(nobleSha256(data));
}

export function sha3_256(data: Uint8Array): Uint8Array {
  return nobleSha3_256(data);
}

export function sha3_512(data: Uint8Array): Uint8Array {
  return nobleSha3_512(data);
}

export function hkdfSha3_256(
  ikm: Uint8Array,
  salt: Uint8Array,
  info: Uint8Array,
  length = 32
): Uint8Array {
  return hkdf(nobleSha3_256, ikm, salt, info, length);
}

export function hkdfSha256(
  ikm: Uint8Array,
  salt: Uint8Array,
  info: Uint8Array,
  length = 32
): Uint8Array {
  return hkdf(nobleSha256, ikm, salt, info, length);
}

export function hmacSha3_256(key: Uint8Array, data: Uint8Array): Uint8Array {
  return hmac(nobleSha3_256, key, data);
}

export function hmacSha256(key: Uint8Array, data: Uint8Array): Uint8Array {
  return hmac(nobleSha256, key, data);
}

export interface Argon2idParams {
  memoryKiB?: number;
  iterations?: number;
  parallelism?: number;
  hashLen?: number;
}

/**
 * Pure-JS Argon2id master KDF (zero WASM — safe under strict `script-src 'self'` CSP).
 * Defaults match ECOSYSTEM_PQC_SPEC.md: m=65536 KiB, t=3, p=1, dkLen=32, salt=32B.
 */
export function deriveArgon2idMaster(
  passphrase: string,
  salt: Uint8Array,
  params: Argon2idParams = {}
): Uint8Array {
  if (salt.byteLength !== ARGON2ID_SALT_LEN) {
    throw new Error(`Argon2id salt must be ${ARGON2ID_SALT_LEN} bytes.`);
  }
  return argon2id(utf8Encode(passphrase), salt, {
    m: params.memoryKiB ?? ARGON2ID_MEMORY_KIB,
    t: params.iterations ?? ARGON2ID_TIME_COST,
    p: params.parallelism ?? ARGON2ID_PARALLELISM,
    dkLen: params.hashLen ?? ARGON2ID_HASH_LEN,
  });
}

/** Legacy PBKDF2-SHA256 (600,000 iters) — import-only for old v1 `.zkcal.json` backups. */
export async function derivePbkdf2LegacyMaster(
  passphrase: string,
  salt: Uint8Array,
  iterations = LEGACY_PBKDF2_ITERATIONS
): Promise<Uint8Array> {
  const baseKey = await globalThis.crypto.subtle.importKey(
    'raw',
    toBufferSource(utf8Encode(passphrase)),
    'PBKDF2',
    false,
    ['deriveBits']
  );
  const bits = await globalThis.crypto.subtle.deriveBits(
    {
      name: 'PBKDF2',
      salt: toBufferSource(salt),
      iterations,
      hash: 'SHA-256',
    },
    baseKey,
    256
  );
  return new Uint8Array(bits);
}

export function derivePassphraseKek(passphraseMaster: Uint8Array, kdfSalt: Uint8Array): Uint8Array {
  return hkdfSha3_256(passphraseMaster, kdfSalt, utf8Encode(INFO_PASSPHRASE_KEK), 32);
}

export function deriveRecoveryKek(recoveryRaw: Uint8Array, recoverySalt: Uint8Array): Uint8Array {
  return hkdfSha3_256(recoveryRaw, recoverySalt, utf8Encode(INFO_RECOVERY_KEK), 32);
}

export function deriveBlindIdKey(dekRoot: Uint8Array): Uint8Array {
  return hkdfSha3_256(
    dekRoot,
    utf8Encode(ECOSYSTEM_HKDF_SALT_V2),
    utf8Encode(INFO_BLIND_ID_V2),
    32
  );
}

export function deriveModeBRecordKey(
  epochKey: Uint8Array,
  dekRoot: Uint8Array,
  namespace: EcosystemNamespace
): Uint8Array {
  const info = MODULE_DOMAIN_INFO_V2[namespace];
  return hkdfSha3_256(
    concatBytes(epochKey, dekRoot),
    utf8Encode(ECOSYSTEM_HKDF_SALT_V2),
    utf8Encode(info),
    32
  );
}

export function deriveBlindedBlobId(
  blindIdKey: Uint8Array,
  prefix: string,
  recordId: string
): string {
  const mac = hmacSha3_256(blindIdKey, utf8Encode(`record:${recordId}`));
  return `${prefix}/rec_${toHexLower(mac).slice(0, 32)}.enc`;
}

/** Legacy v1 domain key (calendar-vault & Android v1 dual-read). */
export function deriveLegacyV1DomainKey(
  masterKey: Uint8Array,
  namespace: EcosystemNamespace
): Uint8Array {
  const info = MODULE_DOMAIN_INFO_V1[namespace];
  return hkdfSha256(masterKey, utf8Encode(ECOSYSTEM_HKDF_SALT_V1), utf8Encode(info), 32);
}

export function deriveLegacyV1BlindIdKey(masterKey: Uint8Array): Uint8Array {
  return hkdfSha256(
    masterKey,
    utf8Encode(ECOSYSTEM_HKDF_SALT_V1),
    utf8Encode(INFO_BLIND_ID_V1),
    32
  );
}

export function deriveLegacyV1BlindedBlobId(
  legacyBlindKey: Uint8Array,
  prefix: string,
  recordId: string
): string {
  const mac = hmacSha256(legacyBlindKey, utf8Encode(`record:${recordId}`));
  return `${prefix}/rec_${toHexLower(mac).slice(0, 32)}.enc`;
}
