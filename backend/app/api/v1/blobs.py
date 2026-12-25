"""Strata Contract A.1 BlobStore HTTP API (`/v1/blobs*`)."""

from __future__ import annotations

import uuid
from typing import Any

import aiofiles
from fastapi import APIRouter, Depends, Header, Query, Request, Response, status
from fastapi.responses import JSONResponse, StreamingResponse
from pydantic import BaseModel, Field
from sqlalchemy import func, select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.config import settings
from app.db.session import get_db
from app.models import SandboxBlob, User
from app.services.blob_store import (
    BLOB_ID_RE,
    blob_max_bytes,
    commit_temp_blob,
    create_temp_blob_path,
    delete_blob_file,
    iter_blob_file,
    resolve_blob_path,
)

router = APIRouter(tags=["sandbox-blobs"])


class BlobCheckRequest(BaseModel):
    ids: list[str] = Field(default_factory=list)


def _error(status_code: int, code: str, message: str, **extra: Any) -> JSONResponse:
    return JSONResponse(status_code=status_code, content={"code": code, "message": message, **extra})


async def _owner_quota_state(db: AsyncSession, owner_id: str) -> tuple[int, int]:
    """Return (used_bytes, quota_bytes) for an owner.

    When owner_id matches a Drive User UUID, include that user's Drive file
    usage and enforce their configured storage_quota_bytes.
    """
    blob_used = int(
        await db.scalar(
            select(func.coalesce(func.sum(SandboxBlob.size_bytes), 0)).where(
                SandboxBlob.owner_id == owner_id
            )
        )
        or 0
    )

    drive_used = 0
    quota_bytes = settings.DEFAULT_USER_QUOTA_BYTES
    try:
        user_uuid = uuid.UUID(owner_id)
    except ValueError:
        user_uuid = None

    if user_uuid is not None:
        user = await db.scalar(select(User).where(User.id == user_uuid))
        if user is not None:
            drive_used = int(user.storage_used_bytes)
            quota_bytes = int(user.storage_quota_bytes)

    return blob_used + drive_used, quota_bytes


@router.post("/v1/blobs:check")
async def check_blobs(
    payload: BlobCheckRequest,
    x_strata_owner: str | None = Header(default=None, alias="X-Strata-Owner"),
    db: AsyncSession = Depends(get_db),
) -> JSONResponse:
    if not x_strata_owner:
        return _error(status.HTTP_400_BAD_REQUEST, "invalid_owner", "Missing X-Strata-Owner header")
    if len(payload.ids) > settings.SANDBOX_BLOB_CHECK_MAX_IDS:
        return _error(
            status.HTTP_400_BAD_REQUEST,
            "too_many_ids",
            f"Maximum {settings.SANDBOX_BLOB_CHECK_MAX_IDS} IDs per check request",
        )
    for bid in payload.ids:
        if not BLOB_ID_RE.fullmatch(bid):
            return _error(status.HTTP_400_BAD_REQUEST, "invalid_blob_id", "Invalid blob ID format")

    if not payload.ids:
        return JSONResponse({"missing": []})

    existing = set(
        (
            await db.execute(
                select(SandboxBlob.blob_id).where(
                    SandboxBlob.owner_id == x_strata_owner,
                    SandboxBlob.blob_id.in_(payload.ids),
                )
            )
        )
        .scalars()
        .all()
    )
    missing = [bid for bid in payload.ids if bid not in existing]
    return JSONResponse({"missing": missing})


@router.get("/v1/blobs:usage")
async def blobs_usage(
    x_strata_owner: str | None = Header(default=None, alias="X-Strata-Owner"),
    db: AsyncSession = Depends(get_db),
) -> JSONResponse:
    if not x_strata_owner:
        return _error(status.HTTP_400_BAD_REQUEST, "invalid_owner", "Missing X-Strata-Owner header")
    row = (
        await db.execute(
            select(
                func.coalesce(func.sum(SandboxBlob.size_bytes), 0),
                func.count(SandboxBlob.id),
            ).where(SandboxBlob.owner_id == x_strata_owner)
        )
    ).one()
    return JSONResponse({"bytes": int(row[0]), "count": int(row[1])})


