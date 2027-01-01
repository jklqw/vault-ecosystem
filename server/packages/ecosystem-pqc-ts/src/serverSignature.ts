import { SERVER_SIG_ALG } from './constants.js';
import { b64urlDecode, b64urlEncode, utf8Encode } from './encoding.js';
import { signHybrid, verifyHybrid } from './hybrid.js';
import { sha256Hex } from './kdf.js';
import type { HybridSignPrivateKey, HybridSignPublicKey } from './types.js';

export interface HttpServerSignatureHeaders {
  'X-Server-Alg': string;
  'X-Server-Timestamp': string;
  'X-Server-Signature': string;
}

export function buildHttpSignatureMessage(
  method: string,
  pathWithQuery: string,
  timestamp: string,
  body: Uint8Array
): Uint8Array {
  const bodyHex = sha256Hex(body);
  return utf8Encode(`${method.toUpperCase()}|${pathWithQuery}|${timestamp}|${bodyHex}`);
}

export function signHttpServerResponse(
  method: string,
  pathWithQuery: string,
  timestamp: string,
  body: Uint8Array,
  signingPriv: HybridSignPrivateKey
): HttpServerSignatureHeaders {
  const msg = buildHttpSignatureMessage(method, pathWithQuery, timestamp, body);
  const sig = signHybrid(msg, signingPriv);
  return {
    'X-Server-Alg': SERVER_SIG_ALG,
    'X-Server-Timestamp': timestamp,
    'X-Server-Signature': b64urlEncode(sig),
  };
}

export function verifyHttpServerResponse(
  method: string,
  pathWithQuery: string,
  headers: { alg?: string | null; timestamp?: string | null; signature?: string | null },
  body: Uint8Array,
  serverPub: HybridSignPublicKey
): boolean {
  if (!headers.alg || headers.alg !== SERVER_SIG_ALG) return false;
  if (!headers.timestamp || !headers.signature) return false;
  let sigBytes: Uint8Array;
  try {
    sigBytes = b64urlDecode(headers.signature);
  } catch {
    return false;
  }
  const msg = buildHttpSignatureMessage(method, pathWithQuery, headers.timestamp, body);
  return verifyHybrid(msg, sigBytes, serverPub);
}
