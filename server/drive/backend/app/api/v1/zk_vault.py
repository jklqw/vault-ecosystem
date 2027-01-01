"""Public Zero-Knowledge Vault Bootstrap & Server Public Key API (`/api/v1/vault/*`)."""

from __future__ import annotations

import hashlib
import hmac
import json
import uuid
from datetime import datetime, timezone
from typing import Any

from fastapi import APIRouter, Depends, Request, Response, status
from fastapi.responses import JSONResponse
from pydantic import BaseModel, ConfigDict, Field
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.api.deps import get_current_user
from app.db.session import get_db
from app.models import User, UserVaultBootstrap
from app.services.server_signer import get_server_signer

router = APIRouter(prefix="/vault", tags=["zk-vault"])


class KdfConfig(BaseModel):
    model_config = ConfigDict(extra="allow")

    algorithm: str = Field(min_length=1, max_length=32)
    memoryKiB: int | None = None
    iterations: int | None = None
    parallelism: int | None = None
    hashLen: int | None = None
    salt: str = Field(min_length=1, max_length=128)


class RecoveryConfig(BaseModel):
    model_config = ConfigDict(extra="allow")

    salt: str = Field(min_length=1, max_length=128)
    fingerprint: str = Field(default="", max_length=32)
    wrappedDek: str = Field(min_length=1)
    nonce: str = Field(default="", max_length=64)


class PublicKeysConfig(BaseModel):
    model_config = ConfigDict(extra="allow")

    encAlg: str = Field(default="ML-KEM-1024+X25519", max_length=64)
    encKid: str = Field(min_length=1, max_length=64)
    x25519: str = Field(min_length=1)
    mlKem1024: str = Field(min_length=1)
    signAlg: str = Field(default="ML-DSA-87+Ed25519", max_length=64)
    signKid: str = Field(min_length=1, max_length=64)
    ed25519: str = Field(min_length=1)
    mlDsa87: str = Field(min_length=1)


class VaultBootstrapPayload(BaseModel):
    model_config = ConfigDict(extra="allow")

    schemaVersion: int = Field(default=2, ge=1, le=10)
    vaultId: str = Field(min_length=1, max_length=128)
    kdf: KdfConfig
    wrappedDek: str = Field(min_length=1)
    wrappedDekNonce: str = Field(default="", max_length=64)
    recovery: RecoveryConfig
    publicKeys: PublicKeysConfig
    wrappedKeyBundle: str = Field(min_length=1)
    wrappedKeyBundleNonce: str = Field(default="", max_length=64)
    verifierEnvelope: dict[str, Any] | None = None
    updatedAt: str | None = None


def _normalize_etag(value: str | None) -> str:
    if not value:
        return ""
    return value.strip().strip('"')


def _format_etag(raw: str) -> str:
    return f'"{raw}"'


def _serialize_bootstrap(row: UserVaultBootstrap) -> dict[str, Any]:
    updated_iso = (
        row.updated_at.astimezone(timezone.utc).isoformat().replace("+00:00", "Z")
        if row.updated_at.tzinfo is not None
        else row.updated_at.replace(tzinfo=timezone.utc).isoformat().replace("+00:00", "Z")
    )
    payload: dict[str, Any] = {
        "schemaVersion": row.schema_version,
        "vaultId": row.vault_id,
        "kdf": row.kdf_json,
        "wrappedDek": row.wrapped_dek,
        "wrappedDekNonce": row.wrapped_dek_nonce,
        "recovery": {
            "salt": row.recovery_salt,
            "fingerprint": row.recovery_fingerprint,
            "wrappedDek": row.recovery_wrapped_dek,
            "nonce": row.recovery_nonce,
        },
        "publicKeys": {
            **row.enc_public_key_json,
            **row.sign_public_key_json,
        },
        "wrappedKeyBundle": row.wrapped_key_bundle,
        "wrappedKeyBundleNonce": row.wrapped_key_bundle_nonce,
        "updatedAt": updated_iso,
    }
    if row.verifier_envelope_json is not None:
        payload["verifierEnvelope"] = row.verifier_envelope_json
    return payload


@router.get("/server-public-key")
async def get_server_public_key() -> JSONResponse:
    signer = get_server_signer()
    return JSONResponse(
        content=signer.public_key_payload(),
        headers={"Cache-Control": "public, max-age=300"},
    )


@router.get("/bootstrap")
async def get_vault_bootstrap(
    user: User = Depends(get_current_user),
    db: AsyncSession = Depends(get_db),
) -> Response:
    row = await db.scalar(
        select(UserVaultBootstrap).where(UserVaultBootstrap.user_id == user.id)
    )
    if row is None:
        return JSONResponse(
            status_code=status.HTTP_404_NOT_FOUND,
            content={"code": "NOT_FOUND", "message": "Vault bootstrap not found"},
        )
    return JSONResponse(
        status_code=status.HTTP_200_OK,
        content=_serialize_bootstrap(row),
        headers={
            "ETag": _format_etag(row.etag),
            "Cache-Control": "private, no-store",
        },
    )


