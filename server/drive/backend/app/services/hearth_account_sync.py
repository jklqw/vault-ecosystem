"""Passwordless Drive -> Hearth account sync helper (never forwards passwords).

Sends a signed profile/lifecycle event authenticated with `Authorization: Bearer`
plus `X-Sync-Timestamp` and `X-Sync-Signature` (HMAC-SHA256 over
`"{timestamp}.{canonical_json_body}"` keyed by `DRIVE_SANDBOX_SERVICE_TOKEN`).
"""

from __future__ import annotations

import hashlib
import hmac
import json
import logging
from datetime import datetime, timezone

import httpx

from app.core.config import settings

logger = logging.getLogger(__name__)


def build_signed_sync_payload(
    *,
    email: str,
    full_name: str,
    user_id: str | None = None,
    is_active: bool = True,
    event: str = "account.upsert",
    service_token: str,
    timestamp: str | None = None,
) -> tuple[bytes, dict[str, str]]:
    ts = timestamp or datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    body_obj = {
        "event": event,
        "email": email,
        "displayName": full_name,
        "isActive": is_active,
        **({"driveUserId": user_id} if user_id else {}),
    }
    raw_body = json.dumps(body_obj, separators=(",", ":"), sort_keys=True).encode("utf-8")
    mac = hmac.new(
        service_token.encode("utf-8"),
        f"{ts}.".encode("utf-8") + raw_body,
        hashlib.sha256,
    ).hexdigest()
    headers = {
        "Authorization": f"Bearer {service_token}",
        "Content-Type": "application/json",
        "X-Sync-Timestamp": ts,
        "X-Sync-Signature": f"sha256={mac}",
    }
    return raw_body, headers


async def sync_account_to_hearth(
    *,
    email: str,
    full_name: str,
    user_id: str | None = None,
    is_active: bool = True,
    event: str = "account.upsert",
) -> bool:
    base_url = settings.HEARTH_API_URL.rstrip("/")
    token = settings.DRIVE_SANDBOX_SERVICE_TOKEN.strip()
    if not base_url or not token:
        return False
    raw_body, headers = build_signed_sync_payload(
        email=email,
        full_name=full_name,
        user_id=user_id,
        is_active=is_active,
        event=event,
        service_token=token,
    )
    try:
        async with httpx.AsyncClient(timeout=3.0) as client:
            res = await client.post(
                f"{base_url}/internal/users/sync",
                headers=headers,
                content=raw_body,
            )
            if res.status_code >= 400:
                logger.warning("hearth account sync returned status=%s", res.status_code)
                return False
            return True
    except httpx.HTTPError:
        logger.warning("hearth account sync unreachable")
        return False
