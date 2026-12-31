import { sha256 } from '@noble/hashes/sha2';
import { b64urlEncode, randomBytes } from './encoding.js';

const CROCKFORD_ALPHABET = '0123456789ABCDEFGHJKMNPQRSTVWXYZ';
const MOD37_ALPHABET = '0123456789ABCDEFGHJKMNPQRSTVWXYZ*~$=U';

export function generateRecoveryKey(): { raw: Uint8Array; formatted: string; fingerprint: string } {
  const raw = randomBytes(32);
  return {
    raw,
    formatted: encodeRecoveryKey(raw),
    fingerprint: recoveryKeyFingerprint(raw),
  };
}

/**
 * Encodes 32 random bytes into 53 chars: 52 Crockford Base32 chars + 1 Mod-37 checksum char,
 * formatted into 14 hyphenated groups (13x4 + 1).
 */
export function encodeRecoveryKey(rawBytes: Uint8Array): string {
  if (rawBytes.byteLength !== 32) {
    throw new Error('Recovery key entropy must be exactly 32 bytes.');
  }
  let bits = 0;
  let bitCount = 0;
  const chars: string[] = [];

  for (let i = 0; i < rawBytes.length; i += 1) {
    bits = (bits << 8) | rawBytes[i]!;
    bitCount += 8;
    while (bitCount >= 5) {
      bitCount -= 5;
      chars.push(CROCKFORD_ALPHABET[(bits >>> bitCount) & 0x1f]!);
    }
  }
  if (bitCount > 0) {
    chars.push(CROCKFORD_ALPHABET[(bits << (5 - bitCount)) & 0x1f]!);
  }
  if (chars.length !== 52) {
    throw new Error(`Expected 52 Crockford chars, got ${chars.length}`);
  }

  let acc = 0;
  for (const ch of chars) {
    acc = (acc * 32 + CROCKFORD_ALPHABET.indexOf(ch)) % 37;
  }
  chars.push(MOD37_ALPHABET[acc]!);

  const flat = chars.join('');
  const groups: string[] = [];
  for (let i = 0; i < flat.length; i += 4) {
    groups.push(flat.slice(i, i + 4));
  }
  return groups.join('-');
}

export function decodeRecoveryKey(formatted: string): Uint8Array {
  const normalized = formatted
    .replace(/[-\s]/g, '')
    .toUpperCase()
    .replace(/[IL]/g, '1')
    .replace(/O/g, '0');

  if (normalized.length !== 53) {
    throw new Error('Recovery key must contain 53 characters.');
  }

  const payloadChars = normalized.slice(0, 52);
  const checkChar = normalized[52]!;
  let acc = 0;
  let bits = 0;
  let bitCount = 0;
  const out: number[] = [];

  for (let i = 0; i < payloadChars.length; i += 1) {
    const ch = payloadChars[i]!;
    const idx = CROCKFORD_ALPHABET.indexOf(ch);
    if (idx < 0) {
      throw new Error(`Invalid Crockford Base32 character: ${ch}`);
    }
    acc = (acc * 32 + idx) % 37;
    bits = (bits << 5) | idx;
    bitCount += 5;
    while (bitCount >= 8) {
      bitCount -= 8;
      out.push((bits >>> bitCount) & 0xff);
    }
  }

  if (MOD37_ALPHABET[acc] !== checkChar) {
    throw new Error('Recovery key checksum mismatch.');
  }

  return new Uint8Array(out);
}

export function recoveryKeyFingerprint(rawBytes: Uint8Array): string {
  return b64urlEncode(sha256(rawBytes)).slice(0, 12);
}
