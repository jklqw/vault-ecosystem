"""Hybrid PQC HTTP response signer (HYBRID-MLDSA87-ED25519) per ECOSYSTEM_PQC_SPEC.md."""

from __future__ import annotations

import base64
import hashlib
import json
import logging
import struct
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric import mldsa
from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey

from app.core.config import settings

logger = logging.getLogger(__name__)

SERVER_SIG_ALG = "HYBRID-MLDSA87-ED25519"
MAGIC_BYTES = b"PQCV"
PROTOCOL_VERSION = 1
DOMAIN_SIG = b"PQC-VAULT-v1-HYBRID-SIG"


def b64url_encode(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode("ascii")


def b64url_decode(value: str) -> bytes:
    if not value or "=" in value:
        raise ValueError("Base64URL value must be non-empty and unpadded.")
    pad = "=" * ((4 - (len(value) % 4)) % 4)
    return base64.urlsafe_b64decode((value + pad).encode("ascii"))


def _compute_sig_kid(ed_pub: bytes, pq_pub: bytes) -> str:
    h = hashlib.sha3_256()
    h.update(b"sig:")
    h.update(len(ed_pub).to_bytes(4, "big"))
    h.update(ed_pub)
    h.update(len(pq_pub).to_bytes(4, "big"))
    h.update(pq_pub)
    return h.hexdigest()[:16]


class HybridServerSigner:
    """Signs HTTP responses with Ed25519 + ML-DSA-87 using PQCV v1 wire format."""

    def __init__(self, ed25519_priv: Ed25519PrivateKey, ml_dsa_priv: mldsa.MLDSA87PrivateKey) -> None:
        self._ed_priv = ed25519_priv
        self._pq_priv = ml_dsa_priv
        self.ed25519_public = ed25519_priv.public_key().public_bytes(
            encoding=serialization.Encoding.Raw,
            format=serialization.PublicFormat.Raw,
        )
        self.ml_dsa_public = ml_dsa_priv.public_key().public_bytes_raw()
        self.kid = _compute_sig_kid(self.ed25519_public, self.ml_dsa_public)

    @classmethod
    def from_seeds(cls, ed25519_priv_raw: bytes, ml_dsa_seed_raw: bytes) -> HybridServerSigner:
        ed_priv = Ed25519PrivateKey.from_private_bytes(ed25519_priv_raw)
        pq_priv = mldsa.MLDSA87PrivateKey.from_seed_bytes(ml_dsa_seed_raw)
        return cls(ed_priv, pq_priv)

    @classmethod
    def generate(cls) -> HybridServerSigner:
        ed_priv = Ed25519PrivateKey.generate()
        pq_priv = mldsa.MLDSA87PrivateKey.generate()
        return cls(ed_priv, pq_priv)

    def public_key_payload(self) -> dict[str, Any]:
        return {
            "alg": SERVER_SIG_ALG,
            "kid": self.kid,
            "ed25519PublicKey": b64url_encode(self.ed25519_public),
            "mlDsa87PublicKey": b64url_encode(self.ml_dsa_public),
        }

    def build_canonical_message(
        self, method: str, path_with_query: str, timestamp: str, body: bytes
    ) -> bytes:
        body_sha256 = hashlib.sha256(body).hexdigest()
        return f"{method.upper()}|{path_with_query}|{timestamp}|{body_sha256}".encode("utf-8")

    def sign_bytes(self, message: bytes) -> bytes:
        digest = DOMAIN_SIG + hashlib.sha3_512(message).digest()
        sig_ed = self._ed_priv.sign(digest)
        sig_pq = self._pq_priv.sign(digest)
        return (
            MAGIC_BYTES
            + struct.pack(">BHH", PROTOCOL_VERSION, len(sig_ed), len(sig_pq))
            + sig_ed
            + sig_pq
        )

    def sign_response_headers(
        self, method: str, path_with_query: str, body: bytes, timestamp: str | None = None
    ) -> dict[str, str]:
        ts = timestamp or datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
        msg = self.build_canonical_message(method, path_with_query, ts, body)
        sig = self.sign_bytes(msg)
        return {
            "X-Server-Alg": SERVER_SIG_ALG,
            "X-Server-Timestamp": ts,
            "X-Server-Signature": b64url_encode(sig),
        }


_signer_instance: HybridServerSigner | None = None


def _load_or_create_signer() -> HybridServerSigner:
    ed_b64u = settings.DRIVE_SERVER_SIGN_ED25519_PRIV_B64U.strip()
    pq_b64u = settings.DRIVE_SERVER_SIGN_MLDSA87_SEED_B64U.strip()
    if ed_b64u and pq_b64u:
        return HybridServerSigner.from_seeds(b64url_decode(ed_b64u), b64url_decode(pq_b64u))

    key_path: Path | None = settings.DRIVE_SERVER_SIGN_KEY_PATH
    if key_path is not None and key_path.is_file():
        data = json.loads(key_path.read_text(encoding="utf-8"))
        return HybridServerSigner.from_seeds(
            b64url_decode(data["ed25519PrivB64u"]),
            b64url_decode(data["mlDsa87SeedB64u"]),
        )

    if settings.ENVIRONMENT == "production":
        logger.warning(
            "DRIVE_SERVER_SIGN_* env vars not configured in production; generating ephemeral signing key"
        )
    signer = HybridServerSigner.generate()
    if key_path is not None:
        key_path.parent.mkdir(parents=True, exist_ok=True, mode=0o700)
        key_path.write_text(
            json.dumps(
                {
                    "ed25519PrivB64u": b64url_encode(
                        signer._ed_priv.private_bytes(
                            encoding=serialization.Encoding.Raw,
                            format=serialization.PrivateFormat.Raw,
                            encryption_algorithm=serialization.NoEncryption(),
                        )
                    ),
                    "mlDsa87SeedB64u": b64url_encode(signer._pq_priv.private_bytes_raw()),
                },
                indent=2,
            ),
            encoding="utf-8",
        )
    return signer


def get_server_signer() -> HybridServerSigner:
    global _signer_instance
    if _signer_instance is None:
        _signer_instance = _load_or_create_signer()
    return _signer_instance


def set_server_signer_for_tests(signer: HybridServerSigner | None) -> None:
    global _signer_instance
    _signer_instance = signer
