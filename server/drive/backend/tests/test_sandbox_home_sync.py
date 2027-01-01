"""Tests for Home Sync API atomic base_version commits and change feed (H012)."""

from __future__ import annotations

import hashlib

import pytest
from sqlalchemy import select

from app.core.config import settings
from app.db.session import AsyncSessionLocal
from app.models import User

TOKEN = "test-home-sync-service-token-123"


def _sha(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def _hdrs(owner_id: str, token: str = TOKEN) -> dict[str, str]:
    return {"Authorization": f"Bearer {token}", "X-Strata-Owner": owner_id}


async def _setup_home(client, email: str, sandbox_id: str = "sbx_sync_1") -> tuple[str, str]:
    reg = await client.post(
        "/api/v1/auth/register",
        json={"email": email, "full_name": "Sync User", "password": "StrongPass!123"},
    )
    assert reg.status_code == 201
    user_id = reg.json()["id"]
    home = await client.post(
        "/v1/sandbox-homes",
        headers=_hdrs(user_id),
        json={"container_name": f"box-{sandbox_id}", "sandbox_id": sandbox_id},
    )
    assert home.status_code == 201
    return user_id, home.json()["id"]


async def test_sync_commit_versions_conflict_and_change_feed(client, monkeypatch):
    monkeypatch.setattr(settings, "DRIVE_SANDBOX_SERVICE_TOKEN", TOKEN)
    user_id, _ = await _setup_home(client, "sync1@example.com")

    # Empty initial feed has version 0.
    empty = await client.get("/v1/sandbox-homes/sbx_sync_1/sync/changes", headers=_hdrs(user_id))
    assert empty.status_code == 200
    assert empty.json() == {"current_version": 0, "changes": [], "next_cursor": None}

    # Commit with stale non-zero base_version before first commit fails with 409.
    bad_init = await client.post(
        "/v1/sandbox-homes/sbx_sync_1/sync/commit",
        headers=_hdrs(user_id),
        json={"base_version": 2, "ops": []},
    )
    assert bad_init.status_code == 409
    assert bad_init.json()["code"] == "version_conflict"
    assert bad_init.json()["current_version"] == 0

    # Initial commit 0 -> 1.
    c1 = await client.post(
        "/v1/sandbox-homes/sbx_sync_1/sync/commit",
        headers=_hdrs(user_id),
        json={
            "base_version": 0,
            "ops": [
                {"op": "upsert", "path": "src/main.py", "size_bytes": 120, "sha256": _sha(b"main")},
                {"op": "upsert", "path": ".bashrc", "size_bytes": 45, "sha256": _sha(b"rc")},
            ],
        },
    )
    assert c1.status_code == 200
    assert c1.json() == {"version": 1, "applied": 2}

    # Stale commit with base_version=0 fails with 409 version_conflict without mutating feed.
    conflict = await client.post(
        "/v1/sandbox-homes/sbx_sync_1/sync/commit",
        headers=_hdrs(user_id),
        json={
            "base_version": 0,
            "ops": [{"op": "upsert", "path": "evil.py", "size_bytes": 1, "sha256": _sha(b"e")}],
        },
    )
    assert conflict.status_code == 409
    assert conflict.json()["code"] == "version_conflict"
    assert conflict.json()["current_version"] == 1

    # Sequential commit 1 -> 2 with delete op.
    c2 = await client.post(
        "/v1/sandbox-homes/sbx_sync_1/sync/commit",
        headers=_hdrs(user_id),
        json={"base_version": 1, "ops": [{"op": "delete", "path": ".bashrc"}]},
    )
    assert c2.status_code == 200
    assert c2.json() == {"version": 2, "applied": 1}

    # Cursor-paginated feed (limit=2 then resume).
    p1 = await client.get(
        "/v1/sandbox-homes/sbx_sync_1/sync/changes?cursor=0&limit=2", headers=_hdrs(user_id)
    )
    assert p1.status_code == 200
    b1 = p1.json()
    assert b1["current_version"] == 2
    assert [ch["path"] for ch in b1["changes"]] == ["src/main.py", ".bashrc"]
    assert b1["next_cursor"] is not None

    p2 = await client.get(
        f"/v1/sandbox-homes/sbx_sync_1/sync/changes?cursor={b1['next_cursor']}&limit=2",
        headers=_hdrs(user_id),
    )
    b2 = p2.json()
    assert [ch["path"] for ch in b2["changes"]] == [".bashrc"]
    assert b2["changes"][0]["op"] == "delete"
    assert b2["next_cursor"] is None


@pytest.mark.parametrize(
    "bad_path",
    ["../escape.py", "/etc/passwd", "a/../../b", "a\\b.py", "src/", "src//a.py", "."],
)
async def test_sync_rejects_traversal_paths(client, monkeypatch, bad_path):
    monkeypatch.setattr(settings, "DRIVE_SANDBOX_SERVICE_TOKEN", TOKEN)
    user_id, _ = await _setup_home(client, f"synctrav_{hash(bad_path) & 0xffff}@example.com", "sbx_t")
    resp = await client.post(
        "/v1/sandbox-homes/sbx_t/sync/commit",
        headers=_hdrs(user_id),
        json={
            "base_version": 0,
            "ops": [{"op": "upsert", "path": bad_path, "size_bytes": 1, "sha256": _sha(b"x")}],
        },
    )
    assert resp.status_code == 400
    assert resp.json()["code"] == "invalid_path"


async def test_sync_rejects_bad_sha256_cross_owner_and_quota(client, monkeypatch):
    monkeypatch.setattr(settings, "DRIVE_SANDBOX_SERVICE_TOKEN", TOKEN)
    owner_a, _ = await _setup_home(client, "sync_a@example.com", "sbx_owned_a")
    owner_b, _ = await _setup_home(client, "sync_b@example.com", "sbx_owned_b")

    # Cross-owner access returns 404.
    assert (
        await client.get("/v1/sandbox-homes/sbx_owned_a/sync/changes", headers=_hdrs(owner_b))
    ).status_code == 404
    assert (
        await client.post(
            "/v1/sandbox-homes/sbx_owned_a/sync/commit",
            headers=_hdrs(owner_b),
            json={"base_version": 0, "ops": []},
        )
    ).status_code == 404

    # Invalid sha256 on upsert fails with 400.
    bad_sha = await client.post(
        "/v1/sandbox-homes/sbx_owned_a/sync/commit",
        headers=_hdrs(owner_a),
        json={
            "base_version": 0,
            "ops": [{"op": "upsert", "path": "a.py", "size_bytes": 10, "sha256": "NOT_HEX"}],
        },
    )
    assert bad_sha.status_code == 400
    assert bad_sha.json()["code"] == "invalid_sha256"

    # Quota check returns 507.
    async with AsyncSessionLocal() as db:
        user = await db.scalar(select(User).where(User.email == "sync_a@example.com"))
        assert user is not None
        user.storage_quota_bytes = 50
        await db.commit()

    over = await client.post(
        "/v1/sandbox-homes/sbx_owned_a/sync/commit",
        headers=_hdrs(owner_a),
        json={
            "base_version": 0,
            "ops": [{"op": "upsert", "path": "big.bin", "size_bytes": 60, "sha256": _sha(b"big")}],
        },
    )
    assert over.status_code == 507
    assert over.json()["code"] == "quota_exceeded"
