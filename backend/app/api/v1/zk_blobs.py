"""Public user-authenticated Zero-Knowledge Blob API (`/api/v1/blobs*`)."""

from __future__ import annotations

import hashlib
import hmac
import uuid
from datetime import datetime, timezone

import aiofiles
from fastapi import APIRouter, Depends, Query, Request, Response, status
from fastapi.responses import JSONResponse
from sqlalchemy import func, select
from sqlalchemy.ext.asyncio import AsyncSession

from app.api.deps import get_current_user
from app.db.session import get_db
from app.models import SandboxBlob, User, UserZkBlob
from app.services.zk_blob_store import (
    commit_temp_zk_blob,
    create_temp_zk_blob_path,
    delete_zk_blob_file,
    resolve_zk_blob_path,
    validate_zk_blob_id,
    zk_blob_max_bytes,
)

router = APIRouter(prefix="/blobs", tags=["zk-blobs"])

ALLOWED_BLOB_KINDS = frozenset({"record", "manifest", "chunk"})


def _normalize_etag(value: str | None) -> str:
    if not value:
        return ""
    return value.strip().strip('"')


def _format_etag(raw: str) -> str:
    return f'"{raw}"'


def _iso_utc(dt: datetime) -> str:
    if dt.tzinfo is None:
        dt = dt.replace(tzinfo=timezone.utc)
    return dt.astimezone(timezone.utc).isoformat().replace("+00:00", "Z")


async def _user_total_used_bytes(db: AsyncSession, user: User) -> tuple[int, int]:
    """Return (total_used_bytes, quota_bytes) across Drive files, sandbox_blobs, and zk_blobs."""
    locked_user = await db.scalar(
        select(User)
        .where(User.id == user.id)
        .with_for_update()
        .execution_options(populate_existing=True)
    )
    if locked_user is None:
        return 0, 0
    zk_used = int(
        await db.scalar(
            select(func.coalesce(func.sum(UserZkBlob.size_bytes), 0)).where(
                UserZkBlob.user_id == user.id
            )
        )
        or 0
    )
    sbx_used = int(
        await db.scalar(
            select(func.coalesce(func.sum(SandboxBlob.size_bytes), 0)).where(
                SandboxBlob.owner_id == str(user.id)
            )
        )
        or 0
    )
    return int(locked_user.storage_used_bytes) + zk_used + sbx_used, int(
        locked_user.storage_quota_bytes
    )


@router.get("")
async def list_zk_blobs(
    prefix: str = Query(default=""),
    dataType: str = Query(default=""),
    cursor: str = Query(default=""),
    limit: int = Query(default=500, ge=1, le=1000),
    user: User = Depends(get_current_user),
    db: AsyncSession = Depends(get_db),
) -> JSONResponse:
    if ".." in prefix or "\\" in prefix:
        return JSONResponse(
            status_code=status.HTTP_400_BAD_REQUEST,
            content={"code": "INVALID_BLOB_PATH", "message": "Invalid prefix"},
        )

    query = select(UserZkBlob).where(UserZkBlob.user_id == user.id)
    if prefix:
        query = query.where(UserZkBlob.blob_id.startswith(prefix))
    if dataType:
        query = query.where(UserZkBlob.data_type == dataType)
    if cursor:
        query = query.where(UserZkBlob.blob_id > cursor)

    rows = (
        await db.execute(query.order_by(UserZkBlob.blob_id.asc()).limit(limit))
    ).scalars().all()

    items = [
        {
            "blobId": r.blob_id,
            "dataType": r.data_type,
            "blobKind": r.blob_kind,
            "ciphertextSha256": r.ciphertext_sha256,
            "etag": _format_etag(r.etag),
            "updatedAt": _iso_utc(r.updated_at),
            "sizeBytes": int(r.size_bytes),
        }
        for r in rows
    ]
    return JSONResponse(
        status_code=status.HTTP_200_OK,
        content=items,
        headers={"Cache-Control": "private, no-store"},
    )


