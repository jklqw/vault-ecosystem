#!/usr/bin/env python3
"""
Generate /home/vbnm/Projects/SUPER/shared/pqc-kat-vectors.json using REAL
ML-KEM-1024, X25519, ML-DSA-87, Ed25519, HKDF-SHA3-256, HMAC-SHA3-256,
AES-256-GCM, and Argon2id primitives.
"""

from __future__ import annotations

import hashlib
import json
import struct
import sys
import tempfile
from pathlib import Path

from cryptography.hazmat.backends.openssl import backend as openssl_backend
from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric.x25519 import (
    X25519PrivateKey,
    X25519PublicKey,
)
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

REPO_ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(REPO_ROOT / "src"))

from pqc_vault.core import (
    DOMAIN_KEM,
    DOMAIN_SEAL,
    DOMAIN_SIG,
    MAGIC_BYTES,
    MODE_MESSAGE,
    MODE_SEALED_MESSAGE,
    MODE_STREAM_FILE,
    PQCVault,
    PROTOCOL_VERSION,
    _kem_backend_name,
    _ml_kem_encap,
    _sig_backend_name,
)
from pqc_vault.ecosystem import (
    ALG_MODE_A,
    ALG_MODE_B,
    ARGON2ID_HASH_LEN,
    ARGON2ID_MEMORY_KIB,
    ARGON2ID_PARALLELISM,
    ARGON2ID_SALT_LEN,
    ARGON2ID_TIME_COST,
    ECOSYSTEM_HKDF_SALT_V2,
    INFO_BLIND_ID_V2,
    INFO_PASSPHRASE_KEK,
    INFO_RECOVERY_KEK,
    MODULE_DOMAIN_INFO,
    SERVER_SIG_ALG,
    SPEC_VERSION,
    b64url_encode,
    build_envelope_v2_aad,
    build_http_signature_message,
    canonical_json_bytes,
    compute_sha256_hex,
    derive_argon2id_master,
    derive_blind_id_key,
    derive_blinded_blob_id,
    derive_mode_b_record_key,
    derive_passphrase_kek,
    derive_recovery_kek,
    enc_keypair_from_seeds,
    encode_recovery_key,
    encrypt_envelope_v2_mode_a,
    encrypt_envelope_v2_mode_b,
    recovery_key_fingerprint,
    sign_http_response,
    sign_keypair_from_seeds,
)
from pqc_vault.keys import KEM_ALG, SIG_ALG

OUTPUT_PATH = REPO_ROOT.parent.parent.parent / "shared" / "pqc-kat-vectors.json"


def _seed(byte_val: int, length: int = 32) -> bytes:
    """Deterministic non-trivial seed bytes via SHAKE-256."""
    return hashlib.shake_256(f"super-pqc-kat-seed:{byte_val}".encode("ascii")).digest(
        length
    )


