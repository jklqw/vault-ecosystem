"""Internal service API for binding/unlocking root `sandbox_home` folders (H010)."""

from __future__ import annotations

import uuid

from fastapi import APIRouter, Depends, status
from pydantic import BaseModel, Field
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.sandbox_auth import (
    SandboxContractError,
    require_sandbox_owner,
    require_sandbox_service_token,
)
from app.db.session import get_db
from app.models import Folder
from app.schemas.common import validate_display_name
from app.schemas.folder import FolderResponse

router = APIRouter(
    tags=["sandbox-homes"],
    dependencies=[Depends(require_sandbox_service_token)],
)


class SandboxHomeBindRequest(BaseModel):
    container_name: str = Field(min_length=1, max_length=150)
    sandbox_id: str = Field(min_length=1, max_length=128)


@router.post("/v1/sandbox-homes", response_model=FolderResponse, status_code=status.HTTP_201_CREATED)
async def bind_sandbox_home(
    payload: SandboxHomeBindRequest,
    owner_id: str = Depends(require_sandbox_owner),
    db: AsyncSession = Depends(get_db),
) -> Folder:
    """Create (or return existing) locked root `<container_name>/` folder."""
    try:
        user_uuid = uuid.UUID(owner_id)
    except ValueError as exc:
        raise SandboxContractError(
            status.HTTP_400_BAD_REQUEST, "invalid_owner", "Owner ID must be a valid user UUID"
        ) from exc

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
    try:
        user_uuid = uuid.UUID(owner_id)
    except ValueError as exc:
        raise SandboxContractError(
            status.HTTP_400_BAD_REQUEST, "invalid_owner", "Owner ID must be a valid user UUID"
        ) from exc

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
