"""
Ecosystem v2 Hybrid Post-Quantum helpers implementing ECOSYSTEM_PQC_SPEC.md.

Provides canonical Base64URL (no-padding), Argon2id master KDF, Crockford Base32
Mod-37 recovery keys, HKDF-SHA3-256 domain separation, blinded Drive blob IDs,
EncryptedEnvelope v2 (Mode A & Mode B), and HTTP server hybrid signatures.
"""

from __future__ import annotations

import base64
import hashlib
import json
import os
import struct
from typing import Any, Dict, Tuple

from argon2.low_level import Type as Argon2Type, hash_secret_raw
from cryptography.exceptions import InvalidTag
from cryptography.hazmat.primitives import hashes, hmac, serialization
from cryptography.hazmat.primitives.asymmetric import mldsa, mlkem
from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey
from cryptography.hazmat.primitives.asymmetric.x25519 import (
    X25519PrivateKey,
    X25519PublicKey,
)
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from cryptography.hazmat.primitives.kdf.hkdf import HKDF

from .core import DOMAIN_KEM, PQCVault, _ml_kem_decap, _ml_kem_encap
from .exceptions import DecryptionError, KeyFormatError
from .keys import (
    HybridEncPrivateKey,
    HybridEncPublicKey,
    HybridSignPrivateKey,
    HybridSignPublicKey,
)

# --- Ecosystem v2 Constants ---
SPEC_VERSION = "2.0.0"

ALG_MODE_A = "ML-KEM-1024+X25519+AES-256-GCM"
ALG_MODE_B = "PQC-EPOCH-AES-256-GCM"
SERVER_SIG_ALG = "HYBRID-MLDSA87-ED25519"

ARGON2ID_MEMORY_KIB = 65536
ARGON2ID_TIME_COST = 3
ARGON2ID_PARALLELISM = 1
ARGON2ID_HASH_LEN = 32
ARGON2ID_SALT_LEN = 32

ECOSYSTEM_HKDF_SALT_V2 = b"jklqw-zero-knowledge-ecosystem-v2"
INFO_PASSPHRASE_KEK = b"jklqw:zk:v2:passphrase-kek"
INFO_RECOVERY_KEK = b"jklqw:zk:v2:recovery-kek"
INFO_BLIND_ID_V2 = b"ecosystem:drive:blind-id:v2"

MODULE_DOMAIN_INFO: Dict[str, str] = {
    "verifier": "ecosystem:vault:verifier:v2",
    "manifest": "ecosystem:drive:sync:v2",
    "calendar": "ecosystem:calendar:data:v2",
    "memoir": "ecosystem:memoir:bridge:v2",
    "syncboard": "ecosystem:syncboard:data:v2",
    "gallery": "ecosystem:gallery:data:v2",
    "gallery_chunk": "ecosystem:gallery:data:v2",
    "contacts": "ecosystem:contacts:data:v2",
    "sms": "ecosystem:sms:data:v2",
    "calls": "ecosystem:calls:data:v2",
    "bookmarks": "ecosystem:bookmarks:data:v2",
    "aichat": "ecosystem:ai-chat:data:v2",
}

CROCKFORD_ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
MOD37_ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ*~$=U"


