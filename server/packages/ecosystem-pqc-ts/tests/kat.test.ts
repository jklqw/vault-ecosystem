import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { describe, expect, it } from 'vitest';
import {
  ALG_MODE_A,
  ALG_MODE_B,
  DOMAIN_KEM,
  DOMAIN_SIG,
  HYBRID_SIG_LEN,
  KEM_CT_COMPOSITE_LEN,
  ML_DSA_87_PUB_LEN,
  ML_KEM_1024_PUB_LEN,
  SERVER_SIG_ALG,
  VaultCryptoV2,
  aesGcmDecrypt,
  b64urlDecode,
  b64urlEncode,
  buildHttpSignatureMessage,
  buildHybridKemContextInfo,
  concatBytes,
  decodeRecoveryKey,
  deriveArgon2idMaster,
  deriveBlindIdKey,
  deriveBlindedBlobId,
  deriveHybridKemKey,
  deriveModeBRecordKey,
  derivePassphraseKek,
  deriveRecoveryKek,
  encKeypairFromSeeds,
  encodeRecoveryKey,
  pqcvDecryptMessage,
  pqcvDecryptStream,
  pqcvOpenSealed,
  recoveryKeyFingerprint,
  sha3_512,
  sha256Hex,
  signHybrid,
  signKeypairFromSeeds,
  utf8Decode,
  utf8Encode,
  verifyHttpServerResponse,
  verifyHybrid,
  type EcosystemNamespace,
  type EncryptedEnvelopeV2ModeA,
  type EncryptedEnvelopeV2ModeB,
} from '../src/index.js';

const KAT_PATH = resolve(import.meta.dirname, '../../../../shared/pqc-kat-vectors.json');
const kat = JSON.parse(readFileSync(KAT_PATH, 'utf8'));

function loadKatKeys() {
  const k = kat.keys;
  const enc = encKeypairFromSeeds(
    b64urlDecode(k.user_enc.x25519_priv_b64u),
    b64urlDecode(k.user_enc.ml_kem_1024_seed_b64u)
  );
  const sign = signKeypairFromSeeds(
    b64urlDecode(k.user_sign.ed25519_priv_b64u),
    b64urlDecode(k.user_sign.ml_dsa_87_seed_b64u)
  );
  const srv = signKeypairFromSeeds(
    b64urlDecode(k.server_sign.ed25519_priv_b64u),
    b64urlDecode(k.server_sign.ml_dsa_87_seed_b64u)
  );
  return { enc, sign, srv };
}

