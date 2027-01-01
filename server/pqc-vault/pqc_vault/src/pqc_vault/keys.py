"""Strongly-typed key containers with JSON serialization and Key ID (kid) support."""

from __future__ import annotations

import base64
import hashlib
import json
from dataclasses import dataclass

from .exceptions import KeyFormatError

PROTOCOL_VERSION = 1
KEM_ALG = "ML-KEM-1024"
SIG_ALG = "ML-DSA-87"


def _compute_kid(prefix: str, *parts: bytes) -> str:
    """Compute a deterministic 16-char hex Key ID (fingerprint) using SHA3-256."""
    h = hashlib.sha3_256()
    h.update(prefix.encode("ascii"))
    for p in parts:
        h.update(len(p).to_bytes(4, "big"))
        h.update(p)
    return h.hexdigest()[:16]


@dataclass(frozen=True)
class HybridEncPublicKey:
    """Hybrid public key for encryption (X25519 + ML-KEM-1024)."""

    x25519_public: bytes
    ml_kem_public: bytes

    @property
    def kid(self) -> str:
        """Deterministic key identifier (fingerprint)."""
        return _compute_kid("enc:", self.x25519_public, self.ml_kem_public)

    def to_dict(self) -> dict:
        return {
            "type": "PQC_VAULT_ENC_PUBLIC_KEY",
            "version": PROTOCOL_VERSION,
            "kem_alg": KEM_ALG,
            "kid": self.kid,
            "x25519": base64.b64encode(self.x25519_public).decode("ascii"),
            "ml_kem": base64.b64encode(self.ml_kem_public).decode("ascii"),
        }

    def to_json(self) -> str:
        return json.dumps(self.to_dict(), indent=2)

    @classmethod
    def from_dict(cls, obj: dict) -> HybridEncPublicKey:
        try:
            if obj.get("type") != "PQC_VAULT_ENC_PUBLIC_KEY":
                raise KeyFormatError("Invalid encryption public key type.")
            if obj.get("version") != PROTOCOL_VERSION:
                raise KeyFormatError(f"Unsupported key version: {obj.get('version')}")
            return cls(
                x25519_public=base64.b64decode(obj["x25519"]),
                ml_kem_public=base64.b64decode(obj["ml_kem"]),
            )
        except KeyFormatError:
            raise
        except Exception as exc:
            raise KeyFormatError(f"Failed to parse encryption public key: {exc}") from exc

    @classmethod
    def from_json(cls, data: str) -> HybridEncPublicKey:
        try:
            return cls.from_dict(json.loads(data))
        except KeyFormatError:
            raise
        except Exception as exc:
            raise KeyFormatError(f"Invalid JSON for encryption public key: {exc}") from exc


@dataclass(frozen=True)
class HybridEncPrivateKey:
    """Hybrid private key for decryption (X25519 + ML-KEM-1024)."""

    x25519_private: bytes
    x25519_public: bytes
    ml_kem_private: bytes
    ml_kem_public: bytes

    @property
    def public_key(self) -> HybridEncPublicKey:
        return HybridEncPublicKey(
            x25519_public=self.x25519_public,
            ml_kem_public=self.ml_kem_public,
        )

    @property
    def kid(self) -> str:
        return self.public_key.kid

    def to_dict_unencrypted(self) -> dict:
        """Serialize private key without encryption (use only in trusted memory/TLS)."""
        return {
            "type": "PQC_VAULT_ENC_PRIVATE_KEY_RAW",
            "version": PROTOCOL_VERSION,
            "kem_alg": KEM_ALG,
            "kid": self.kid,
            "x25519_private": base64.b64encode(self.x25519_private).decode("ascii"),
            "x25519_public": base64.b64encode(self.x25519_public).decode("ascii"),
            "ml_kem_private": base64.b64encode(self.ml_kem_private).decode("ascii"),
            "ml_kem_public": base64.b64encode(self.ml_kem_public).decode("ascii"),
        }

    @classmethod
    def from_dict_unencrypted(cls, obj: dict) -> HybridEncPrivateKey:
        try:
            if obj.get("type") != "PQC_VAULT_ENC_PRIVATE_KEY_RAW":
                raise KeyFormatError("Invalid raw encryption private key type.")
            return cls(
                x25519_private=base64.b64decode(obj["x25519_private"]),
                x25519_public=base64.b64decode(obj["x25519_public"]),
                ml_kem_private=base64.b64decode(obj["ml_kem_private"]),
                ml_kem_public=base64.b64decode(obj["ml_kem_public"]),
            )
        except KeyFormatError:
            raise
        except Exception as exc:
            raise KeyFormatError(f"Failed to parse raw encryption private key: {exc}") from exc