@router.get("/v1/blobs")
async def list_blobs(
    prefix: str = Query(default=""),
    cursor: str = Query(default=""),
    limit: int = Query(default=100, ge=1, le=1000),
    x_strata_owner: str | None = Header(default=None, alias="X-Strata-Owner"),
    db: AsyncSession = Depends(get_db),
) -> JSONResponse:
    if not x_strata_owner:
        return _error(status.HTTP_400_BAD_REQUEST, "invalid_owner", "Missing X-Strata-Owner header")

    query = select(SandboxBlob.blob_id).where(SandboxBlob.owner_id == x_strata_owner)
    if prefix:
        query = query.where(SandboxBlob.blob_id.startswith(prefix))
    if cursor:
        query = query.where(SandboxBlob.blob_id > cursor)

    rows = (
        await db.execute(query.order_by(SandboxBlob.blob_id.asc()).limit(limit + 1))
    ).scalars().all()
    has_more = len(rows) > limit
    ids = list(rows[:limit])
    next_cursor = ids[-1] if has_more and ids else ""
    return JSONResponse({"ids": ids, "next": next_cursor})


@router.head("/v1/blobs/{blob_id}")
async def head_blob(
    blob_id: str,
    x_strata_owner: str | None = Header(default=None, alias="X-Strata-Owner"),
    db: AsyncSession = Depends(get_db),
) -> Response:
    if not x_strata_owner:
        return _error(status.HTTP_400_BAD_REQUEST, "invalid_owner", "Missing X-Strata-Owner header")
    if not BLOB_ID_RE.fullmatch(blob_id):
        return _error(status.HTTP_400_BAD_REQUEST, "invalid_blob_id", "Invalid blob ID format")

    record = await db.scalar(
        select(SandboxBlob).where(
            SandboxBlob.owner_id == x_strata_owner, SandboxBlob.blob_id == blob_id
        )
    )
    if record is None:
        return Response(status_code=status.HTTP_404_NOT_FOUND)
    return Response(
        status_code=status.HTTP_200_OK,
        headers={
            "Content-Length": str(record.size_bytes),
            "Content-Type": "application/octet-stream",
        },
    )


@router.get("/v1/blobs/{blob_id}")
async def get_blob(
    blob_id: str,
    x_strata_owner: str | None = Header(default=None, alias="X-Strata-Owner"),
    db: AsyncSession = Depends(get_db),
) -> Response:
    if not x_strata_owner:
        return _error(status.HTTP_400_BAD_REQUEST, "invalid_owner", "Missing X-Strata-Owner header")
    if not BLOB_ID_RE.fullmatch(blob_id):
        return _error(status.HTTP_400_BAD_REQUEST, "invalid_blob_id", "Invalid blob ID format")

    record = await db.scalar(
        select(SandboxBlob).where(
            SandboxBlob.owner_id == x_strata_owner, SandboxBlob.blob_id == blob_id
        )
    )
    if record is None:
        return _error(status.HTTP_404_NOT_FOUND, "not_found", "Blob not found")

    target, _ = resolve_blob_path(x_strata_owner, blob_id)
    if not target.is_file():
        return _error(status.HTTP_404_NOT_FOUND, "not_found", "Blob object missing")

    return StreamingResponse(
        iter_blob_file(target),
        media_type="application/octet-stream",
        headers={
            "Content-Length": str(record.size_bytes),
            "X-Content-Type-Options": "nosniff",
            "Cache-Control": "private, no-store",
        },
    )