@router.get("/{blob_id:path}")
async def get_zk_blob(
    blob_id: str,
    user: User = Depends(get_current_user),
    db: AsyncSession = Depends(get_db),
) -> Response:
    if not validate_zk_blob_id(blob_id):
        return JSONResponse(
            status_code=status.HTTP_400_BAD_REQUEST,
            content={"code": "INVALID_BLOB_PATH", "message": "Invalid blob path"},
        )

    row = await db.scalar(
        select(UserZkBlob).where(UserZkBlob.user_id == user.id, UserZkBlob.blob_id == blob_id)
    )
    if row is None:
        return JSONResponse(
            status_code=status.HTTP_404_NOT_FOUND,
            content={"code": "NOT_FOUND", "message": "Blob not found"},
        )

    target, _ = resolve_zk_blob_path(user.id, blob_id)
    if not target.is_file():
        return JSONResponse(
            status_code=status.HTTP_404_NOT_FOUND,
            content={"code": "NOT_FOUND", "message": "Blob object missing"},
        )

    async with aiofiles.open(target, "rb") as handle:
        data = await handle.read()

    return Response(
        content=data,
        status_code=status.HTTP_200_OK,
        media_type="application/octet-stream",
        headers={
            "ETag": _format_etag(row.etag),
            "X-Vault-Data-Type": row.data_type,
            "X-Blob-Kind": row.blob_kind,
            "X-Ciphertext-SHA256": row.ciphertext_sha256,
            "Cache-Control": "private, no-store",
            "X-Content-Type-Options": "nosniff",
        },
    )


