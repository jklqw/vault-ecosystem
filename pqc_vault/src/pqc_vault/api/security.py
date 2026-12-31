"""Constant-time API key authentication dependency."""

from __future__ import annotations

import secrets
from fastapi import Depends, HTTPException, Security, status
from fastapi.security import APIKeyHeader

from .config import APISettings, get_settings

api_key_header = APIKeyHeader(name="X-API-Key", auto_error=False)


def verify_api_key(
    provided_key: str | None = Security(api_key_header),
    settings: APISettings = Depends(get_settings),
) -> None:
    """Enforce X-API-Key header when PQC_VAULT_API_KEY is configured."""
    if not settings.api_key:
        # Development mode (no API key configured)
        return

    if not provided_key or not secrets.compare_digest(provided_key, settings.api_key):
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Invalid or missing X-API-Key header.",
        )