@router.put("/bootstrap")
async def put_vault_bootstrap(
    request: Request,
    user: User = Depends(get_current_user),
    db: AsyncSession = Depends(get_db),
) -> Response:
    raw_body = await request.body()
    expected_sha = request.headers.get("X-Ciphertext-SHA256")
    if expected_sha:
        actual_sha = hashlib.sha256(raw_body).hexdigest()
        if not hmac.compare_digest(actual_sha, expected_sha.strip().lower()):
            return JSONResponse(
                status_code=status.HTTP_422_UNPROCESSABLE_CONTENT,
                content={"code": "HASH_MISMATCH", "message": "X-Ciphertext-SHA256 mismatch"},
            )

    try:
        parsed_json = json.loads(raw_body.decode("utf-8"))
        payload = VaultBootstrapPayload.model_validate(parsed_json)
    except Exception as exc:
        return JSONResponse(
            status_code=status.HTTP_400_BAD_REQUEST,
            content={"code": "INVALID_BOOTSTRAP", "message": f"Invalid bootstrap payload: {type(exc).__name__}"},
        )

    existing = await db.scalar(
        select(UserVaultBootstrap).where(UserVaultBootstrap.user_id == user.id)
    )
    if_match = _normalize_etag(request.headers.get("If-Match"))
    if existing is not None and if_match and if_match != existing.etag:
        return JSONResponse(
            status_code=status.HTTP_412_PRECONDITION_FAILED,
            content={"code": "SYNC_CONFLICT", "message": "ETag mismatch on vault bootstrap"},
        )

    new_etag = uuid.uuid4().hex
    now = datetime.now(timezone.utc)
    enc_pub = {
        "encAlg": payload.publicKeys.encAlg,
        "encKid": payload.publicKeys.encKid,
        "x25519": payload.publicKeys.x25519,
        "mlKem1024": payload.publicKeys.mlKem1024,
    }
    sign_pub = {
        "signAlg": payload.publicKeys.signAlg,
        "signKid": payload.publicKeys.signKid,
        "ed25519": payload.publicKeys.ed25519,
        "mlDsa87": payload.publicKeys.mlDsa87,
    }

    if existing is None:
        row = UserVaultBootstrap(
            user_id=user.id,
            vault_id=payload.vaultId,
            schema_version=payload.schemaVersion,
            kdf_json=payload.kdf.model_dump(exclude_none=True),
            kdf_salt=payload.kdf.salt,
            recovery_salt=payload.recovery.salt,
            recovery_fingerprint=payload.recovery.fingerprint,
            wrapped_dek=payload.wrappedDek,
            wrapped_dek_nonce=payload.wrappedDekNonce,
            recovery_wrapped_dek=payload.recovery.wrappedDek,
            recovery_nonce=payload.recovery.nonce,
            enc_public_key_json=enc_pub,
            sign_public_key_json=sign_pub,
            wrapped_key_bundle=payload.wrappedKeyBundle,
            wrapped_key_bundle_nonce=payload.wrappedKeyBundleNonce,
            verifier_envelope_json=payload.verifierEnvelope,
            etag=new_etag,
            updated_at=now,
        )
        db.add(row)
        status_code = status.HTTP_201_CREATED
    else:
        existing.vault_id = payload.vaultId
        existing.schema_version = payload.schemaVersion
        existing.kdf_json = payload.kdf.model_dump(exclude_none=True)
        existing.kdf_salt = payload.kdf.salt
        existing.recovery_salt = payload.recovery.salt
        existing.recovery_fingerprint = payload.recovery.fingerprint
        existing.wrapped_dek = payload.wrappedDek
        existing.wrapped_dek_nonce = payload.wrappedDekNonce
        existing.recovery_wrapped_dek = payload.recovery.wrappedDek
        existing.recovery_nonce = payload.recovery.nonce
        existing.enc_public_key_json = enc_pub
        existing.sign_public_key_json = sign_pub
        existing.wrapped_key_bundle = payload.wrappedKeyBundle
        existing.wrapped_key_bundle_nonce = payload.wrappedKeyBundleNonce
        existing.verifier_envelope_json = payload.verifierEnvelope
        existing.etag = new_etag
        existing.updated_at = now
        row = existing
        status_code = status.HTTP_200_OK

    await db.commit()
    await db.refresh(row)
    return JSONResponse(
        status_code=status_code,
        content={"vaultId": row.vault_id, "etag": _format_etag(row.etag), "updatedAt": _serialize_bootstrap(row)["updatedAt"]},
        headers={
            "ETag": _format_etag(row.etag),
            "Cache-Control": "private, no-store",
        },
    )
