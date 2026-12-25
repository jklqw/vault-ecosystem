"""HKDF-SHA256 KeyProvider service for Strata Contract A.2 (H013).

Security rules:
- Master key MUST be a 32-byte secret (64-char hex or base64).
- Fail-closed (503) when unconfigured or malformed.
- Zero logging of master keys, derived key bytes, or base64 outputs.
- Designed behind a clean derivation function so a future Zero-Knowledge /
  Passkey WebAuthn PRF key hierarchy can plug in without changing API callers.
"""

from __future__ import annotations

import base64
import binascii
import hashlib
import hmac
import math
import re

from fastapi import status

from app.core.config import settings
from app.core.sandbox_auth import SandboxContractError, validate_owner_id

ALLOWED_PURPOSES: frozenset[str] = frozenset({"owner", "chunk", "manifest"})
_HEX64_RE = re.compile(r"^[0-9a-fA-F]{64}$")
DERIVED_KEY_LEN = 32


def hkdf_sha256(ikm: bytes, *, info: bytes, salt: bytes = b"", length: int = 32) -> bytes:
    """RFC 5869 HKDF-SHA256 (stdlib-only, zero external deps)."""
    hash_len = hashlib.sha256().digest_size
    if length <= 0 or length > 255 * hash_len:
        raise ValueError("Invalid HKDF output length")
    effective_salt = salt if salt else b"\x00" * hash_len
    prk = hmac.new(effective_salt, ikm, hashlib.sha256).digest()
    blocks = math.ceil(length / hash_len)
    okm = bytearray()
    previous = b""
    for counter in range(1, blocks + 1):
        previous = hmac.new(prk, previous + info + bytes([counter]), hashlib.sha256).digest()
        okm.extend(previous)
    return bytes(okm[:length])


def _load_master_key() -> bytes:
    raw = settings.DRIVE_KEY_DERIVATION_MASTER_KEY.strip()
    if not raw:
        raise SandboxContractError(
            status.HTTP_503_SERVICE_UNAVAILABLE,
            "key_provider_unconfigured",
            "Key derivation master key is not configured",
        )
    if _HEX64_RE.fullmatch(raw):
        return bytes.fromhex(raw)
    try:
        decoded = base64.b64decode(raw, validate=True)
    except (binascii.Error, ValueError) as exc:
        raise SandboxContractError(
            status.HTTP_503_SERVICE_UNAVAILABLE,
            "key_provider_misconfigured",
            "Key derivation master key is invalid",
        ) from exc
    if len(decoded) != DERIVED_KEY_LEN:
        raise SandboxContractError(
            status.HTTP_503_SERVICE_UNAVAILABLE,
            "key_provider_misconfigured",
            "Key derivation master key must decode to 32 bytes",
        )
    return decoded


def derive_owner_key(
    owner_id: str,
    purpose: str,
    key_version: int | None = None,
) -> dict[str, str | int]:
    """Derive a 32-byte purpose-scoped key for an owner (Contract A.2)."""
    clean_owner = validate_owner_id(owner_id)
    if purpose not in ALLOWED_PURPOSES:
        raise SandboxContractError(
            status.HTTP_400_BAD_REQUEST,
            "invalid_purpose",
            "Unsupported key derivation purpose",
        )

    version = 1 if key_version is None else key_version
    if not isinstance(version, int) or isinstance(version, bool) or version < 1:
        raise SandboxContractError(
            status.HTTP_400_BAD_REQUEST,
            "invalid_key_version",
            "key_version must be a positive integer",
        )

    master_key = bytearray(_load_master_key())
    try:
        info = f"strata/v1/owner/{clean_owner}/purpose/{purpose}/v{version}".encode()
        derived = bytearray(hkdf_sha256(bytes(master_key), info=info, length=DERIVED_KEY_LEN))
        try:
            encoded = base64.b64encode(bytes(derived)).decode("ascii")
        finally:
            for idx in range(len(derived)):
                derived[idx] = 0
    finally:
        for idx in range(len(master_key)):
            master_key[idx] = 0

    tag = hashlib.sha256(f"{clean_owner}:{purpose}".encode()).hexdigest()[:8]
    return {
        "key_id": f"drive-v{version}-{tag}",
        "key_version": version,
        "key": encoded,
    }
