"""Python HTTP SDK Client for integrating PQC Vault API into external projects."""

from __future__ import annotations

import base64
import json
from pathlib import Path
from typing import Any, Dict, Optional

import httpx


class PQCVaultClient:
    """Synchronous HTTP client for PQC Vault REST API."""

    def __init__(
        self,
        base_url: str = "http://127.0.0.1:8000",
        api_key: Optional[str] = None,
        timeout: float = 30.0,
    ) -> None:
        headers = {}
        if api_key:
            headers["X-API-Key"] = api_key
        self._client = httpx.Client(
            base_url=base_url.rstrip("/"),
            headers=headers,
            timeout=timeout,
        )

    def close(self) -> None:
        self._client.close()

    def __enter__(self) -> PQCVaultClient:
        return self

    def __exit__(self, *args: Any) -> None:
        self.close()

    def health(self) -> Dict[str, Any]:
        resp = self._client.get("/health")
        resp.raise_for_status()
        return resp.json()

    def generate_encryption_keys(self, passphrase: Optional[str] = None) -> Dict[str, Any]:
        payload = {"passphrase": passphrase} if passphrase else {}
        resp = self._client.post("/v1/keys/encryption/generate", json=payload)
        resp.raise_for_status()
        return resp.json()

    def generate_signing_keys(self, passphrase: Optional[str] = None) -> Dict[str, Any]:
        payload = {"passphrase": passphrase} if passphrase else {}
        resp = self._client.post("/v1/keys/signing/generate", json=payload)
        resp.raise_for_status()
        return resp.json()

    def encrypt(
        self,
        plaintext: bytes,
        recipient_public_key: Dict[str, Any],
        aad: Optional[bytes] = None,
    ) -> bytes:
        payload: Dict[str, Any] = {
            "plaintext_b64": base64.b64encode(plaintext).decode("ascii"),
            "recipient_public_key": recipient_public_key,
        }
        if aad:
            payload["aad_b64"] = base64.b64encode(aad).decode("ascii")
        resp = self._client.post("/v1/encrypt", json=payload)
        resp.raise_for_status()
        return base64.b64decode(resp.json()["envelope_b64"])

    def decrypt(
        self,
        envelope: bytes,
        *,
        keystore: Optional[Dict[str, Any]] = None,
        passphrase: Optional[str] = None,
        raw_private_key: Optional[Dict[str, Any]] = None,
        aad: Optional[bytes] = None,
    ) -> bytes:
        payload: Dict[str, Any] = {
            "envelope_b64": base64.b64encode(envelope).decode("ascii"),
            "private_key": {
                "keystore": keystore,
                "passphrase": passphrase,
                "raw_private_key": raw_private_key,
            },
        }
        if aad:
            payload["aad_b64"] = base64.b64encode(aad).decode("ascii")
        resp = self._client.post("/v1/decrypt", json=payload)
        resp.raise_for_status()
        return base64.b64decode(resp.json()["plaintext_b64"])

    def sign(
        self,
        data: bytes,
        *,
        keystore: Optional[Dict[str, Any]] = None,
        passphrase: Optional[str] = None,
        raw_private_key: Optional[Dict[str, Any]] = None,
    ) -> bytes:
        payload = {
            "data_b64": base64.b64encode(data).decode("ascii"),
            "signing_key": {
                "keystore": keystore,
                "passphrase": passphrase,
                "raw_private_key": raw_private_key,
            },
        }
        resp = self._client.post("/v1/sign", json=payload)
        resp.raise_for_status()
        return base64.b64decode(resp.json()["signature_b64"])

    def verify(
        self,
        data: bytes,
        signature: bytes,
        signer_public_key: Dict[str, Any],
    ) -> bool:
        payload = {
            "data_b64": base64.b64encode(data).decode("ascii"),
            "signature_b64": base64.b64encode(signature).decode("ascii"),
            "signer_public_key": signer_public_key,
        }
        resp = self._client.post("/v1/verify", json=payload)
        resp.raise_for_status()
        return bool(resp.json()["valid"])

    def seal(
        self,
        plaintext: bytes,
        recipient_public_key: Dict[str, Any],
        *,
        sender_keystore: Optional[Dict[str, Any]] = None,
        sender_passphrase: Optional[str] = None,
        sender_raw_private_key: Optional[Dict[str, Any]] = None,
        aad: Optional[bytes] = None,
    ) -> bytes:
        payload: Dict[str, Any] = {
            "plaintext_b64": base64.b64encode(plaintext).decode("ascii"),
            "recipient_public_key": recipient_public_key,
            "sender_signing_key": {
                "keystore": sender_keystore,
                "passphrase": sender_passphrase,
                "raw_private_key": sender_raw_private_key,
            },
        }
        if aad:
            payload["aad_b64"] = base64.b64encode(aad).decode("ascii")
        resp = self._client.post("/v1/seal", json=payload)
        resp.raise_for_status()
        return base64.b64decode(resp.json()["envelope_b64"])

    def open_sealed(
        self,
        envelope: bytes,
        sender_public_key: Dict[str, Any],
        *,
        recipient_keystore: Optional[Dict[str, Any]] = None,
        recipient_passphrase: Optional[str] = None,
        recipient_raw_private_key: Optional[Dict[str, Any]] = None,
        aad: Optional[bytes] = None,
    ) -> bytes:
        payload: Dict[str, Any] = {
            "envelope_b64": base64.b64encode(envelope).decode("ascii"),
            "sender_public_key": sender_public_key,
            "recipient_private_key": {
                "keystore": recipient_keystore,
                "passphrase": recipient_passphrase,
                "raw_private_key": recipient_raw_private_key,
            },
        }
        if aad:
            payload["aad_b64"] = base64.b64encode(aad).decode("ascii")
        resp = self._client.post("/v1/open", json=payload)
        resp.raise_for_status()
        return base64.b64decode(resp.json()["plaintext_b64"])

    def encrypt_file(
        self,
        input_path: str | Path,
        output_path: str | Path,
        recipient_public_key: Dict[str, Any],
    ) -> None:
        input_path = Path(input_path)
        with open(input_path, "rb") as f:
            resp = self._client.post(
                "/v1/files/encrypt",
                files={"file": (input_path.name, f, "application/octet-stream")},
                data={"recipient_public_key_json": json.dumps(recipient_public_key)},
            )
            resp.raise_for_status()
            Path(output_path).write_bytes(resp.content)

    def decrypt_file(
        self,
        input_path: str | Path,
        output_path: str | Path,
        private_key_keystore: Dict[str, Any],
        passphrase: str,
    ) -> None:
        input_path = Path(input_path)
        with open(input_path, "rb") as f:
            resp = self._client.post(
                "/v1/files/decrypt",
                files={"file": (input_path.name, f, "application/octet-stream")},
                data={
                    "private_key_keystore_json": json.dumps(private_key_keystore),
                    "passphrase": passphrase,
                },
            )
            resp.raise_for_status()
            Path(output_path).write_bytes(resp.content)
