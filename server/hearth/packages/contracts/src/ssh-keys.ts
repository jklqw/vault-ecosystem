import { z } from "zod";

export const MAX_SSH_KEYS_PER_USER = 25;
export const MIN_RSA_KEY_BITS = 2048;
export const MAX_RSA_KEY_BITS = 16_384;
export const MAX_SSH_PUBLIC_KEY_LENGTH = 8_192;

export const ALLOWED_SSH_KEY_ALGORITHMS = ["ssh-ed25519", "ssh-rsa"] as const;
export const SshKeyAlgorithmSchema = z.enum(ALLOWED_SSH_KEY_ALGORITHMS);
export type SshKeyAlgorithm = z.infer<typeof SshKeyAlgorithmSchema>;

export const CreateSshKeySchema = z.object({
  name: z.string().trim().min(1).max(80),
  publicKey: z.string().min(1).max(MAX_SSH_PUBLIC_KEY_LENGTH),
});
export type CreateSshKeyRequest = z.infer<typeof CreateSshKeySchema>;

export const SshKeySummarySchema = z.object({
  id: z.string(),
  name: z.string(),
  algorithm: SshKeyAlgorithmSchema,
  fingerprint: z.string(),
  lastUsedAt: z.string().datetime().nullable(),
  createdAt: z.string().datetime(),
});
export type SshKeySummary = z.infer<typeof SshKeySummarySchema>;

export interface ParsedSshPublicKey {
  algorithm: SshKeyAlgorithm;
  /** Canonical normalized `<algorithm> <base64>` without untrusted comments or options. */
  publicKey: string;
  /** Raw decoded OpenSSH wire bytes suitable for SHA-256 fingerprinting. */
  wireBytes: Uint8Array;
  rsaBits?: number | undefined;
}

export class InvalidSshKeyError extends Error {
  public readonly code: string;

  constructor(code: string, message: string) {
    super(message);
    this.name = "InvalidSshKeyError";
    this.code = code;
  }
}

// eslint-disable-next-line no-control-regex
const CONTROL_CHAR_RE = /[\x00-\x1f\x7f]/;
const BASE64_RE = /^[A-Za-z0-9+/]+={0,2}$/;

function decodeBase64(b64: string): Uint8Array {
  if (!BASE64_RE.test(b64) || b64.length % 4 !== 0) {
    throw new InvalidSshKeyError("INVALID_SSH_KEY", "SSH public key body is not valid base64");
  }
  const binary = atob(b64);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i += 1) {
    bytes[i] = binary.charCodeAt(i);
  }
  return bytes;
}

function encodeBase64(bytes: Uint8Array): string {
  let binary = "";
  for (let i = 0; i < bytes.length; i += 1) {
    binary += String.fromCharCode(bytes[i]!);
  }
  return btoa(binary);
}

function readUint32BE(buf: Uint8Array, offset: number): number {
  if (offset + 4 > buf.length) {
    throw new InvalidSshKeyError("INVALID_SSH_KEY", "Truncated SSH public key wire format");
  }
  return (
    ((buf[offset]! << 24) >>> 0) +
    (buf[offset + 1]! << 16) +
    (buf[offset + 2]! << 8) +
    buf[offset + 3]!
  );
}

function readField(buf: Uint8Array, offset: number): { bytes: Uint8Array; nextOffset: number } {
  const len = readUint32BE(buf, offset);
  const start = offset + 4;
  const end = start + len;
  if (end > buf.length) {
    throw new InvalidSshKeyError("INVALID_SSH_KEY", "Truncated SSH public key field");
  }
  return { bytes: buf.subarray(start, end), nextOffset: end };
}

function mpintBitLength(mpint: Uint8Array): number {
  if (mpint.length === 0) return 0;
  // OpenSSH mpint forbids negative MSB without leading 0x00 sign byte.
  if ((mpint[0]! & 0x80) !== 0) {
    throw new InvalidSshKeyError("INVALID_SSH_KEY", "Invalid negative RSA mpint value");
  }
  let idx = 0;
  while (idx < mpint.length && mpint[idx] === 0) {
    idx += 1;
  }
  if (idx >= mpint.length) return 0;
  const first = mpint[idx]!;
  const msbBits = 32 - Math.clz32(first);
  return (mpint.length - idx - 1) * 8 + msbBits;
}

/**
 * Browser-safe OpenSSH public key parser & strict allowlist validator.
 * Allows ONLY `ssh-ed25519` and `ssh-rsa` (>= 2048 bits).
 * Rejects private keys, multi-line input, control chars, authorized_keys options prefixes,
 * DSA (`ssh-dss`), ECDSA, weak RSA (< 2048 bits), and malformed wire payloads.
 */
