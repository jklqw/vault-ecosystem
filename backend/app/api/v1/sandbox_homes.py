"""Internal service API for binding, unlocking, and syncing `sandbox_home` folders (H010, H012)."""

from __future__ import annotations

import re
import uuid
from typing import Literal

from fastapi import APIRouter, Depends, Query, status
from fastapi.responses import JSONResponse
from pydantic import BaseModel, Field
from sqlalchemy import func, select, update
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.sandbox_auth import (
    SandboxContractError,
    require_sandbox_owner,
    require_sandbox_service_token,
)
from app.db.session import get_db
from app.models import (
    Folder,
    SandboxBlob,
    SandboxHomeChange,
    SandboxHomeSyncVersion,
    User,
    utcnow,
)
from app.schemas.common import validate_display_name
from app.schemas.folder import FolderResponse

router = APIRouter(
    tags=["sandbox-homes"],
    dependencies=[Depends(require_sandbox_service_token)],
)

_CONTROL_CHARS = re.compile(r"[\x00-\x1f\x7f]")
_DRIVE_PREFIX = re.compile(r"^[A-Za-z]:")
_SHA256_RE = re.compile(r"^[0-9a-f]{64}$")
MAX_SYNC_PATH_LENGTH = 1024
MAX_SYNC_SEGMENT_LENGTH = 150


class SandboxHomeBindRequest(BaseModel):
    container_name: str = Field(min_length=1, max_length=150)
    sandbox_id: str = Field(min_length=1, max_length=128)


class HomeSyncOp(BaseModel):
    op: Literal["upsert", "delete"]
    path: str = Field(min_length=1, max_length=MAX_SYNC_PATH_LENGTH)
    size_bytes: int = Field(default=0, ge=0)
    sha256: str | None = None


class HomeSyncCommitRequest(BaseModel):
    base_version: int = Field(ge=0)
    ops: list[HomeSyncOp] = Field(default_factory=list, max_length=1000)


def validate_sync_rel_path(raw: str) -> str:
    """Validate a relative POSIX path for Home Sync operations."""
    if not raw or "\x00" in raw or _CONTROL_CHARS.search(raw):
        raise SandboxContractError(
            status.HTTP_400_BAD_REQUEST, "invalid_path", "Invalid control characters in path"
        )
    if raw.startswith(("/", "\\")) or _DRIVE_PREFIX.match(raw):
        raise SandboxContractError(
            status.HTTP_400_BAD_REQUEST, "invalid_path", "Absolute paths are not allowed"
        )
    if "\\" in raw:
        raise SandboxContractError(
            status.HTTP_400_BAD_REQUEST, "invalid_path", "Backslashes are not allowed in paths"
        )
    if raw.endswith("/"):
        raise SandboxContractError(
            status.HTTP_400_BAD_REQUEST, "invalid_path", "Trailing slash is not allowed"
        )
    segments = raw.split("/")
    for seg in segments:
        if not seg or seg in {".", ".."}:
            raise SandboxContractError(
                status.HTTP_400_BAD_REQUEST, "invalid_path", "Path traversal is not allowed"
            )
        if len(seg) > MAX_SYNC_SEGMENT_LENGTH:
            raise SandboxContractError(
                status.HTTP_400_BAD_REQUEST, "invalid_path", "Path segment exceeds maximum length"
            )
    return raw


def _parse_owner_uuid(owner_id: str) -> uuid.UUID:
    try:
        return uuid.UUID(owner_id)
    except ValueError as exc:
        raise SandboxContractError(
            status.HTTP_400_BAD_REQUEST, "invalid_owner", "Owner ID must be a valid user UUID"
        ) from exc


async def _get_owned_sandbox_home(
    db: AsyncSession, owner_uuid: uuid.UUID, sandbox_id: str
) -> Folder:
    folder = await db.scalar(
        select(Folder).where(
            Folder.owner_id == owner_uuid,
            Folder.sandbox_id == sandbox_id,
            Folder.kind == "sandbox_home",
        )
    )
    if folder is None:
        raise SandboxContractError(
            status.HTTP_404_NOT_FOUND, "not_found", "sandbox_home folder not found"
        )
    return folder


