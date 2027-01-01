"""Cross-language KAT vector verification suite for shared/pqc-kat-vectors.json."""

from __future__ import annotations

import hashlib
import json
from pathlib import Path

import pytest
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

from pqc_vault import DecryptionError, PQCVault, VerificationError
from pqc_vault.core import DOMAIN_KEM, DOMAIN_SIG
from pqc_vault.ecosystem import (
    ALG_MODE_A,
    ALG_MODE_B,
    SERVER_SIG_ALG,
    b64url_decode,
    b64url_encode,
    build_http_signature_message,
    compute_sha256_hex,
    decode_recovery_key,
    decrypt_envelope_v2_mode_a,
    decrypt_envelope_v2_mode_b,
    derive_argon2id_master,
    derive_blind_id_key,
    derive_blinded_blob_id,
    derive_mode_b_record_key,
    derive_passphrase_kek,
    derive_recovery_kek,
    enc_keypair_from_seeds,
    encode_recovery_key,
    recovery_key_fingerprint,
    sign_keypair_from_seeds,
    verify_http_response,
)

KAT_PATH = Path(__file__).resolve().parents[4] / "shared" / "pqc-kat-vectors.json"


@pytest.fixture(scope="module")
def kat() -> dict:
    assert KAT_PATH.exists(), f"Missing KAT vector file: {KAT_PATH}"
    return json.loads(KAT_PATH.read_text(encoding="utf-8"))


def _load_keys(kat: dict):
    k = kat["keys"]
    enc_priv, enc_pub = enc_keypair_from_seeds(
        b64url_decode(k["user_enc"]["x25519_priv_b64u"]),
        b64url_decode(k["user_enc"]["ml_kem_1024_seed_b64u"]),
    )
    sign_priv, sign_pub = sign_keypair_from_seeds(
        b64url_decode(k["user_sign"]["ed25519_priv_b64u"]),
        b64url_decode(k["user_sign"]["ml_dsa_87_seed_b64u"]),
    )
    srv_priv, srv_pub = sign_keypair_from_seeds(
        b64url_decode(k["server_sign"]["ed25519_priv_b64u"]),
        b64url_decode(k["server_sign"]["ml_dsa_87_seed_b64u"]),
    )
    return enc_priv, enc_pub, sign_priv, sign_pub, srv_priv, srv_pub


def test_metadata_and_portable_seed_keypairs(kat: dict):
    assert kat["schema_version"] == 2
    assert kat["encoding"] == "base64url-no-padding"

    _, enc_pub, _, sign_pub, _, srv_pub = _load_keys(kat)
    k = kat["keys"]

    assert enc_pub.kid == k["user_enc"]["kid"]
    assert b64url_encode(enc_pub.x25519_public) == k["user_enc"]["x25519_pub_b64u"]
    assert b64url_encode(enc_pub.ml_kem_public) == k["user_enc"]["ml_kem_1024_pub_b64u"]
    assert len(enc_pub.ml_kem_public) == 1568

    assert sign_pub.kid == k["user_sign"]["kid"]
    assert b64url_encode(sign_pub.ed25519_public) == k["user_sign"]["ed25519_pub_b64u"]
    assert b64url_encode(sign_pub.ml_dsa_public) == k["user_sign"]["ml_dsa_87_pub_b64u"]
    assert len(sign_pub.ml_dsa_public) == 2592

    assert srv_pub.kid == k["server_sign"]["kid"]
    assert k["server_sign"]["alg"] == SERVER_SIG_ALG


def test_argon2id_master_and_passphrase_kek(kat: dict):
    a = kat["argon2id"]
    salt = b64url_decode(a["salt_b64u"])
    assert len(salt) == 32
    master = derive_argon2id_master(
        a["passphrase_utf8"],
        salt,
        memory_cost=a["memory_kib"],
        time_cost=a["time_cost"],
        parallelism=a["parallelism"],
        hash_len=a["hash_len"],
    )
    assert b64url_encode(master) == a["expected_master_b64u"]
    kek = derive_passphrase_kek(master, salt)
    assert b64url_encode(kek) == a["expected_passphrase_kek_b64u"]


