"""Dedicated service authentication & owner validation for Strata Contract A.1.

Security properties:
- Fail-closed: denies all requests when DRIVE_SANDBOX_SERVICE_TOKEN is unset/empty.
- Constant-time compare on SHA-256 digests (`hmac.compare_digest`), eliminating
  length and prefix timing side channels.
- Strict X-Strata-Owner validation (no control chars, path separators, traversal, null bytes).
- Zero secret leakage: candidate/expected tokens are never written to responses or audit logs.
"""

from __future__ import annotations

import hashlib
import hmac
import re

from fastapi import Depends, Header, Request, status
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.config import settings
from app.db.session import get_db
from app.services.audit_service import client_ip, log_event

_service_bearer = HTTPBearer(auto_error=False)
_CONTROL_CHARS = re.compile(r"[\x00-\x1f\x7f]")
_HEX_PREFIX_RE = re.compile(r"^[0-9a-f]{0,64}$")
MAX_OWNER_ID_LENGTH = 128


class SandboxContractError(Exception):
    """Structured error rendered as {code, message} for /v1/* contract endpoints."""

    def __init__(self, status_code: int, code: str, message: str) -> None:
        super().__init__(message)
        self.status_code = status_code
        self.code = code
        self.message = message


def verify_service_token(candidate: str, expected: str) -> bool:
    """Verify candidate bearer token against expected in constant time."""
    if not expected or not expected.strip():
        return False
    if not candidate:
        return False
    candidate_digest = hashlib.sha256(candidate.encode("utf-8")).digest()
    expected_digest = hashlib.sha256(expected.encode("utf-8")).digest()
    return hmac.compare_digest(candidate_digest, expected_digest)


def redact_service_token(text: str) -> str:
    """Scrub bearer tokens and configured service token from log/error strings."""
    scrubbed = re.sub(r"Bearer\s+\S+", "Bearer [redacted]", text, flags=re.IGNORECASE)
    configured = settings.DRIVE_SANDBOX_SERVICE_TOKEN
    if configured and len(configured) >= 4:
        scrubbed = scrubbed.replace(configured, "[redacted]")
    return scrubbed


def validate_owner_id(raw: str | None) -> str:
    """Validate X-Strata-Owner header strictly against traversal and control chars."""
    if raw is None or not raw or not raw.strip():
        raise SandboxContractError(
            status.HTTP_400_BAD_REQUEST, "invalid_owner", "Missing X-Strata-Owner header"
        )
    if len(raw) > MAX_OWNER_ID_LENGTH:
        raise SandboxContractError(
            status.HTTP_400_BAD_REQUEST, "invalid_owner", "X-Strata-Owner exceeds maximum length"
        )
    if _CONTROL_CHARS.search(raw) or "\x00" in raw:
        raise SandboxContractError(
            status.HTTP_400_BAD_REQUEST, "invalid_owner", "Invalid characters in X-Strata-Owner"
        )
    if "/" in raw or "\\" in raw or ".." in raw or raw in {".", ".."}:
        raise SandboxContractError(
            status.HTTP_400_BAD_REQUEST, "invalid_owner", "Invalid X-Strata-Owner header"
        )
    return raw


def validate_hex_cursor_or_prefix(value: str, field_name: str) -> str:
    if not _HEX_PREFIX_RE.fullmatch(value):
        raise SandboxContractError(
            status.HTTP_400_BAD_REQUEST,
            "invalid_query",
            f"Invalid {field_name}: must be lowercase hexadecimal",
        )
    return value


async def require_sandbox_service_token(
    request: Request,
    credentials: HTTPAuthorizationCredentials | None = Depends(_service_bearer),
    db: AsyncSession = Depends(get_db),
) -> None:
    """Fail-closed service bearer auth dependency for all /v1/blobs* routes."""
    expected = settings.DRIVE_SANDBOX_SERVICE_TOKEN
    candidate = (
        credentials.credentials
        if credentials is not None and credentials.scheme.lower() == "bearer"
        else ""
    )
    if not verify_service_token(candidate, expected):
        await log_event(
            db,
            action="SANDBOX_SERVICE_AUTH_DENIED",
            resource_type="sandbox_blobs",
            resource_id=request.url.path[:255],
            ip_address=client_ip(request),
            status="DENIED",
            details={
                "reason": "service_token_unconfigured" if not expected.strip() else "invalid_token",
                "has_auth_header": bool(request.headers.get("authorization")),
            },
            commit=True,
        )
        raise SandboxContractError(
            status.HTTP_401_UNAUTHORIZED,
            "unauthorized",
            "Service authentication failed",
        )


def require_sandbox_owner(
    x_strata_owner: str | None = Header(default=None, alias="X-Strata-Owner"),
) -> str:
    """FastAPI dependency returning a validated X-Strata-Owner string."""
    return validate_owner_id(x_strata_owner)