@router.post("/v1/sandbox-homes", response_model=FolderResponse, status_code=status.HTTP_201_CREATED)
async def bind_sandbox_home(
    payload: SandboxHomeBindRequest,
    owner_id: str = Depends(require_sandbox_owner),
    db: AsyncSession = Depends(get_db),
) -> Folder:
    """Create (or return existing) locked root `<container_name>/` folder."""
    user_uuid = _parse_owner_uuid(owner_id)

    try:
        folder_name = validate_display_name(payload.container_name)
    except ValueError as exc:
        raise SandboxContractError(
            status.HTTP_400_BAD_REQUEST, "invalid_name", str(exc)
        ) from exc

    existing = await db.scalar(
        select(Folder).where(
            Folder.owner_id == user_uuid,
            Folder.parent_id.is_(None),
            Folder.sandbox_id == payload.sandbox_id,
            Folder.kind == "sandbox_home",
        )
    )
    if existing is not None:
        return existing

    name_conflict = await db.scalar(
        select(Folder).where(
            Folder.owner_id == user_uuid,
            Folder.parent_id.is_(None),
            Folder.name == folder_name,
        )
    )
    if name_conflict is not None:
        raise SandboxContractError(
            status.HTTP_409_CONFLICT,
            "folder_name_conflict",
            "A root folder with this container name already exists",
        )

    folder = Folder(
        name=folder_name,
        owner_id=user_uuid,
        parent_id=None,
        kind="sandbox_home",
        sandbox_id=payload.sandbox_id,
        locked_by_sandbox=True,
    )
    db.add(folder)
    await db.commit()
    await db.refresh(folder)
    return folder


@router.post("/v1/sandbox-homes/{folder_id}:unlock", response_model=FolderResponse)
async def unlock_sandbox_home(
    folder_id: uuid.UUID,
    owner_id: str = Depends(require_sandbox_owner),
    db: AsyncSession = Depends(get_db),
) -> Folder:
    """Internal service-only unlock used when a sandbox is purged."""
    user_uuid = _parse_owner_uuid(owner_id)

    folder = await db.scalar(
        select(Folder).where(
            Folder.id == folder_id,
            Folder.owner_id == user_uuid,
            Folder.kind == "sandbox_home",
        )
    )
    if folder is None:
        raise SandboxContractError(
            status.HTTP_404_NOT_FOUND, "not_found", "sandbox_home folder not found"
        )

    folder.locked_by_sandbox = False
    folder.sandbox_id = None
    await db.commit()
    await db.refresh(folder)
    return folder


@router.get("/v1/sandbox-homes/{sandbox_id}/sync/changes")
async def get_sync_changes(
    sandbox_id: str,
    cursor: int = Query(default=0, ge=0),
    limit: int = Query(default=100, ge=1, le=500),
    owner_id: str = Depends(require_sandbox_owner),
    db: AsyncSession = Depends(get_db),
) -> JSONResponse:
    """Return monotonic version and cursor-paginated Home Sync changes."""
    user_uuid = _parse_owner_uuid(owner_id)
    await _get_owned_sandbox_home(db, user_uuid, sandbox_id)

    version_row = await db.scalar(
        select(SandboxHomeSyncVersion).where(
            SandboxHomeSyncVersion.sandbox_id == sandbox_id,
            SandboxHomeSyncVersion.owner_id == owner_id,
        )
    )
    current_version = int(version_row.version) if version_row is not None else 0

    rows = (
        await db.execute(
            select(SandboxHomeChange)
            .where(
                SandboxHomeChange.sandbox_id == sandbox_id,
                SandboxHomeChange.owner_id == owner_id,
                SandboxHomeChange.seq > cursor,
            )
            .order_by(SandboxHomeChange.seq.asc())
            .limit(limit + 1)
        )
    ).scalars().all()

    has_more = len(rows) > limit
    page = rows[:limit]
    changes = [
        {
            "seq": int(r.seq),
            "version": int(r.version),
            "op": r.op,
            "path": r.rel_path,
            "size_bytes": int(r.size_bytes),
            "sha256": r.sha256,
            "created_at": r.created_at.isoformat(),
        }
        for r in page
    ]
    next_cursor = str(page[-1].seq) if has_more and page else None
    return JSONResponse(
        {
            "current_version": current_version,
            "changes": changes,
            "next_cursor": next_cursor,
        }
    )