def test_hkdf_domain_keys_recovery_key_wraps_and_blinded_ids(kat: dict):
    h = kat["hkdf_sha3_256"]
    dek_root = b64url_decode(kat["keys"]["dek_root_b64u"])
    epoch_key = b64url_decode(kat["keys"]["epoch_key_b64u"])
    passphrase_kek = b64url_decode(kat["argon2id"]["expected_passphrase_kek_b64u"])

    # Recovery key Crockford Base32 + Mod-37
    rec = h["recovery"]
    rec_raw = b64url_decode(rec["raw_b64u"])
    assert encode_recovery_key(rec_raw) == rec["formatted_53char"]
    assert decode_recovery_key(rec["formatted_53char"]) == rec_raw
    # Alias normalization (lowercase, spaces, I/L/O -> 1/1/0)
    assert len(rec["formatted_53char"].replace("-", "")) == 53
    assert recovery_key_fingerprint(rec_raw) == rec["fingerprint"]

    rec_kek = derive_recovery_kek(rec_raw, b64url_decode(rec["salt_b64u"]))
    assert b64url_encode(rec_kek) == rec["expected_recovery_kek_b64u"]

    # Key wraps
    kw = h["key_wraps"]
    unwrapped_dek_pw = AESGCM(passphrase_kek).decrypt(
        b64url_decode(kw["wrapped_dek_nonce_b64u"]),
        b64url_decode(kw["wrapped_dek_b64u"]),
        kw["wrapped_dek_aad_utf8"].encode("utf-8"),
    )
    assert unwrapped_dek_pw == dek_root

    unwrapped_dek_rec = AESGCM(rec_kek).decrypt(
        b64url_decode(kw["recovery_wrapped_dek_nonce_b64u"]),
        b64url_decode(kw["recovery_wrapped_dek_b64u"]),
        kw["recovery_wrapped_dek_aad_utf8"].encode("utf-8"),
    )
    assert unwrapped_dek_rec == dek_root

    unwrapped_kb = AESGCM(dek_root).decrypt(
        b64url_decode(kw["wrapped_key_bundle_nonce_b64u"]),
        b64url_decode(kw["wrapped_key_bundle_b64u"]),
        kw["wrapped_key_bundle_aad_utf8"].encode("utf-8"),
    )
    assert json.loads(unwrapped_kb.decode("utf-8")) == kw["wrapped_key_bundle_plaintext_json"]

    # Blinded Drive blob IDs
    bi = h["blind_id"]
    k_blind = derive_blind_id_key(dek_root)
    assert b64url_encode(k_blind) == bi["k_blind_b64u"]
    for sample in bi["samples"]:
        assert (
            derive_blinded_blob_id(k_blind, sample["prefix"], sample["record_id"])
            == sample["blob_id"]
        )

    # Module Mode B record keys
    for ns, expected_b64u in h["expected_mode_b_record_keys_b64u"].items():
        derived = derive_mode_b_record_key(epoch_key, dek_root, ns)
        assert b64url_encode(derived) == expected_b64u


def test_hybrid_kem_pqcv_v1_vectors(kat: dict, tmp_path: Path):
    enc_priv, enc_pub, _, sign_pub, _, _ = _load_keys(kat)
    v = kat["hybrid_kem_pqcv_v1"]

    # Message mode + combiner intermediates
    m = v["message_mode"]
    eph_pk = b64url_decode(m["eph_x25519_pub_b64u"])
    ml_kem_ct = b64url_decode(m["ml_kem_1024_ct_b64u"])
    expected_info = (
        DOMAIN_KEM
        + eph_pk
        + enc_pub.x25519_public
        + hashlib.sha3_256(ml_kem_ct).digest()
        + hashlib.sha3_256(enc_pub.ml_kem_public).digest()
    )
    assert expected_info == b64url_decode(m["combiner_info_b64u"])
    sym_key = PQCVault._derive_hybrid_key(
        ss_pqc=b64url_decode(m["ss_ml_kem_1024_b64u"]),
        ss_classic=b64url_decode(m["ss_x25519_b64u"]),
        salt=b64url_decode(m["salt_b64u"]),
        eph_x25519_pk=eph_pk,
        recipient_x25519_pk=enc_pub.x25519_public,
        ml_kem_ct=ml_kem_ct,
        recipient_ml_kem_pk=enc_pub.ml_kem_public,
    )
    assert b64url_encode(sym_key) == m["sym_key_b64u"]

    env_bytes = b64url_decode(m["envelope_b64u"])
    pt = PQCVault.decrypt(env_bytes, enc_priv, aad=m["aad_utf8"].encode("utf-8"))
    assert pt.decode("utf-8") == m["plaintext_utf8"]
    with pytest.raises(DecryptionError):
        PQCVault.decrypt(env_bytes, enc_priv, aad=b"wrong-aad")

    # Sealed mode
    s = v["sealed_mode"]
    sealed_bytes = b64url_decode(s["envelope_b64u"])
    opened = PQCVault.open_sealed(
        sealed_bytes, enc_priv, sign_pub, aad=s["aad_utf8"].encode("utf-8")
    )
    assert opened.decode("utf-8") == s["plaintext_utf8"]
    with pytest.raises(VerificationError):
        _, other_pub = PQCVault.generate_signing_keypair()
        PQCVault.open_sealed(
            sealed_bytes, enc_priv, other_pub, aad=s["aad_utf8"].encode("utf-8")
        )

    # Streaming file mode
    sf = v["stream_file_mode"]
    archive_bytes = b64url_decode(sf["archive_b64u"])
    assert compute_sha256_hex(archive_bytes) == sf["archive_sha256"]
    enc_file = tmp_path / "kat.pqc"
    dec_file = tmp_path / "kat.bin"
    enc_file.write_bytes(archive_bytes)
    PQCVault.decrypt_file(enc_file, dec_file, enc_priv)
    restored = dec_file.read_bytes()
    assert restored == b64url_decode(sf["plaintext_b64u"])
    assert compute_sha256_hex(restored) == sf["plaintext_sha256"]


