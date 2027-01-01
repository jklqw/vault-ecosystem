"""Internal passwordless service-authenticated user sync endpoint (Hearth -> Drive).

Protected strictly by `require_sandbox_service_token` (constant-time SHA-256
compare against DRIVE_SANDBOX_SERVICE_TOKEN, fail-closed if unset).
Never accepts or overwrites plaintext passwords.
"""

from __future__ import annotations

import secrets

from fastapi import APIRouter, Depends, Request, Response, status
from pydantic import BaseModel, ConfigDict, EmailStr, Field
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.config import settings
from app.core.sandbox_auth import require_sandbox_service_token
from app.core.security import hash_password, normalize_email
from app.db.session import get_db
from app.models import User, UserRole
from app.services.audit_service import client_ip, log_event

router = APIRouter(prefix="/v1/users", tags=["internal-users"])


class SyncUserRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    email: EmailStr
    full_name: str = Field(min_length=1, max_length=255)
    is_active: bool = True


class SyncUserResponse(BaseModel):
    id: str
    email: str
    full_name: str
    is_active: bool
    created: bool


@router.post(
    "/sync",
    response_model=SyncUserResponse,
    dependencies=[Depends(require_sandbox_service_token)],
)
async def sync_user(
    payload: SyncUserRequest,
    request: Request,
    response: Response,
    db: AsyncSession = Depends(get_db),
) -> SyncUserResponse:
    email = normalize_email(payload.email)
    existing = await db.scalar(select(User).where(User.email == email))

    if existing is not None:
        existing.full_name = payload.full_name.strip() or existing.full_name
        existing.is_active = payload.is_active
        await log_event(
            db,
            action="USER_SYNCED_FROM_HEARTH",
            resource_type="user",
            resource_id=str(existing.id),
            user_id=existing.id,
            ip_address=client_ip(request),
            details={"created": False, "is_active": existing.is_active},
        )
        await db.commit()
        response.status_code = status.HTTP_200_OK
        return SyncUserResponse(
            id=str(existing.id),
            email=existing.email,
            full_name=existing.full_name,
            is_active=existing.is_active,
            created=False,
        )

    # New SSO-provisioned account gets a random high-entropy unusable password.
    user = User(
        email=email,
        full_name=payload.full_name.strip() or email.split("@")[0],
        password_hash=hash_password(secrets.token_urlsafe(48)),
        role=UserRole.USER,
        storage_quota_bytes=settings.DEFAULT_USER_QUOTA_BYTES,
        storage_used_bytes=0,
        is_active=payload.is_active,
    )
    db.add(user)
    await db.flush()
    await log_event(
        db,
        action="USER_SYNCED_FROM_HEARTH",
        resource_type="user",
        resource_id=str(user.id),
        user_id=user.id,
        ip_address=client_ip(request),
        details={"created": True, "is_active": user.is_active},
    )
    await db.commit()
    response.status_code = status.HTTP_201_CREATED
    return SyncUserResponse(
        id=str(user.id),
        email=user.email,
        full_name=user.full_name,
        is_active=user.is_active,
        created=True,
    )