describe('Cross-language KAT Oracle (shared/pqc-kat-vectors.json)', () => {
  it('derives identical portable seed keypairs and KIDs', () => {
    const { enc, sign, srv } = loadKatKeys();
    const k = kat.keys;

    expect(kat.schema_version).toBe(2);
    expect(kat.encoding).toBe('base64url-no-padding');

    expect(enc.pub.kid).toBe(k.user_enc.kid);
    expect(b64urlEncode(enc.pub.x25519Public)).toBe(k.user_enc.x25519_pub_b64u);
    expect(b64urlEncode(enc.pub.mlKem1024Public)).toBe(k.user_enc.ml_kem_1024_pub_b64u);
    expect(enc.pub.mlKem1024Public.byteLength).toBe(ML_KEM_1024_PUB_LEN);

    expect(sign.pub.kid).toBe(k.user_sign.kid);
    expect(b64urlEncode(sign.pub.ed25519Public)).toBe(k.user_sign.ed25519_pub_b64u);
    expect(b64urlEncode(sign.pub.mlDsa87Public)).toBe(k.user_sign.ml_dsa_87_pub_b64u);
    expect(sign.pub.mlDsa87Public.byteLength).toBe(ML_DSA_87_PUB_LEN);

    expect(srv.pub.kid).toBe(k.server_sign.kid);
    expect(k.server_sign.alg).toBe(SERVER_SIG_ALG);
  });

  it('matches Argon2id master KDF and PassphraseKEK byte-for-byte', () => {
    const a = kat.argon2id;
    const salt = b64urlDecode(a.salt_b64u);
    const master = deriveArgon2idMaster(a.passphrase_utf8, salt, {
      memoryKiB: a.memory_kib,
      iterations: a.time_cost,
      parallelism: a.parallelism,
      hashLen: a.hash_len,
    });
    expect(b64urlEncode(master)).toBe(a.expected_master_b64u);

    const kek = derivePassphraseKek(master, salt);
    expect(b64urlEncode(kek)).toBe(a.expected_passphrase_kek_b64u);
  });

  it('matches recovery key, HKDF-SHA3-256 wraps, blinded IDs, and all 12 module keys', async () => {
    const h = kat.hkdf_sha3_256;
    const dekRoot = b64urlDecode(kat.keys.dek_root_b64u);
    const epochKey = b64urlDecode(kat.keys.epoch_key_b64u);
    const passphraseKek = b64urlDecode(kat.argon2id.expected_passphrase_kek_b64u);

    // Recovery key (53-char Crockford Base32 + Mod-37)
    const rec = h.recovery;
    const recRaw = b64urlDecode(rec.raw_b64u);
    expect(encodeRecoveryKey(recRaw)).toBe(rec.formatted_53char);
    expect(b64urlEncode(decodeRecoveryKey(rec.formatted_53char))).toBe(rec.raw_b64u);
    // Alias normalization
    expect(b64urlEncode(decodeRecoveryKey(rec.formatted_53char.toLowerCase().replace(/-/g, ' ')))).toBe(rec.raw_b64u);
    expect(recoveryKeyFingerprint(recRaw)).toBe(rec.fingerprint);

    const recKek = deriveRecoveryKek(recRaw, b64urlDecode(rec.salt_b64u));
    expect(b64urlEncode(recKek)).toBe(rec.expected_recovery_kek_b64u);

    // Key wraps
    const kw = h.key_wraps;
    const unwrappedDekPw = await aesGcmDecrypt(
      passphraseKek,
      b64urlDecode(kw.wrapped_dek_nonce_b64u),
      b64urlDecode(kw.wrapped_dek_b64u),
      utf8Encode(kw.wrapped_dek_aad_utf8)
    );
    expect(b64urlEncode(unwrappedDekPw)).toBe(kat.keys.dek_root_b64u);

    const unwrappedDekRec = await aesGcmDecrypt(
      recKek,
      b64urlDecode(kw.recovery_wrapped_dek_nonce_b64u),
      b64urlDecode(kw.recovery_wrapped_dek_b64u),
      utf8Encode(kw.recovery_wrapped_dek_aad_utf8)
    );
    expect(b64urlEncode(unwrappedDekRec)).toBe(kat.keys.dek_root_b64u);

    const unwrappedBundle = await aesGcmDecrypt(
      dekRoot,
      b64urlDecode(kw.wrapped_key_bundle_nonce_b64u),
      b64urlDecode(kw.wrapped_key_bundle_b64u),
      utf8Encode(kw.wrapped_key_bundle_aad_utf8)
    );
    expect(JSON.parse(utf8Decode(unwrappedBundle))).toEqual(kw.wrapped_key_bundle_plaintext_json);

    // Blinded blob IDs
    const kBlind = deriveBlindIdKey(dekRoot);
    expect(b64urlEncode(kBlind)).toBe(h.blind_id.k_blind_b64u);
    for (const sample of h.blind_id.samples) {
      expect(deriveBlindedBlobId(kBlind, sample.prefix, sample.record_id)).toBe(sample.blob_id);
    }

    // All 12 module Mode B record keys
    const entries = Object.entries(h.expected_mode_b_record_keys_b64u) as [
      EcosystemNamespace,
      string,
    ][];
    expect(entries.length).toBe(12);
    for (const [ns, expectedB64u] of entries) {
      expect(b64urlEncode(deriveModeBRecordKey(epochKey, dekRoot, ns))).toBe(expectedB64u);
    }
  });

  it('matches hybrid KEM combiner and decrypts PQCV v1 message, sealed, and stream vectors', async () => {
    const { enc, sign } = loadKatKeys();
    const v = kat.hybrid_kem_pqcv_v1;
    expect(v.domain_kem_utf8).toBe(DOMAIN_KEM);

    // Message mode combiner check
    const m = v.message_mode;
    const ephPk = b64urlDecode(m.eph_x25519_pub_b64u);
    const mlKemCt = b64urlDecode(m.ml_kem_1024_ct_b64u);
    const contextInfo = buildHybridKemContextInfo(
      ephPk,
      enc.pub.x25519Public,
      mlKemCt,
      enc.pub.mlKem1024Public
    );
    expect(b64urlEncode(contextInfo)).toBe(m.combiner_info_b64u);

    const symKey = deriveHybridKemKey(
      b64urlDecode(m.ss_ml_kem_1024_b64u),
      b64urlDecode(m.ss_x25519_b64u),
      b64urlDecode(m.salt_b64u),
      ephPk,
      enc.pub.x25519Public,
      mlKemCt,
      enc.pub.mlKem1024Public
    );
    expect(b64urlEncode(symKey)).toBe(m.sym_key_b64u);

    const msgPlain = await pqcvDecryptMessage(
      b64urlDecode(m.envelope_b64u),
      enc.priv,
      utf8Encode(m.aad_utf8)
    );
    expect(utf8Decode(msgPlain)).toBe(m.plaintext_utf8);

    // Sealed mode
    const s = v.sealed_mode;
    const sealedPlain = await pqcvOpenSealed(
      b64urlDecode(s.envelope_b64u),
      enc.priv,
      sign.pub,
      utf8Encode(s.aad_utf8)
    );
    expect(utf8Decode(sealedPlain)).toBe(s.plaintext_utf8);

    // Streaming file mode
    const sf = v.stream_file_mode;
    const archiveBytes = b64urlDecode(sf.archive_b64u);
    expect(sha256Hex(archiveBytes)).toBe(sf.archive_sha256);
    const restored = await pqcvDecryptStream(archiveBytes, enc.priv);
    expect(restored.byteLength).toBe(sf.plaintext_len);
    expect(sha256Hex(restored)).toBe(sf.plaintext_sha256);
    expect(b64urlEncode(restored)).toBe(sf.plaintext_b64u);
  });

  it('decrypts EncryptedEnvelope v2 Mode A and Mode B golden vectors', async () => {
    const { enc, sign } = loadKatKeys();
    const vault = new VaultCryptoV2();
    vault.unlockWithRawKeys(
      kat.keys.vault_id,
      b64urlDecode(kat.keys.dek_root_b64u),
      enc.priv,
      sign.priv
    );

    // Mode A (wrapped EpochKey)
    const ma = kat.encrypted_envelope_v2_mode_a;
    expect(ma.alg).toBe(ALG_MODE_A);
    expect(ma.envelope.kemCiphertext.includes('=')).toBe(false);
    expect(b64urlDecode(ma.envelope.kemCiphertext).byteLength).toBe(KEM_CT_COMPOSITE_LEN);
    expect(sha256Hex(utf8Encode(ma.wire_json_utf8))).toBe(ma.wire_sha256);
    expect(ma.wire_sha256).not.toBe(ma.envelope.ciphertextSha256);

    const epochKey = await vault.loadEpochFromEnvelope(ma.envelope as EncryptedEnvelopeV2ModeA);
    expect(b64urlEncode(epochKey)).toBe(ma.plaintext_epoch_key_b64u);

    // Mode B (MEMOIR canonical v2 entry)
    const mb = kat.encrypted_envelope_v2_mode_b;
    expect(mb.alg).toBe(ALG_MODE_B);
    expect('kemCiphertext' in mb.envelope).toBe(false);
    expect(sha256Hex(utf8Encode(mb.wire_json_utf8))).toBe(mb.wire_sha256);
    expect(mb.wire_sha256).not.toBe(mb.envelope.ciphertextSha256);

    const plainBytes = await vault.decryptEnvelopeModeB(mb.envelope as EncryptedEnvelopeV2ModeB);
    expect(JSON.parse(utf8Decode(plainBytes))).toEqual(mb.plaintext_json);

    // Tampered envelope ID (AAD mismatch) must reject
    await expect(
      vault.decryptEnvelopeModeB({ ...(mb.envelope as EncryptedEnvelopeV2ModeB), id: 'mem_tampered' })
    ).rejects.toThrow();
  });

  it('verifies golden ML-DSA-87 + Ed25519 signatures and HTTP server response signature', () => {
    const { sign, srv } = loadKatKeys();
    const sigKat = kat.hybrid_signature;
    expect(sigKat.domain_sig_utf8).toBe(DOMAIN_SIG);

    const gen = sigKat.general;
    const msg = utf8Encode(gen.message_utf8);
    expect(b64urlEncode(concatBytes(utf8Encode(DOMAIN_SIG), sha3_512(msg)))).toBe(gen.digest_b64u);
    const sigBytes = b64urlDecode(gen.signature_b64u);
    expect(sigBytes.byteLength).toBe(HYBRID_SIG_LEN);
    expect(verifyHybrid(msg, sigBytes, sign.pub)).toBe(true);
    expect(verifyHybrid(concatBytes(msg, utf8Encode('!')), sigBytes, sign.pub)).toBe(false);

    // Fresh sign/verify round-trip (hedged ML-DSA-87 compatible)
    const freshSig = signHybrid(msg, sign.priv);
    expect(freshSig.byteLength).toBe(HYBRID_SIG_LEN);
    expect(verifyHybrid(msg, freshSig, sign.pub)).toBe(true);

    // Canonical HTTP response signature
    const http = sigKat.http_server_response;
    const body = utf8Encode(http.body_utf8);
    expect(sha256Hex(body)).toBe(http.body_sha256);
    const canonical = buildHttpSignatureMessage(
      http.method,
      http.path_with_query,
      http.headers['X-Server-Timestamp'],
      body
    );
    expect(utf8Decode(canonical)).toBe(http.canonical_message_utf8);

    expect(
      verifyHttpServerResponse(
        http.method,
        http.path_with_query,
        {
          alg: http.headers['X-Server-Alg'],
          timestamp: http.headers['X-Server-Timestamp'],
          signature: http.headers['X-Server-Signature'],
        },
        body,
        srv.pub
      )
    ).toBe(true);
    expect(
      verifyHttpServerResponse(
        http.method,
        http.path_with_query,
        {
          alg: http.headers['X-Server-Alg'],
          timestamp: http.headers['X-Server-Timestamp'],
          signature: http.headers['X-Server-Signature'],
        },
        concatBytes(body, utf8Encode(' ')),
        srv.pub
      )
    ).toBe(false);
  });
});