def test_encrypted_envelope_v2_mode_a_and_mode_b(kat: dict):
    enc_priv, _, _, _, _, _ = _load_keys(kat)
    dek_root = b64url_decode(kat["keys"]["dek_root_b64u"])

    # Mode A (wrapped EpochKey)
    ma = kat["encrypted_envelope_v2_mode_a"]
    assert ma["alg"] == ALG_MODE_A
    assert ma["envelope"]["v"] == 2
    assert "=" not in ma["envelope"]["kemCiphertext"]
    assert len(b64url_decode(ma["envelope"]["kemCiphertext"])) == 32 + 32 + 1568
    wire_a = ma["wire_json_utf8"].encode("utf-8")
    assert compute_sha256_hex(wire_a) == ma["wire_sha256"]
    assert ma["wire_sha256"] != ma["envelope"]["ciphertextSha256"]

    epoch_key = decrypt_envelope_v2_mode_a(ma["envelope"], enc_priv)
    assert b64url_encode(epoch_key) == ma["plaintext_epoch_key_b64u"]

    # Mode B (canonical MEMOIR v2 record)
    mb = kat["encrypted_envelope_v2_mode_b"]
    assert mb["alg"] == ALG_MODE_B
    assert "kemCiphertext" not in mb["envelope"]
    wire_b = mb["wire_json_utf8"].encode("utf-8")
    assert compute_sha256_hex(wire_b) == mb["wire_sha256"]
    assert mb["wire_sha256"] != mb["envelope"]["ciphertextSha256"]

    rec_key = derive_mode_b_record_key(epoch_key, dek_root, "memoir")
    assert b64url_encode(rec_key) == mb["record_key_b64u"]

    plaintext_b = decrypt_envelope_v2_mode_b(mb["envelope"], epoch_key, dek_root)
    assert json.loads(plaintext_b.decode("utf-8")) == mb["plaintext_json"]

    # Wrong AAD/id must fail
    tampered_env = dict(mb["envelope"], id="mem_tampered")
    with pytest.raises(DecryptionError):
        decrypt_envelope_v2_mode_b(tampered_env, epoch_key, dek_root)


def test_hybrid_signature_and_http_response_vectors(kat: dict):
    _, _, _, sign_pub, _, srv_pub = _load_keys(kat)
    sig_kat = kat["hybrid_signature"]

    gen = sig_kat["general"]
    msg = gen["message_utf8"].encode("utf-8")
    assert b64url_encode(DOMAIN_SIG + hashlib.sha3_512(msg).digest()) == gen["digest_b64u"]
    sig_bytes = b64url_decode(gen["signature_b64u"])
    assert len(sig_bytes) == gen["signature_byte_len"] == 4700
    assert PQCVault.verify(msg, sig_bytes, sign_pub) is True
    assert PQCVault.verify(msg + b"!", sig_bytes, sign_pub) is False

    http = sig_kat["http_server_response"]
    body = http["body_utf8"].encode("utf-8")
    assert compute_sha256_hex(body) == http["body_sha256"]
    canonical = build_http_signature_message(
        http["method"],
        http["path_with_query"],
        http["headers"]["X-Server-Timestamp"],
        body,
    )
    assert canonical.decode("utf-8") == http["canonical_message_utf8"]
    assert http["headers"]["X-Server-Alg"] == SERVER_SIG_ALG
    assert (
        verify_http_response(
            http["method"],
            http["path_with_query"],
            http["headers"]["X-Server-Timestamp"],
            body,
            http["headers"]["X-Server-Signature"],
            srv_pub,
        )
        is True
    )
    assert (
        verify_http_response(
            http["method"],
            http["path_with_query"],
            http["headers"]["X-Server-Timestamp"],
            body + b" ",
            http["headers"]["X-Server-Signature"],
            srv_pub,
        )
        is False
    )