def build_vectors() -> dict:
    # Deterministic base secrets
    vault_id = "vault_00000000-0000-4000-8000-000000000001"
    updated_at = "2026-12-31T22:00:00.000Z"
    passphrase = "correct-horse-quantum-battery-staple!"
    kdf_salt = _seed(1, ARGON2ID_SALT_LEN)
    recovery_raw = _seed(2, 32)
    recovery_salt = _seed(3, 32)
    dek_root = _seed(4, 32)
    epoch_id = "ep_2026_12_01"
    epoch_key = _seed(5, 32)

    # Portable FIPS 203/204 & RFC 7748/8032 keypairs from deterministic seeds
    enc_x25519_priv = _seed(10, 32)
    enc_mlkem_seed = _seed(11, 64)
    enc_priv, enc_pub = enc_keypair_from_seeds(enc_x25519_priv, enc_mlkem_seed)

    sign_ed25519_priv = _seed(20, 32)
    sign_mldsa_seed = _seed(21, 32)
    sign_priv, sign_pub = sign_keypair_from_seeds(sign_ed25519_priv, sign_mldsa_seed)

    server_ed25519_priv = _seed(30, 32)
    server_mldsa_seed = _seed(31, 32)
    server_sign_priv, server_sign_pub = sign_keypair_from_seeds(
        server_ed25519_priv, server_mldsa_seed
    )

    # 1. Argon2id Master KDF
    passphrase_master = derive_argon2id_master(passphrase, kdf_salt)
    passphrase_kek = derive_passphrase_kek(passphrase_master, kdf_salt)

    # 2. Recovery Key & KEK + Key Wraps
    recovery_formatted = encode_recovery_key(recovery_raw)
    recovery_fp = recovery_key_fingerprint(recovery_raw)
    recovery_kek = derive_recovery_kek(recovery_raw, recovery_salt)

    wrap_dek_nonce = _seed(40, 12)
    wrap_dek_aad = f"jklqw:zk:v2|dek-wrap|{vault_id}".encode("utf-8")
    wrapped_dek = AESGCM(passphrase_kek).encrypt(wrap_dek_nonce, dek_root, wrap_dek_aad)

    wrap_rec_nonce = _seed(41, 12)
    wrap_rec_aad = f"jklqw:zk:v2|recovery-wrap|{vault_id}".encode("utf-8")
    recovery_wrapped_dek = AESGCM(recovery_kek).encrypt(
        wrap_rec_nonce, dek_root, wrap_rec_aad
    )

    key_bundle_obj = {
        "v": 2,
        "encAlg": "ML-KEM-1024+X25519",
        "signAlg": "ML-DSA-87+Ed25519",
        "encKid": enc_pub.kid,
        "signKid": sign_pub.kid,
        "encPriv": {
            "x25519": b64url_encode(enc_x25519_priv),
            "mlKem1024Seed": b64url_encode(enc_mlkem_seed),
        },
        "signPriv": {
            "ed25519": b64url_encode(sign_ed25519_priv),
            "mlDsa87Seed": b64url_encode(sign_mldsa_seed),
        },
    }
    wrap_kb_nonce = _seed(42, 12)
    wrap_kb_aad = f"jklqw:zk:v2|keybundle|{vault_id}".encode("utf-8")
    wrapped_key_bundle = AESGCM(dek_root).encrypt(
        wrap_kb_nonce, canonical_json_bytes(key_bundle_obj), wrap_kb_aad
    )

    # 3. HKDF-SHA3-256 domain keys & blinded blob IDs
    blind_id_key = derive_blind_id_key(dek_root)
    module_keys = {
        ns: b64url_encode(derive_mode_b_record_key(epoch_key, dek_root, ns))
        for ns in sorted(MODULE_DOMAIN_INFO.keys())
    }
    blinded_samples = [
        {
            "prefix": "cal",
            "record_id": "evt_11111111-1111-4111-8111-111111111111",
            "blob_id": derive_blinded_blob_id(
                blind_id_key, "cal", "evt_11111111-1111-4111-8111-111111111111"
            ),
        },
        {
            "prefix": "mem",
            "record_id": "mem_22222222-2222-4222-8222-222222222222",
            "blob_id": derive_blinded_blob_id(
                blind_id_key, "mem", "mem_22222222-2222-4222-8222-222222222222"
            ),
        },
        {
            "prefix": "sbd",
            "record_id": "sbd_33333333-3333-4333-8333-333333333333",
            "blob_id": derive_blinded_blob_id(
                blind_id_key, "sbd", "sbd_33333333-3333-4333-8333-333333333333"
            ),
        },
    ]

    # 4. Hybrid KEM PQCV v1 (combiner + MODE_MESSAGE + MODE_SEALED_MESSAGE + MODE_STREAM_FILE)
    msg_salt = _seed(50, 32)
    msg_nonce = _seed(51, 12)
    msg_eph_x_priv = _seed(52, 32)
    eph_priv_obj = X25519PrivateKey.from_private_bytes(msg_eph_x_priv)
    eph_x_pub = eph_priv_obj.public_key().public_bytes(
        encoding=serialization.Encoding.Raw,
        format=serialization.PublicFormat.Raw,
    )
    ss_classic = eph_priv_obj.exchange(
        X25519PublicKey.from_public_bytes(enc_pub.x25519_public)
    )
    ml_kem_ct, ss_pqc = _ml_kem_encap(enc_pub.ml_kem_public)
    combiner_info = (
        DOMAIN_KEM
        + eph_x_pub
        + enc_pub.x25519_public
        + hashlib.sha3_256(ml_kem_ct).digest()
        + hashlib.sha3_256(enc_pub.ml_kem_public).digest()
    )
    msg_sym_key = PQCVault._derive_hybrid_key(
        ss_pqc=ss_pqc,
        ss_classic=ss_classic,
        salt=msg_salt,
        eph_x25519_pk=eph_x_pub,
        recipient_x25519_pk=enc_pub.x25519_public,
        ml_kem_ct=ml_kem_ct,
        recipient_ml_kem_pk=enc_pub.ml_kem_public,
    )
    msg_plaintext = b"SUPER Hybrid PQC KAT message payload (ML-KEM-1024 + X25519)"
    msg_aad = b"kat:pqcv:v1:message"
    msg_header = (
        MAGIC_BYTES
        + struct.pack(">BB", PROTOCOL_VERSION, MODE_MESSAGE)
        + msg_salt
        + msg_nonce
        + eph_x_pub
        + struct.pack(">H", len(ml_kem_ct))
        + ml_kem_ct
    )
    msg_ct = AESGCM(msg_sym_key).encrypt(
        msg_nonce, msg_plaintext, msg_header + msg_aad
    )
    pqcv_message_envelope = msg_header + msg_ct

    # Sealed message (MODE_SEALED_MESSAGE = 3)
    sealed_plaintext = b"SUPER authenticated sign-then-encrypt KAT payload"
    sealed_aad = b"kat:pqcv:v1:sealed"
    pqcv_sealed_envelope = PQCVault.seal(
        sealed_plaintext, enc_pub, sign_priv, aad=sealed_aad
    )

    # Streaming file archive (MODE_STREAM_FILE = 2, 2 chunks)
    stream_plaintext = (b"PQC-STREAM-CHUNK-0!" * 120) + (b"PQC-STREAM-CHUNK-1!" * 80)
    with tempfile.TemporaryDirectory() as td:
        src = Path(td) / "kat.bin"
        enc = Path(td) / "kat.bin.pqc"
        dec = Path(td) / "kat.restored.bin"
        src.write_bytes(stream_plaintext)
        PQCVault.encrypt_file(src, enc, enc_pub, chunk_size=2048)
        PQCVault.decrypt_file(enc, dec, enc_priv)
        assert dec.read_bytes() == stream_plaintext
        pqcv_stream_archive = enc.read_bytes()

    # 5. EncryptedEnvelope v2 Mode A (wraps EpochKey inside manifest)
    mode_a_env = encrypt_envelope_v2_mode_a(
        namespace="manifest",
        record_id=epoch_id,
        plaintext=epoch_key,
        recipient_pub=enc_pub,
        updated_at=updated_at,
        salt=_seed(60, 32),
        eph_x25519_priv=_seed(61, 32),
        iv=_seed(62, 12),
    )
    mode_a_wire = canonical_json_bytes(mode_a_env)
    mode_a_aad = build_envelope_v2_aad("manifest", epoch_id, ALG_MODE_A, enc_pub.kid)

    # 6. EncryptedEnvelope v2 Mode B (MEMOIR canonical v2 entry)
    memoir_record = {
        "id": "mem_22222222-2222-4222-8222-222222222222",
        "dayKey": "2026-12-31",
        "entryDate": "2026-12-31T21:30:00.000Z",
        "title": "Post-Quantum Milestone",
        "bodyMarkdown": "Migrated ecosystem to **ML-KEM-1024 + X25519**.",
        "mood": "focused",
        "tags": ["pqc", "milestone"],
        "isPinned": True,
        "isTimeCapsule": False,
        "unlockAt": None,
        "attachmentIds": [],
        "schemaVersion": 2,
        "createdAt": "2026-12-31T21:30:00.000Z",
        "updatedAt": updated_at,
        "deletedAt": None,
        "rev": 1,
        "deviceId": "oracle_py_01",
    }
    mode_b_env = encrypt_envelope_v2_mode_b(
        namespace="memoir",
        record_id=memoir_record["id"],
        plaintext=canonical_json_bytes(memoir_record),
        epoch_id=epoch_id,
        epoch_key=epoch_key,
        dek_root=dek_root,
        updated_at=updated_at,
        iv=_seed(70, 12),
    )
    mode_b_wire = canonical_json_bytes(mode_b_env)
    mode_b_aad = build_envelope_v2_aad(
        "memoir", memoir_record["id"], ALG_MODE_B, epoch_id
    )

    # 7. Hybrid Digital Signature (general + canonical HTTP server response signature)
    general_msg = b"SUPER ecosystem hybrid signature KAT payload"
    general_digest = DOMAIN_SIG + hashlib.sha3_512(general_msg).digest()
    general_sig = PQCVault.sign(general_msg, sign_priv)

    http_method = "GET"
    http_path = "/api/v1/blobs?prefix=cal%2F"
    http_timestamp = "2026-12-31T22:00:00Z"
    http_body = canonical_json_bytes(
        [
            {
                "blobId": blinded_samples[0]["blob_id"],
                "dataType": "calendar",
                "blobKind": "record",
                "ciphertextSha256": compute_sha256_hex(mode_b_wire),
                "etag": '"etag_kat_001"',
                "updatedAt": updated_at,
                "sizeBytes": len(mode_b_wire),
            }
        ]
    )
    http_canonical_msg = build_http_signature_message(
        http_method, http_path, http_timestamp, http_body
    )
    http_headers = sign_http_response(
        http_method, http_path, http_timestamp, http_body, server_sign_priv
    )

    return {
        "schema_version": 2,
        "spec_version": SPEC_VERSION,
        "encoding": "base64url-no-padding",
        "generated_by": {
            "python_version": sys.version.split()[0],
            "kem_backend": _kem_backend_name(),
            "sig_backend": _sig_backend_name(),
            "openssl_version": openssl_backend.openssl_version_text(),
            "kem_alg": KEM_ALG,
            "sig_alg": SIG_ALG,
        },
        "keys": {
            "vault_id": vault_id,
            "dek_root_b64u": b64url_encode(dek_root),
            "epoch_id": epoch_id,
            "epoch_key_b64u": b64url_encode(epoch_key),
            "user_enc": {
                "kid": enc_pub.kid,
                "x25519_priv_b64u": b64url_encode(enc_x25519_priv),
                "x25519_pub_b64u": b64url_encode(enc_pub.x25519_public),
                "ml_kem_1024_seed_b64u": b64url_encode(enc_mlkem_seed),
                "ml_kem_1024_pub_b64u": b64url_encode(enc_pub.ml_kem_public),
            },
            "user_sign": {
                "kid": sign_pub.kid,
                "ed25519_priv_b64u": b64url_encode(sign_ed25519_priv),
                "ed25519_pub_b64u": b64url_encode(sign_pub.ed25519_public),
                "ml_dsa_87_seed_b64u": b64url_encode(sign_mldsa_seed),
                "ml_dsa_87_pub_b64u": b64url_encode(sign_pub.ml_dsa_public),
            },
            "server_sign": {
                "alg": SERVER_SIG_ALG,
                "kid": server_sign_pub.kid,
                "ed25519_priv_b64u": b64url_encode(server_ed25519_priv),
                "ed25519_pub_b64u": b64url_encode(server_sign_pub.ed25519_public),
                "ml_dsa_87_seed_b64u": b64url_encode(server_mldsa_seed),
                "ml_dsa_87_pub_b64u": b64url_encode(server_sign_pub.ml_dsa_public),
            },
        },
        "argon2id": {
            "passphrase_utf8": passphrase,
            "salt_b64u": b64url_encode(kdf_salt),
            "memory_kib": ARGON2ID_MEMORY_KIB,
            "time_cost": ARGON2ID_TIME_COST,
            "parallelism": ARGON2ID_PARALLELISM,
            "hash_len": ARGON2ID_HASH_LEN,
            "expected_master_b64u": b64url_encode(passphrase_master),
            "hkdf_info_utf8": INFO_PASSPHRASE_KEK.decode("utf-8"),
            "expected_passphrase_kek_b64u": b64url_encode(passphrase_kek),
        },
        "hkdf_sha3_256": {
            "ecosystem_salt_utf8": ECOSYSTEM_HKDF_SALT_V2.decode("utf-8"),
            "recovery": {
                "raw_b64u": b64url_encode(recovery_raw),
                "formatted_53char": recovery_formatted,
                "fingerprint": recovery_fp,
                "salt_b64u": b64url_encode(recovery_salt),
                "hkdf_info_utf8": INFO_RECOVERY_KEK.decode("utf-8"),
                "expected_recovery_kek_b64u": b64url_encode(recovery_kek),
            },
            "key_wraps": {
                "wrapped_dek_nonce_b64u": b64url_encode(wrap_dek_nonce),
                "wrapped_dek_aad_utf8": wrap_dek_aad.decode("utf-8"),
                "wrapped_dek_b64u": b64url_encode(wrapped_dek),
                "recovery_wrapped_dek_nonce_b64u": b64url_encode(wrap_rec_nonce),
                "recovery_wrapped_dek_aad_utf8": wrap_rec_aad.decode("utf-8"),
                "recovery_wrapped_dek_b64u": b64url_encode(recovery_wrapped_dek),
                "wrapped_key_bundle_nonce_b64u": b64url_encode(wrap_kb_nonce),
                "wrapped_key_bundle_aad_utf8": wrap_kb_aad.decode("utf-8"),
                "wrapped_key_bundle_plaintext_json": key_bundle_obj,
                "wrapped_key_bundle_b64u": b64url_encode(wrapped_key_bundle),
            },
            "blind_id": {
                "hkdf_info_utf8": INFO_BLIND_ID_V2.decode("utf-8"),
                "k_blind_b64u": b64url_encode(blind_id_key),
                "samples": blinded_samples,
            },
            "module_domain_info": MODULE_DOMAIN_INFO,
            "expected_mode_b_record_keys_b64u": module_keys,
        },
        "hybrid_kem_pqcv_v1": {
            "domain_kem_utf8": DOMAIN_KEM.decode("utf-8"),
            "message_mode": {
                "mode": MODE_MESSAGE,
                "salt_b64u": b64url_encode(msg_salt),
                "nonce_b64u": b64url_encode(msg_nonce),
                "eph_x25519_priv_b64u": b64url_encode(msg_eph_x_priv),
                "eph_x25519_pub_b64u": b64url_encode(eph_x_pub),
                "ss_x25519_b64u": b64url_encode(ss_classic),
                "ml_kem_1024_ct_b64u": b64url_encode(ml_kem_ct),
                "ss_ml_kem_1024_b64u": b64url_encode(ss_pqc),
                "combiner_info_b64u": b64url_encode(combiner_info),
                "sym_key_b64u": b64url_encode(msg_sym_key),
                "aad_utf8": msg_aad.decode("utf-8"),
                "plaintext_utf8": msg_plaintext.decode("utf-8"),
                "envelope_b64u": b64url_encode(pqcv_message_envelope),
            },
            "sealed_mode": {
                "mode": MODE_SEALED_MESSAGE,
                "domain_seal_utf8": DOMAIN_SEAL.decode("utf-8"),
                "aad_utf8": sealed_aad.decode("utf-8"),
                "plaintext_utf8": sealed_plaintext.decode("utf-8"),
                "envelope_b64u": b64url_encode(pqcv_sealed_envelope),
            },
            "stream_file_mode": {
                "mode": MODE_STREAM_FILE,
                "chunk_size": 2048,
                "plaintext_sha256": compute_sha256_hex(stream_plaintext),
                "plaintext_len": len(stream_plaintext),
                "plaintext_b64u": b64url_encode(stream_plaintext),
                "archive_sha256": compute_sha256_hex(pqcv_stream_archive),
                "archive_b64u": b64url_encode(pqcv_stream_archive),
            },
        },
        "encrypted_envelope_v2_mode_a": {
            "alg": ALG_MODE_A,
            "namespace": "manifest",
            "id": epoch_id,
            "aad_utf8": mode_a_aad.decode("utf-8"),
            "plaintext_epoch_key_b64u": b64url_encode(epoch_key),
            "envelope": mode_a_env,
            "wire_json_utf8": mode_a_wire.decode("utf-8"),
            "wire_sha256": compute_sha256_hex(mode_a_wire),
        },
        "encrypted_envelope_v2_mode_b": {
            "alg": ALG_MODE_B,
            "namespace": "memoir",
            "id": memoir_record["id"],
            "epoch_id": epoch_id,
            "record_key_b64u": b64url_encode(
                derive_mode_b_record_key(epoch_key, dek_root, "memoir")
            ),
            "aad_utf8": mode_b_aad.decode("utf-8"),
            "plaintext_json": memoir_record,
            "envelope": mode_b_env,
            "wire_json_utf8": mode_b_wire.decode("utf-8"),
            "wire_sha256": compute_sha256_hex(mode_b_wire),
        },
        "hybrid_signature": {
            "domain_sig_utf8": DOMAIN_SIG.decode("utf-8"),
            "general": {
                "message_utf8": general_msg.decode("utf-8"),
                "digest_b64u": b64url_encode(general_digest),
                "signature_b64u": b64url_encode(general_sig),
                "signature_byte_len": len(general_sig),
            },
            "http_server_response": {
                "method": http_method,
                "path_with_query": http_path,
                "body_utf8": http_body.decode("utf-8"),
                "body_sha256": compute_sha256_hex(http_body),
                "canonical_message_utf8": http_canonical_msg.decode("utf-8"),
                "headers": http_headers,
            },
        },
    }


def main() -> None:
    vectors = build_vectors()
    OUTPUT_PATH.parent.mkdir(parents=True, exist_ok=True)
    OUTPUT_PATH.write_text(json.dumps(vectors, indent=2) + "\n", encoding="utf-8")
    print(f"Wrote {OUTPUT_PATH} ({OUTPUT_PATH.stat().st_size} bytes)")


if __name__ == "__main__":
    main()