@dataclass(frozen=True)
class HybridSignPublicKey:
    """Hybrid public key for signature verification (Ed25519 + ML-DSA-87)."""

    ed25519_public: bytes
    ml_dsa_public: bytes

    @property
    def kid(self) -> str:
        return _compute_kid("sig:", self.ed25519_public, self.ml_dsa_public)

    def to_dict(self) -> dict:
        return {
            "type": "PQC_VAULT_SIGN_PUBLIC_KEY",
            "version": PROTOCOL_VERSION,
            "sig_alg": SIG_ALG,
            "kid": self.kid,
            "ed25519": base64.b64encode(self.ed25519_public).decode("ascii"),
            "ml_dsa": base64.b64encode(self.ml_dsa_public).decode("ascii"),
        }

    def to_json(self) -> str:
        return json.dumps(self.to_dict(), indent=2)

    @classmethod
    def from_dict(cls, obj: dict) -> HybridSignPublicKey:
        try:
            if obj.get("type") != "PQC_VAULT_SIGN_PUBLIC_KEY":
                raise KeyFormatError("Invalid signing public key type.")
            if obj.get("version") != PROTOCOL_VERSION:
                raise KeyFormatError(f"Unsupported key version: {obj.get('version')}")
            return cls(
                ed25519_public=base64.b64decode(obj["ed25519"]),
                ml_dsa_public=base64.b64decode(obj["ml_dsa"]),
            )
        except KeyFormatError:
            raise
        except Exception as exc:
            raise KeyFormatError(f"Failed to parse signing public key: {exc}") from exc

    @classmethod
    def from_json(cls, data: str) -> HybridSignPublicKey:
        try:
            return cls.from_dict(json.loads(data))
        except KeyFormatError:
            raise
        except Exception as exc:
            raise KeyFormatError(f"Invalid JSON for signing public key: {exc}") from exc


@dataclass(frozen=True)
class HybridSignPrivateKey:
    """Hybrid private key for signing (Ed25519 + ML-DSA-87)."""

    ed25519_private: bytes
    ed25519_public: bytes
    ml_dsa_private: bytes
    ml_dsa_public: bytes

    @property
    def public_key(self) -> HybridSignPublicKey:
        return HybridSignPublicKey(
            ed25519_public=self.ed25519_public,
            ml_dsa_public=self.ml_dsa_public,
        )

    @property
    def kid(self) -> str:
        return self.public_key.kid

    def to_dict_unencrypted(self) -> dict:
        return {
            "type": "PQC_VAULT_SIGN_PRIVATE_KEY_RAW",
            "version": PROTOCOL_VERSION,
            "sig_alg": SIG_ALG,
            "kid": self.kid,
            "ed25519_private": base64.b64encode(self.ed25519_private).decode("ascii"),
            "ed25519_public": base64.b64encode(self.ed25519_public).decode("ascii"),
            "ml_dsa_private": base64.b64encode(self.ml_dsa_private).decode("ascii"),
            "ml_dsa_public": base64.b64encode(self.ml_dsa_public).decode("ascii"),
        }

    @classmethod
    def from_dict_unencrypted(cls, obj: dict) -> HybridSignPrivateKey:
        try:
            if obj.get("type") != "PQC_VAULT_SIGN_PRIVATE_KEY_RAW":
                raise KeyFormatError("Invalid raw signing private key type.")
            return cls(
                ed25519_private=base64.b64decode(obj["ed25519_private"]),
                ed25519_public=base64.b64decode(obj["ed25519_public"]),
                ml_dsa_private=base64.b64decode(obj["ml_dsa_private"]),
                ml_dsa_public=base64.b64decode(obj["ml_dsa_public"]),
            )
        except KeyFormatError:
            raise
        except Exception as exc:
            raise KeyFormatError(f"Failed to parse raw signing private key: {exc}") from exc
