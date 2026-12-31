"""Pydantic v2 request and response schemas for PQC Vault REST API."""

from __future__ import annotations

from typing import Any, Dict, Optional
from pydantic import BaseModel, Field


class HealthResponse(BaseModel):
    status: str = "ok"
    version: str
    kem_algorithm: str
    signature_algorithm: str
    symmetric_algorithm: str = "AES-256-GCM"
    kdf_combiner: str = "HKDF-SHA3-256"
    auth_enabled: bool


class KeyGenRequest(BaseModel):
    passphrase: Optional[str] = Field(
        default=None,
        min_length=8,
        description="Optional passphrase (>= 8 chars). If provided, private key is returned as an encrypted Scrypt keystore.",
    )


class KeyGenResponse(BaseModel):
    kid: str
    public_key: Dict[str, Any]
    private_key_keystore: Optional[Dict[str, Any]] = None
    private_key_raw: Optional[Dict[str, Any]] = None


class PrivateKeyInput(BaseModel):
    """Accepts either an encrypted keystore + passphrase OR a raw private key dict."""

    keystore: Optional[Dict[str, Any]] = None
    passphrase: Optional[str] = None
    raw_private_key: Optional[Dict[str, Any]] = None


class EncryptRequest(BaseModel):
    plaintext_b64: str = Field(..., description="Base64-encoded plaintext bytes.")
    recipient_public_key: Dict[str, Any]
    aad_b64: Optional[str] = Field(
        default=None, description="Optional Base64-encoded Associated Authenticated Data."
    )


class EncryptResponse(BaseModel):
    envelope_b64: str
    recipient_kid: str


class DecryptRequest(BaseModel):
    envelope_b64: str = Field(..., description="Base64-encoded PQC Vault envelope.")
    private_key: PrivateKeyInput
    aad_b64: Optional[str] = None


class DecryptResponse(BaseModel):
    plaintext_b64: str


class SignRequest(BaseModel):
    data_b64: str = Field(..., description="Base64-encoded message bytes to sign.")
    signing_key: PrivateKeyInput


class SignResponse(BaseModel):
    signature_b64: str
    signer_kid: str


class VerifyRequest(BaseModel):
    data_b64: str
    signature_b64: str
    signer_public_key: Dict[str, Any]


class VerifyResponse(BaseModel):
    valid: bool
    signer_kid: str


class SealRequest(BaseModel):
    plaintext_b64: str
    recipient_public_key: Dict[str, Any]
    sender_signing_key: PrivateKeyInput
    aad_b64: Optional[str] = None


class SealResponse(BaseModel):
    envelope_b64: str
    recipient_kid: str
    sender_kid: str


class OpenSealedRequest(BaseModel):
    envelope_b64: str
    recipient_private_key: PrivateKeyInput
    sender_public_key: Dict[str, Any]
    aad_b64: Optional[str] = None


class OpenSealedResponse(BaseModel):
    plaintext_b64: str
    verified: bool = True
    sender_kid: str
