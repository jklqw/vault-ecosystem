"""Tests for Strata Contract A.2 KeyProvider endpoint (`POST /v1/keys:derive`, H013)."""

from __future__ import annotations

import base64

import pytest

from app.core.config import settings
from tests.test_security import make_user

SERVICE_TOKEN = "test-key-provider-service-token-4455"
MASTER_KEY_HEX = "0123456789abcdef" * 4  # 32 bytes (64 hex chars)
MASTER_KEY_B64 = base64.b64encode(bytes.fromhex(MASTER_KEY_HEX)).decode("ascii")


def _hdrs(token: str = SERVICE_TOKEN) -> dict[str, str]:
    return {"Authorization": f"Bearer {token}"}


async def test_derive_key_determinism_and_domain_separation(client, monkeypatch):
    monkeypatch.setattr(settings, "DRIVE_SANDBOX_SERVICE_TOKEN", SERVICE_TOKEN)
    monkeypatch.setattr(settings, "DRIVE_KEY_DERIVATION_MASTER_KEY", MASTER_KEY_HEX)

    r1 = await client.post(
        "/v1/keys:derive",
        headers=_hdrs(),
        json={"owner_id": "owner-a", "purpose": "owner", "key_version": None},
    )
    assert r1.status_code == 200
    assert r1.headers["cache-control"] == "no-store"
    b1 = r1.json()
    assert b1["key_version"] == 1
    assert b1["key_id"].startswith("drive-v1-")
    assert len(base64.b64decode(b1["key"])) == 32
    assert MASTER_KEY_HEX not in r1.text

    # Identical inputs -> identical output.
    r2 = await client.post(
        "/v1/keys:derive",
        headers=_hdrs(),
        json={"owner_id": "owner-a", "purpose": "owner", "key_version": 1},
    )
    assert r2.json() == b1

    # Base64 representation of same 32-byte master key produces identical derived key.
    monkeypatch.setattr(settings, "DRIVE_KEY_DERIVATION_MASTER_KEY", MASTER_KEY_B64)
    r_b64 = await client.post(
        "/v1/keys:derive",
        headers=_hdrs(),
        json={"owner_id": "owner-a", "purpose": "owner", "key_version": 1},
    )
    assert r_b64.json() == b1

    # Different owner_id -> different key.
    r_owner = await client.post(
        "/v1/keys:derive",
        headers=_hdrs(),
        json={"owner_id": "owner-b", "purpose": "owner", "key_version": 1},
    )
    assert r_owner.json()["key"] != b1["key"]

    # Different purpose -> different key.
    r_purpose = await client.post(
        "/v1/keys:derive",
        headers=_hdrs(),
        json={"owner_id": "owner-a", "purpose": "chunk", "key_version": 1},
    )
    assert r_purpose.json()["key"] != b1["key"]

    # Different key_version -> different key.
    r_ver = await client.post(
        "/v1/keys:derive",
        headers=_hdrs(),
        json={"owner_id": "owner-a", "purpose": "owner", "key_version": 2},
    )
    assert r_ver.json()["key"] != b1["key"]
    assert r_ver.json()["key_version"] == 2


async def test_derive_key_fail_closed_auth_and_master_key(client, monkeypatch):
    # Unconfigured service token -> 401.
    monkeypatch.setattr(settings, "DRIVE_SANDBOX_SERVICE_TOKEN", "")
    monkeypatch.setattr(settings, "DRIVE_KEY_DERIVATION_MASTER_KEY", MASTER_KEY_HEX)
    assert (
        await client.post(
            "/v1/keys:derive",
            headers=_hdrs("anything"),
            json={"owner_id": "owner-a", "purpose": "owner"},
        )
    ).status_code == 401

    # Normal Drive user JWT CANNOT call /v1/keys:derive.
    monkeypatch.setattr(settings, "DRIVE_SANDBOX_SERVICE_TOKEN", SERVICE_TOKEN)
    user = await make_user(client, "key_user_jwt@example.com")
    assert (
        await client.post(
            "/v1/keys:derive",
            headers=user["headers"],
            json={"owner_id": "owner-a", "purpose": "owner"},
        )
    ).status_code == 401

    # Unconfigured master key -> 503 fail-closed.
    monkeypatch.setattr(settings, "DRIVE_KEY_DERIVATION_MASTER_KEY", "")
    r_unconf = await client.post(
        "/v1/keys:derive",
        headers=_hdrs(),
        json={"owner_id": "owner-a", "purpose": "owner"},
    )
    assert r_unconf.status_code == 503
    assert r_unconf.json()["code"] == "key_provider_unconfigured"

    # Wrong-length master key -> 503 fail-closed without leaking value.
    monkeypatch.setattr(settings, "DRIVE_KEY_DERIVATION_MASTER_KEY", "short-bad-key")
    r_bad = await client.post(
        "/v1/keys:derive",
        headers=_hdrs(),
        json={"owner_id": "owner-a", "purpose": "owner"},
    )
    assert r_bad.status_code == 503
    assert "short-bad-key" not in r_bad.text


@pytest.mark.parametrize(
    "payload",
    [
        {"owner_id": "../admin", "purpose": "owner"},
        {"owner_id": "owner-a", "purpose": "arbitrary"},
        {"owner_id": "owner-a", "purpose": "owner", "key_version": 0},
        {"owner_id": "owner-a", "purpose": "owner", "key_version": -3},
    ],
)
async def test_derive_key_rejects_invalid_inputs(client, monkeypatch, payload):
    monkeypatch.setattr(settings, "DRIVE_SANDBOX_SERVICE_TOKEN", SERVICE_TOKEN)
    monkeypatch.setattr(settings, "DRIVE_KEY_DERIVATION_MASTER_KEY", MASTER_KEY_HEX)
    resp = await client.post("/v1/keys:derive", headers=_hdrs(), json=payload)
    assert resp.status_code == 400