# =============================================================================
# Encoding & Hashing
# =============================================================================
def b64url_encode(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode("ascii")


def b64url_decode(value: str) -> bytes:
    if not value or "=" in value:
        raise ValueError("Base64URL value must be non-empty and unpadded.")
    if any(ch.isspace() for ch in value):
        raise ValueError("Base64URL value must not contain whitespace.")
    pad = "=" * ((4 - (len(value) % 4)) % 4)
    return base64.urlsafe_b64decode((value + pad).encode("ascii"))


def compute_sha256_hex(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def canonical_json_bytes(obj: Any) -> bytes:
    return json.dumps(obj, separators=(",", ":"), ensure_ascii=False).encode("utf-8")


# =============================================================================
# KDF & Domain Separation
# =============================================================================
def derive_argon2id_master(
    passphrase: str,
    salt: bytes,
    *,
    memory_cost: int = ARGON2ID_MEMORY_KIB,
    time_cost: int = ARGON2ID_TIME_COST,
    parallelism: int = ARGON2ID_PARALLELISM,
    hash_len: int = ARGON2ID_HASH_LEN,
) -> bytes:
    if len(salt) != ARGON2ID_SALT_LEN:
        raise ValueError(f"Argon2id salt must be {ARGON2ID_SALT_LEN} bytes.")
    return hash_secret_raw(
        secret=passphrase.encode("utf-8"),
        salt=salt,
        time_cost=time_cost,
        memory_cost=memory_cost,
        parallelism=parallelism,
        hash_len=hash_len,
        type=Argon2Type.ID,
    )


def hkdf_sha3_256(ikm: bytes, salt: bytes, info: bytes, length: int = 32) -> bytes:
    return HKDF(
        algorithm=hashes.SHA3_256(),
        length=length,
        salt=salt,
        info=info,
    ).derive(ikm)


def hmac_sha3_256(key: bytes, data: bytes) -> bytes:
    h = hmac.HMAC(key, hashes.SHA3_256())
    h.update(data)
    return h.finalize()


def derive_passphrase_kek(passphrase_master: bytes, kdf_salt: bytes) -> bytes:
    return hkdf_sha3_256(passphrase_master, kdf_salt, INFO_PASSPHRASE_KEK, 32)


def derive_recovery_kek(recovery_raw: bytes, recovery_salt: bytes) -> bytes:
    return hkdf_sha3_256(recovery_raw, recovery_salt, INFO_RECOVERY_KEK, 32)


def derive_blind_id_key(dek_root: bytes) -> bytes:
    return hkdf_sha3_256(dek_root, ECOSYSTEM_HKDF_SALT_V2, INFO_BLIND_ID_V2, 32)


def derive_mode_b_record_key(
    epoch_key: bytes, dek_root: bytes, namespace: str
) -> bytes:
    if namespace not in MODULE_DOMAIN_INFO:
        raise ValueError(f"Unknown namespace: {namespace}")
    info = MODULE_DOMAIN_INFO[namespace].encode("utf-8")
    return hkdf_sha3_256(epoch_key + dek_root, ECOSYSTEM_HKDF_SALT_V2, info, 32)


def derive_blinded_blob_id(blind_id_key: bytes, prefix: str, record_id: str) -> str:
    mac = hmac_sha3_256(blind_id_key, f"record:{record_id}".encode("utf-8"))
    return f"{prefix}/rec_{mac.hex()[:32]}.enc"


# =============================================================================
# Recovery Key (53-char Crockford Base32 + Mod-37 Checksum)
# =============================================================================
def encode_recovery_key(raw_bytes: bytes) -> str:
    if len(raw_bytes) != 32:
        raise ValueError("Recovery key entropy must be exactly 32 bytes.")
    bits = 0
    bit_count = 0
    chars: list[str] = []
    for byte in raw_bytes:
        bits = (bits << 8) | byte
        bit_count += 8
        while bit_count >= 5:
            bit_count -= 5
            idx = (bits >> bit_count) & 0x1F
            chars.append(CROCKFORD_ALPHABET[idx])
    if bit_count > 0:
        idx = (bits << (5 - bit_count)) & 0x1F
        chars.append(CROCKFORD_ALPHABET[idx])
    assert len(chars) == 52

    acc = 0
    for ch in chars:
        acc = (acc * 32 + CROCKFORD_ALPHABET.index(ch)) % 37
    chars.append(MOD37_ALPHABET[acc])

    flat = "".join(chars)
    return "-".join(flat[i : i + 4] for i in range(0, len(flat), 4))


def decode_recovery_key(formatted: str) -> bytes:
    normalized = (
        formatted.replace("-", "")
        .replace(" ", "")
        .upper()
        .replace("I", "1")
        .replace("L", "1")
        .replace("O", "0")
    )
    if len(normalized) != 53:
        raise KeyFormatError("Recovery key must contain 53 characters.")
    payload_chars, check_char = normalized[:52], normalized[52]
    acc = 0
    bits = 0
    bit_count = 0
    out = bytearray()
    for ch in payload_chars:
        if ch not in CROCKFORD_ALPHABET:
            raise KeyFormatError(f"Invalid Crockford Base32 character: {ch}")
        idx = CROCKFORD_ALPHABET.index(ch)
        acc = (acc * 32 + idx) % 37
        bits = (bits << 5) | idx
        bit_count += 5
        while bit_count >= 8:
            bit_count -= 8
            out.append((bits >> bit_count) & 0xFF)
    if MOD37_ALPHABET[acc] != check_char:
        raise KeyFormatError("Recovery key checksum mismatch.")
    return bytes(out)


def recovery_key_fingerprint(raw_bytes: bytes) -> str:
    return b64url_encode(hashlib.sha256(raw_bytes).digest())[:12]


# =============================================================================
# Seed-based Keypair Construction (Portable FIPS 203/204 seeds)
# =============================================================================
def enc_keypair_from_seeds(
    x25519_priv_32: bytes, ml_kem_seed_64: bytes
) -> Tuple[HybridEncPrivateKey, HybridEncPublicKey]:
    x_priv = X25519PrivateKey.from_private_bytes(x25519_priv_32)
    x_pub = x_priv.public_key().public_bytes(
        encoding=serialization.Encoding.Raw,
        format=serialization.PublicFormat.Raw,
    )
    pq_priv = mlkem.MLKEM1024PrivateKey.from_seed_bytes(ml_kem_seed_64)
    pq_pub = pq_priv.public_key().public_bytes_raw()
    priv = HybridEncPrivateKey(
        x25519_private=x25519_priv_32,
        x25519_public=x_pub,
        ml_kem_private=ml_kem_seed_64,
        ml_kem_public=pq_pub,
    )
    return priv, priv.public_key


def sign_keypair_from_seeds(
    ed25519_priv_32: bytes, ml_dsa_seed_32: bytes
) -> Tuple[HybridSignPrivateKey, HybridSignPublicKey]:
    ed_priv = Ed25519PrivateKey.from_private_bytes(ed25519_priv_32)
    ed_pub = ed_priv.public_key().public_bytes(
        encoding=serialization.Encoding.Raw,
        format=serialization.PublicFormat.Raw,
    )
    pq_priv = mldsa.MLDSA87PrivateKey.from_seed_bytes(ml_dsa_seed_32)
    pq_pub = pq_priv.public_key().public_bytes_raw()
    priv = HybridSignPrivateKey(
        ed25519_private=ed25519_priv_32,
        ed25519_public=ed_pub,
        ml_dsa_private=ml_dsa_seed_32,
        ml_dsa_public=pq_pub,
    )
    return priv, priv.public_key


# =============================================================================
# EncryptedEnvelope v2 (Mode A & Mode B)
# =============================================================================
def build_envelope_v2_aad(
    namespace: str, record_id: str, alg: str, key_id: str
) -> bytes:
    return f"v2|{namespace}|{record_id}|{alg}|{key_id}".encode("utf-8")


def encrypt_envelope_v2_mode_a(
    namespace: str,
    record_id: str,
    plaintext: bytes,
    recipient_pub: HybridEncPublicKey,
    updated_at: str,
    *,
    salt: bytes | None = None,
    eph_x25519_priv: bytes | None = None,
    iv: bytes | None = None,
) -> Dict[str, Any]:
    salt_b = salt if salt is not None else os.urandom(32)
    iv_b = iv if iv is not None else os.urandom(12)

    eph_priv = (
        X25519PrivateKey.from_private_bytes(eph_x25519_priv)
        if eph_x25519_priv is not None
        else X25519PrivateKey.generate()
    )
    eph_pub = eph_priv.public_key().public_bytes(
        encoding=serialization.Encoding.Raw,
        format=serialization.PublicFormat.Raw,
    )
    ss_classic = eph_priv.exchange(
        X25519PublicKey.from_public_bytes(recipient_pub.x25519_public)
    )
    ml_kem_ct, ss_pqc = _ml_kem_encap(recipient_pub.ml_kem_public)
    sym_key = PQCVault._derive_hybrid_key(
        ss_pqc=ss_pqc,
        ss_classic=ss_classic,
        salt=salt_b,
        eph_x25519_pk=eph_pub,
        recipient_x25519_pk=recipient_pub.x25519_public,
        ml_kem_ct=ml_kem_ct,
        recipient_ml_kem_pk=recipient_pub.ml_kem_public,
    )

    kem_ct_raw = salt_b + eph_pub + ml_kem_ct
    aad = build_envelope_v2_aad(namespace, record_id, ALG_MODE_A, recipient_pub.kid)
    ct_tag = AESGCM(sym_key).encrypt(iv_b, plaintext, aad)

    return {
        "v": 2,
        "id": record_id,
        "namespace": namespace,
        "dataType": namespace,
        "alg": ALG_MODE_A,
        "keyId": recipient_pub.kid,
        "kemCiphertext": b64url_encode(kem_ct_raw),
        "iv": b64url_encode(iv_b),
        "ciphertext": b64url_encode(ct_tag),
        "ciphertextSha256": compute_sha256_hex(ct_tag),
        "updatedAt": updated_at,
    }


def decrypt_envelope_v2_mode_a(
    envelope: Dict[str, Any], recipient_priv: HybridEncPrivateKey
) -> bytes:
    if envelope.get("v") != 2 or envelope.get("alg") != ALG_MODE_A:
        raise DecryptionError("Envelope is not EncryptedEnvelope v2 Mode A.")
    kem_ct_raw = b64url_decode(envelope["kemCiphertext"])
    if len(kem_ct_raw) < 64:
        raise DecryptionError("Invalid kemCiphertext length.")
    salt = kem_ct_raw[:32]
    eph_pub = kem_ct_raw[32:64]
    ml_kem_ct = kem_ct_raw[64:]
    iv = b64url_decode(envelope["iv"])
    ct_tag = b64url_decode(envelope["ciphertext"])
    if compute_sha256_hex(ct_tag) != envelope.get("ciphertextSha256"):
        raise DecryptionError("Envelope ciphertextSha256 mismatch.")

    x_priv = X25519PrivateKey.from_private_bytes(recipient_priv.x25519_private)
    ss_classic = x_priv.exchange(X25519PublicKey.from_public_bytes(eph_pub))
    ss_pqc = _ml_kem_decap(recipient_priv.ml_kem_private, ml_kem_ct)
    sym_key = PQCVault._derive_hybrid_key(
        ss_pqc=ss_pqc,
        ss_classic=ss_classic,
        salt=salt,
        eph_x25519_pk=eph_pub,
        recipient_x25519_pk=recipient_priv.x25519_public,
        ml_kem_ct=ml_kem_ct,
        recipient_ml_kem_pk=recipient_priv.ml_kem_public,
    )
    aad = build_envelope_v2_aad(
        envelope["namespace"], envelope["id"], ALG_MODE_A, envelope["keyId"]
    )
    try:
        return AESGCM(sym_key).decrypt(iv, ct_tag, aad)
    except InvalidTag as exc:
        raise DecryptionError("Mode A AES-GCM authentication failed.") from exc


def encrypt_envelope_v2_mode_b(
    namespace: str,
    record_id: str,
    plaintext: bytes,
    epoch_id: str,
    epoch_key: bytes,
    dek_root: bytes,
    updated_at: str,
    *,
    iv: bytes | None = None,
) -> Dict[str, Any]:
    iv_b = iv if iv is not None else os.urandom(12)
    record_key = derive_mode_b_record_key(epoch_key, dek_root, namespace)
    aad = build_envelope_v2_aad(namespace, record_id, ALG_MODE_B, epoch_id)
    ct_tag = AESGCM(record_key).encrypt(iv_b, plaintext, aad)
    return {
        "v": 2,
        "id": record_id,
        "namespace": namespace,
        "dataType": namespace,
        "alg": ALG_MODE_B,
        "keyId": epoch_id,
        "iv": b64url_encode(iv_b),
        "ciphertext": b64url_encode(ct_tag),
        "ciphertextSha256": compute_sha256_hex(ct_tag),
        "updatedAt": updated_at,
    }


def decrypt_envelope_v2_mode_b(
    envelope: Dict[str, Any], epoch_key: bytes, dek_root: bytes
) -> bytes:
    if envelope.get("v") != 2 or envelope.get("alg") != ALG_MODE_B:
        raise DecryptionError("Envelope is not EncryptedEnvelope v2 Mode B.")
    iv = b64url_decode(envelope["iv"])
    ct_tag = b64url_decode(envelope["ciphertext"])
    if compute_sha256_hex(ct_tag) != envelope.get("ciphertextSha256"):
        raise DecryptionError("Envelope ciphertextSha256 mismatch.")
    record_key = derive_mode_b_record_key(epoch_key, dek_root, envelope["namespace"])
    aad = build_envelope_v2_aad(
        envelope["namespace"], envelope["id"], ALG_MODE_B, envelope["keyId"]
    )
    try:
        return AESGCM(record_key).decrypt(iv, ct_tag, aad)
    except InvalidTag as exc:
        raise DecryptionError("Mode B AES-GCM authentication failed.") from exc


# =============================================================================
# HTTP Server Response Hybrid Signature Contract
# =============================================================================
def build_http_signature_message(
    method: str, path_with_query: str, timestamp: str, body: bytes
) -> bytes:
    body_sha256 = compute_sha256_hex(body)
    return f"{method.upper()}|{path_with_query}|{timestamp}|{body_sha256}".encode(
        "utf-8"
    )


def sign_http_response(
    method: str,
    path_with_query: str,
    timestamp: str,
    body: bytes,
    signing_priv: HybridSignPrivateKey,
) -> Dict[str, str]:
    msg = build_http_signature_message(method, path_with_query, timestamp, body)
    sig = PQCVault.sign(msg, signing_priv)
    return {
        "X-Server-Alg": SERVER_SIG_ALG,
        "X-Server-Timestamp": timestamp,
        "X-Server-Signature": b64url_encode(sig),
    }


def verify_http_response(
    method: str,
    path_with_query: str,
    timestamp: str,
    body: bytes,
    signature_b64url: str,
    signing_pub: HybridSignPublicKey,
) -> bool:
    try:
        sig = b64url_decode(signature_b64url)
    except ValueError:
        return False
    msg = build_http_signature_message(method, path_with_query, timestamp, body)
    return PQCVault.verify(msg, sig, signing_pub)