export function parseSshPublicKey(rawInput: string): ParsedSshPublicKey {
  if (typeof rawInput !== "string") {
    throw new InvalidSshKeyError("INVALID_SSH_KEY", "SSH public key must be a string");
  }
  if (rawInput.length > MAX_SSH_PUBLIC_KEY_LENGTH) {
    throw new InvalidSshKeyError("INVALID_SSH_KEY", "SSH public key is too large");
  }
  if (/PRIVATE KEY/i.test(rawInput)) {
    throw new InvalidSshKeyError(
      "PRIVATE_KEY_REJECTED",
      "Private keys are forbidden; provide a public key only",
    );
  }
  const trimmed = rawInput.trim();
  if (trimmed.length === 0) {
    throw new InvalidSshKeyError("INVALID_SSH_KEY", "SSH public key cannot be empty");
  }
  if (CONTROL_CHAR_RE.test(trimmed)) {
    throw new InvalidSshKeyError(
      "INVALID_SSH_KEY",
      "SSH public key must be a single line without control characters",
    );
  }

  const parts = trimmed.split(/\s+/);
  if (parts.length < 2) {
    throw new InvalidSshKeyError(
      "INVALID_SSH_KEY",
      "SSH public key must contain '<algorithm> <base64>'",
    );
  }

  const algToken = parts[0]!;
  const keyBody = parts[1]!;

  if (algToken !== "ssh-ed25519" && algToken !== "ssh-rsa") {
    throw new InvalidSshKeyError(
      "UNSUPPORTED_SSH_KEY_ALGORITHM",
      `Unsupported SSH key algorithm '${algToken}'. Only ssh-ed25519 and ssh-rsa (>= 2048 bits) are allowed.`,
    );
  }

  const wireBytes = decodeBase64(keyBody);
  const canonicalB64 = encodeBase64(wireBytes);
  if (canonicalB64 !== keyBody) {
    throw new InvalidSshKeyError("INVALID_SSH_KEY", "SSH public key base64 is not canonical");
  }

  const algField = readField(wireBytes, 0);
  const wireAlg = new TextDecoder().decode(algField.bytes);
  if (wireAlg !== algToken) {
    throw new InvalidSshKeyError(
      "INVALID_SSH_KEY",
      "SSH key algorithm prefix does not match wire payload",
    );
  }

  if (algToken === "ssh-ed25519") {
    const pubField = readField(wireBytes, algField.nextOffset);
    if (pubField.bytes.length !== 32 || pubField.nextOffset !== wireBytes.length) {
      throw new InvalidSshKeyError(
        "INVALID_SSH_KEY",
        "ssh-ed25519 public key must contain exactly 32 key bytes",
      );
    }
    return {
      algorithm: "ssh-ed25519",
      publicKey: `ssh-ed25519 ${canonicalB64}`,
      wireBytes,
    };
  }

  // ssh-rsa: exponent `e`, modulus `n`
  const expField = readField(wireBytes, algField.nextOffset);
  const modField = readField(wireBytes, expField.nextOffset);
  if (modField.nextOffset !== wireBytes.length) {
    throw new InvalidSshKeyError(
      "INVALID_SSH_KEY",
      "ssh-rsa public key contains unexpected trailing bytes",
    );
  }
  const expBits = mpintBitLength(expField.bytes);
  const expLastByte = expField.bytes[expField.bytes.length - 1] ?? 0;
  if (expBits < 2 || (expLastByte & 1) === 0) {
    throw new InvalidSshKeyError("INVALID_SSH_KEY", "ssh-rsa public exponent is invalid");
  }
  const rsaBits = mpintBitLength(modField.bytes);
  if (rsaBits < MIN_RSA_KEY_BITS) {
    throw new InvalidSshKeyError(
      "WEAK_SSH_KEY",
      `ssh-rsa key must be at least ${MIN_RSA_KEY_BITS} bits (got ${rsaBits})`,
    );
  }
  if (rsaBits > MAX_RSA_KEY_BITS) {
    throw new InvalidSshKeyError(
      "INVALID_SSH_KEY",
      `ssh-rsa key exceeds maximum supported size of ${MAX_RSA_KEY_BITS} bits`,
    );
  }

  return {
    algorithm: "ssh-rsa",
    publicKey: `ssh-rsa ${canonicalB64}`,
    wireBytes,
    rsaBits,
  };
}
