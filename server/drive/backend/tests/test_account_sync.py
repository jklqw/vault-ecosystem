"""Tests for passwordless unified Hearth <-> Drive internal account sync."""

from __future__ import annotations

import hashlib
import hmac
import json

import pytest
from httpx import AsyncClient

from app.core.config import settings
from app.services.hearth_account_sync import build_signed_sync_payload


@pytest.mark.asyncio
async def test_internal_user_sync_fail_closed_and_passwordless(client: AsyncClient, monkeypatch) -> None:
    token = "test-drive-sync-token-1234567890"
    monkeypatch.setattr(settings, "DRIVE_SANDBOX_SERVICE_TOKEN", token)

    # Missing/wrong token -> 401
    r_no_auth = await client.post(
        "/v1/users/sync",
        json={"email": "sync1@example.com", "full_name": "Sync One"},
    )
    assert r_no_auth.status_code == 401

    r_bad_auth = await client.post(
        "/v1/users/sync",
        headers={"Authorization": "Bearer wrong-token"},
        json={"email": "sync1@example.com", "full_name": "Sync One"},
    )
    assert r_bad_auth.status_code == 401

    # Plaintext password field is rejected (extra="forbid")
    r_pw = await client.post(
        "/v1/users/sync",
        headers={"Authorization": f"Bearer {token}"},
        json={"email": "sync1@example.com", "full_name": "Sync One", "password": "Str0ng!Password123"},
    )
    assert r_pw.status_code == 422

    # Valid service token -> creates passwordless profile (201)
    r_create = await client.post(
        "/v1/users/sync",
        headers={"Authorization": f"Bearer {token}"},
        json={"email": "sync1@example.com", "full_name": "Sync One", "is_active": True},
    )
    assert r_create.status_code == 201
    body = r_create.json()
    assert body["email"] == "sync1@example.com"
    assert body["full_name"] == "Sync One"
    assert body["is_active"] is True
    assert body["created"] is True

    # Subsequent sync updates name & active state (200, created=False)
    r_update = await client.post(
        "/v1/users/sync",
        headers={"Authorization": f"Bearer {token}"},
        json={"email": "sync1@example.com", "full_name": "Sync Updated", "is_active": False},
    )
    assert r_update.status_code == 200
    assert r_update.json()["created"] is False
    assert r_update.json()["full_name"] == "Sync Updated"
    assert r_update.json()["is_active"] is False


@pytest.mark.asyncio
async def test_drive_register_triggers_passwordless_hearth_sync(client: AsyncClient, monkeypatch) -> None:
    calls: list[dict] = []

    async def fake_sync(
        *,
        email: str,
        full_name: str,
        user_id: str | None = None,
        is_active: bool = True,
        event: str = "account.upsert",
    ) -> bool:
        calls.append({"email": email, "full_name": full_name, "has_user_id": bool(user_id), "event": event})
        return True

    monkeypatch.setattr("app.api.v1.auth.sync_account_to_hearth", fake_sync)

    r = await client.post(
        "/api/v1/auth/register",
        json={
            "email": "drive-origin@example.com",
            "full_name": "Drive Origin",
            "password": "Str0ng!Password789",
        },
    )
    assert r.status_code == 201
    assert calls == [
        {
            "email": "drive-origin@example.com",
            "full_name": "Drive Origin",
            "has_user_id": True,
            "event": "account.upsert",
        }
    ]


def test_signed_sync_payload_contains_no_password_and_verifies_hmac() -> None:
    raw_body, headers = build_signed_sync_payload(
        email="alice@example.com",
        full_name="Alice",
        user_id="user-uuid-123",
        service_token="svc-secret-key",
        timestamp="2026-12-31T22:00:00Z",
    )
    parsed = json.loads(raw_body.decode("utf-8"))
    assert "password" not in parsed
    assert parsed["event"] == "account.upsert"
    assert parsed["driveUserId"] == "user-uuid-123"
    expected_mac = hmac.new(
        b"svc-secret-key",
        b"2026-12-31T22:00:00Z." + raw_body,
        hashlib.sha256,
    ).hexdigest()
    assert headers["X-Sync-Signature"] == f"sha256={expected_mac}"