@router.post("/v1/sandbox-homes/{sandbox_id}/sync/commit")
async def commit_sync_ops(
    sandbox_id: str,
    payload: HomeSyncCommitRequest,
    owner_id: str = Depends(require_sandbox_owner),
    db: AsyncSession = Depends(get_db),
) -> JSONResponse:
    """Atomically commit Home Sync ops with optimistic `base_version` check."""
    user_uuid = _parse_owner_uuid(owner_id)
    await _get_owned_sandbox_home(db, user_uuid, sandbox_id)

    validated_ops: list[tuple[str, str, int, str | None]] = []
    incoming_bytes = 0
    for op in payload.ops:
        rel_path = validate_sync_rel_path(op.path)
        if op.op == "upsert":
            if op.sha256 is None or not _SHA256_RE.fullmatch(op.sha256):
                raise SandboxContractError(
                    status.HTTP_400_BAD_REQUEST,
                    "invalid_sha256",
                    "Upsert ops require a 64-character lowercase hex sha256",
                )
            incoming_bytes += op.size_bytes
            validated_ops.append((op.op, rel_path, op.size_bytes, op.sha256))
        else:
            validated_ops.append((op.op, rel_path, 0, None))

    # Enforce owner quota before mutating sync state.
    if incoming_bytes > 0:
        user = await db.scalar(
            select(User)
            .where(User.id == user_uuid)
            .with_for_update()
            .execution_options(populate_existing=True)
        )
        if user is None:
            raise SandboxContractError(status.HTTP_404_NOT_FOUND, "not_found", "Owner not found")
        blob_used = int(
            await db.scalar(
                select(func.coalesce(func.sum(SandboxBlob.size_bytes), 0)).where(
                    SandboxBlob.owner_id == owner_id
                )
            )
            or 0
        )
        used_bytes = int(user.storage_used_bytes) + blob_used
        quota_bytes = int(user.storage_quota_bytes)
        if used_bytes + incoming_bytes > quota_bytes:
            return JSONResponse(
                status_code=status.HTTP_507_INSUFFICIENT_STORAGE,
                content={
                    "code": "quota_exceeded",
                    "message": "Storage quota exceeded",
                    "used_bytes": used_bytes,
                    "quota_bytes": quota_bytes,
                },
            )

    next_version = payload.base_version + 1
    existing_ver = await db.scalar(
        select(SandboxHomeSyncVersion).where(SandboxHomeSyncVersion.sandbox_id == sandbox_id)
    )

    if existing_ver is None:
        if payload.base_version != 0:
            return JSONResponse(
                status_code=status.HTTP_409_CONFLICT,
                content={
                    "code": "version_conflict",
                    "message": "Base version does not match current version",
                    "current_version": 0,
                },
            )
        ver_row = SandboxHomeSyncVersion(
            sandbox_id=sandbox_id,
            owner_id=owner_id,
            version=next_version,
        )
        db.add(ver_row)
    else:
        if existing_ver.owner_id != owner_id:
            raise SandboxContractError(
                status.HTTP_404_NOT_FOUND, "not_found", "sandbox_home folder not found"
            )
        result = await db.execute(
            update(SandboxHomeSyncVersion)
            .where(
                SandboxHomeSyncVersion.sandbox_id == sandbox_id,
                SandboxHomeSyncVersion.owner_id == owner_id,
                SandboxHomeSyncVersion.version == payload.base_version,
            )
            .values(version=next_version, updated_at=utcnow())
        )
        if result.rowcount != 1:
            await db.rollback()
            actual = await db.scalar(
                select(SandboxHomeSyncVersion.version).where(
                    SandboxHomeSyncVersion.sandbox_id == sandbox_id
                )
            )
            return JSONResponse(
                status_code=status.HTTP_409_CONFLICT,
                content={
                    "code": "version_conflict",
                    "message": "Base version does not match current version",
                    "current_version": int(actual or 0),
                },
            )

    for op_kind, rel_path, size_bytes, sha256 in validated_ops:
        db.add(
            SandboxHomeChange(
                sandbox_id=sandbox_id,
                owner_id=owner_id,
                version=next_version,
                rel_path=rel_path,
                op=op_kind,
                size_bytes=size_bytes,
                sha256=sha256,
            )
        )

    try:
        await db.commit()
    except IntegrityError:
        await db.rollback()
        actual = await db.scalar(
            select(SandboxHomeSyncVersion.version).where(
                SandboxHomeSyncVersion.sandbox_id == sandbox_id
            )
        )
        return JSONResponse(
            status_code=status.HTTP_409_CONFLICT,
            content={
                "code": "version_conflict",
                "message": "Concurrent sync commit detected",
                "current_version": int(actual or 0),
            },
        )

    return JSONResponse({"version": next_version, "applied": len(validated_ops)})