@router.put("/v1/blobs/{blob_id}")
async def put_blob(
    blob_id: str,
    request: Request,
    x_strata_owner: str | None = Header(default=None, alias="X-Strata-Owner"),
    db: AsyncSession = Depends(get_db),
) -> JSONResponse:
    if not x_strata_owner:
        return _error(status.HTTP_400_BAD_REQUEST, "invalid_owner", "Missing X-Strata-Owner header")
    if not BLOB_ID_RE.fullmatch(blob_id):
        return _error(status.HTTP_400_BAD_REQUEST, "invalid_blob_id", "Invalid blob ID format")

    max_bytes = blob_max_bytes()

    # Fast-reject declared oversized Content-Length before streaming any bytes.
    content_length_hdr = request.headers.get("content-length")
    if content_length_hdr is not None:
        try:
            declared = int(content_length_hdr)
        except ValueError:
            return _error(status.HTTP_400_BAD_REQUEST, "invalid_content_length", "Invalid Content-Length")
        if declared < 0:
            return _error(status.HTTP_400_BAD_REQUEST, "invalid_content_length", "Invalid Content-Length")
        if declared > max_bytes:
            return _error(
                status.HTTP_413_CONTENT_TOO_LARGE,
                "payload_too_large",
                f"Blob exceeds maximum size of {max_bytes} bytes",
            )

    target, rel_path = resolve_blob_path(x_strata_owner, blob_id)
    temp_path = create_temp_blob_path(target)
    written = 0

    try:
        async with aiofiles.open(temp_path, "wb") as handle:
            async for chunk in request.stream():
                if not chunk:
                    continue
                written += len(chunk)
                if written > max_bytes:
                    return _error(
                        status.HTTP_413_CONTENT_TOO_LARGE,
                        "payload_too_large",
                        f"Blob exceeds maximum size of {max_bytes} bytes",
                    )
                await handle.write(chunk)

        existing = await db.scalar(
            select(SandboxBlob).where(
                SandboxBlob.owner_id == x_strata_owner, SandboxBlob.blob_id == blob_id
            )
        )
        if existing is not None:
            if existing.size_bytes == written:
                return JSONResponse(
                    status_code=status.HTTP_200_OK,
                    content={"id": blob_id, "size_bytes": written},
                )
            return _error(
                status.HTTP_409_CONFLICT,
                "blob_size_conflict",
                "Blob ID already exists with a different size",
                existing_size_bytes=int(existing.size_bytes),
                incoming_size_bytes=written,
            )

        used_bytes, quota_bytes = await _owner_quota_state(db, x_strata_owner)
        if used_bytes + written > quota_bytes:
            return _error(
                status.HTTP_507_INSUFFICIENT_STORAGE,
                "quota_exceeded",
                "Storage quota exceeded",
                used_bytes=used_bytes,
                quota_bytes=quota_bytes,
            )

        commit_temp_blob(temp_path, target)
        record = SandboxBlob(
            owner_id=x_strata_owner,
            blob_id=blob_id,
            size_bytes=written,
            storage_path=rel_path,
        )
        db.add(record)
        try:
            await db.commit()
        except IntegrityError:
            await db.rollback()
            existing = await db.scalar(
                select(SandboxBlob).where(
                    SandboxBlob.owner_id == x_strata_owner, SandboxBlob.blob_id == blob_id
                )
            )
            if existing is not None and existing.size_bytes == written:
                return JSONResponse(
                    status_code=status.HTTP_200_OK,
                    content={"id": blob_id, "size_bytes": written},
                )
            return _error(
                status.HTTP_409_CONFLICT,
                "blob_size_conflict",
                "Blob ID already exists with a different size",
            )

        return JSONResponse(
            status_code=status.HTTP_201_CREATED,
            content={"id": blob_id, "size_bytes": written},
        )
    finally:
        temp_path.unlink(missing_ok=True)


@router.delete("/v1/blobs/{blob_id}", status_code=status.HTTP_204_NO_CONTENT)
async def delete_blob(
    blob_id: str,
    x_strata_owner: str | None = Header(default=None, alias="X-Strata-Owner"),
    db: AsyncSession = Depends(get_db),
) -> Response:
    if not x_strata_owner:
        return _error(status.HTTP_400_BAD_REQUEST, "invalid_owner", "Missing X-Strata-Owner header")
    if not BLOB_ID_RE.fullmatch(blob_id):
        return _error(status.HTTP_400_BAD_REQUEST, "invalid_blob_id", "Invalid blob ID format")

    record = await db.scalar(
        select(SandboxBlob).where(
            SandboxBlob.owner_id == x_strata_owner, SandboxBlob.blob_id == blob_id
        )
    )
    if record is None:
        return Response(status_code=status.HTTP_204_NO_CONTENT)

    rel_path = record.storage_path
    await db.delete(record)
    await db.commit()
    delete_blob_file(rel_path)
    return Response(status_code=status.HTTP_204_NO_CONTENT)