@router.put("/{blob_id:path}")
async def put_zk_blob(
    blob_id: str,
    request: Request,
    user: User = Depends(get_current_user),
    db: AsyncSession = Depends(get_db),
) -> Response:
    if not validate_zk_blob_id(blob_id):
        return JSONResponse(
            status_code=status.HTTP_400_BAD_REQUEST,
            content={"code": "INVALID_BLOB_PATH", "message": "Invalid blob path"},
        )

    max_bytes = zk_blob_max_bytes()
    content_length_hdr = request.headers.get("content-length")
    if content_length_hdr is not None:
        try:
            declared = int(content_length_hdr)
        except ValueError:
            return JSONResponse(
                status_code=status.HTTP_400_BAD_REQUEST,
                content={"code": "INVALID_CONTENT_LENGTH", "message": "Invalid Content-Length"},
            )
        if declared > max_bytes:
            return JSONResponse(
                status_code=status.HTTP_413_CONTENT_TOO_LARGE,
                content={"code": "PAYLOAD_TOO_LARGE", "message": f"Blob exceeds {max_bytes} bytes"},
            )

    existing = await db.scalar(
        select(UserZkBlob).where(UserZkBlob.user_id == user.id, UserZkBlob.blob_id == blob_id)
    )
    if_match = _normalize_etag(request.headers.get("If-Match"))
    if existing is not None and if_match and if_match != existing.etag:
        return JSONResponse(
            status_code=status.HTTP_412_PRECONDITION_FAILED,
            content={"code": "SYNC_CONFLICT", "message": "ETag mismatch on blob"},
        )
    if existing is None and if_match:
        return JSONResponse(
            status_code=status.HTTP_412_PRECONDITION_FAILED,
            content={"code": "SYNC_CONFLICT", "message": "Blob does not exist for If-Match"},
        )

    target, rel_path = resolve_zk_blob_path(user.id, blob_id)
    temp_path = create_temp_zk_blob_path(target)
    written = 0
    digest = hashlib.sha256()

    try:
        async with aiofiles.open(temp_path, "wb") as handle:
            async for chunk in request.stream():
                if not chunk:
                    continue
                written += len(chunk)
                if written > max_bytes:
                    return JSONResponse(
                        status_code=status.HTTP_413_CONTENT_TOO_LARGE,
                        content={"code": "PAYLOAD_TOO_LARGE", "message": f"Blob exceeds {max_bytes} bytes"},
                    )
                digest.update(chunk)
                await handle.write(chunk)

        wire_sha = digest.hexdigest()
        expected_sha = request.headers.get("X-Ciphertext-SHA256")
        if expected_sha and not hmac.compare_digest(wire_sha, expected_sha.strip().lower()):
            return JSONResponse(
                status_code=status.HTTP_422_UNPROCESSABLE_CONTENT,
                content={"code": "HASH_MISMATCH", "message": "X-Ciphertext-SHA256 mismatch"},
            )

        data_type = (request.headers.get("X-Vault-Data-Type") or blob_id.split("/")[0]).strip()[:32]
        blob_kind = (request.headers.get("X-Blob-Kind") or "").strip().lower()
        if blob_kind not in ALLOWED_BLOB_KINDS:
            if blob_id.endswith("/manifest.enc"):
                blob_kind = "manifest"
            elif "/chunk_" in blob_id:
                blob_kind = "chunk"
            else:
                blob_kind = "record"

        used_bytes, quota_bytes = await _user_total_used_bytes(db, user)
        delta = written - (int(existing.size_bytes) if existing is not None else 0)
        if delta > 0 and used_bytes + delta > quota_bytes:
            return JSONResponse(
                status_code=status.HTTP_507_INSUFFICIENT_STORAGE,
                content={
                    "code": "QUOTA_EXCEEDED",
                    "message": "Storage quota exceeded",
                    "used_bytes": used_bytes,
                    "quota_bytes": quota_bytes,
                },
            )

        commit_temp_zk_blob(temp_path, target)
        new_etag = uuid.uuid4().hex
        now = datetime.now(timezone.utc)

        if existing is None:
            row = UserZkBlob(
                user_id=user.id,
                blob_id=blob_id,
                data_type=data_type,
                blob_kind=blob_kind,
                ciphertext_sha256=wire_sha,
                etag=new_etag,
                size_bytes=written,
                storage_path=rel_path,
                updated_at=now,
            )
            db.add(row)
            code = status.HTTP_201_CREATED
        else:
            existing.data_type = data_type
            existing.blob_kind = blob_kind
            existing.ciphertext_sha256 = wire_sha
            existing.etag = new_etag
            existing.size_bytes = written
            existing.storage_path = rel_path
            existing.updated_at = now
            row = existing
            code = status.HTTP_200_OK

        await db.commit()
        return JSONResponse(
            status_code=code,
            content={
                "blobId": row.blob_id,
                "etag": _format_etag(new_etag),
                "ciphertextSha256": wire_sha,
                "sizeBytes": written,
            },
            headers={
                "ETag": _format_etag(new_etag),
                "X-Vault-Data-Type": data_type,
                "X-Blob-Kind": blob_kind,
                "X-Ciphertext-SHA256": wire_sha,
                "Cache-Control": "private, no-store",
            },
        )
    finally:
        temp_path.unlink(missing_ok=True)


@router.delete("/{blob_id:path}", status_code=status.HTTP_204_NO_CONTENT)
async def delete_zk_blob(
    blob_id: str,
    request: Request,
    user: User = Depends(get_current_user),
    db: AsyncSession = Depends(get_db),
) -> Response:
    if not validate_zk_blob_id(blob_id):
        return JSONResponse(
            status_code=status.HTTP_400_BAD_REQUEST,
            content={"code": "INVALID_BLOB_PATH", "message": "Invalid blob path"},
        )

    existing = await db.scalar(
        select(UserZkBlob).where(UserZkBlob.user_id == user.id, UserZkBlob.blob_id == blob_id)
    )
    if existing is None:
        return Response(status_code=status.HTTP_204_NO_CONTENT)

    if_match = _normalize_etag(request.headers.get("If-Match"))
    if if_match and if_match != existing.etag:
        return JSONResponse(
            status_code=status.HTTP_412_PRECONDITION_FAILED,
            content={"code": "SYNC_CONFLICT", "message": "ETag mismatch on blob delete"},
        )

    rel_path = existing.storage_path
    await db.delete(existing)
    await db.commit()
    delete_zk_blob_file(rel_path)
    return Response(status_code=status.HTTP_204_NO_CONTENT)
