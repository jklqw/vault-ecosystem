"""Tests for Strata Contract A.1 opaque sandbox_blobs endpoints (H008)."""

from __future__ import annotations

import hashlib
import os
import stat

import pytest
from sqlalchemy import select

from app.core.config import settings
from app.db.session import AsyncSessionLocal
from app.models import SandboxBlob, User
from app.services.blob_store import resolve_blob_path

SERVICE_TOKEN = "test-sandbox-service-token-abc123"


@pytest.fixture(autouse=True)
def _configure_service_token(monkeypatch):
    monkeypatch.setattr(settings, "DRIVE_SANDBOX_SERVICE_TOKEN", SERVICE_TOKEN)


def _auth_headers(owner: str) -> dict[str, str]:
    return {"Authorization": f"Bearer {SERVICE_TOKEN}", "X-Strata-Owner": owner}


def _blob_id(seed: bytes) -> str:
    return hashlib.sha256(seed).hexdigest()


async def test_blob_full_crud_and_usage(client):
    owner = "owner-alpha"
    headers = _auth_headers(owner)
    payload = b"\x01\x02\x03opaque-encrypted-chunk" * 16
    bid = _blob_id(payload)

    # Initial usage is zero.
    usage = await client.get("/v1/blobs:usage", headers=headers)
    assert usage.status_code == 200
    assert usage.json() == {"bytes": 0, "count": 0}

    # HEAD and GET miss before PUT.
    assert (await client.head(f"/v1/blobs/{bid}", headers=headers)).status_code == 404
    assert (await client.get(f"/v1/blobs/{bid}", headers=headers)).status_code == 404

    # Check reports missing.
    chk = await client.post("/v1/blobs:check", headers=headers, json={"ids": [bid]})
    assert chk.status_code == 200
    assert chk.json() == {"missing": [bid]}

    # PUT creates blob with mode 0o600.
    put = await client.put(f"/v1/blobs/{bid}", headers=headers, content=payload)
    assert put.status_code == 201
    assert put.json() == {"id": bid, "size_bytes": len(payload)}

    disk_path, _ = resolve_blob_path(owner, bid)
    assert disk_path.is_file()
    assert stat.S_IMODE(os.stat(disk_path).st_mode) == 0o600

    # Idempotent PUT with same size returns 200.
    put2 = await client.put(f"/v1/blobs/{bid}", headers=headers, content=payload)
    assert put2.status_code == 200

    # PUT same ID with mismatched body returns 422 hash_mismatch.
    conflict = await client.put(f"/v1/blobs/{bid}", headers=headers, content=payload + b"extra")
    assert conflict.status_code == 422
    assert conflict.json()["code"] == "hash_mismatch"

    # HEAD / GET / check / usage reflect stored blob.
    head = await client.head(f"/v1/blobs/{bid}", headers=headers)
    assert head.status_code == 200
    assert head.headers["content-length"] == str(len(payload))

    got = await client.get(f"/v1/blobs/{bid}", headers=headers)
    assert got.status_code == 200
    assert got.headers["content-type"] == "application/octet-stream"
    assert got.content == payload

    chk2 = await client.post("/v1/blobs:check", headers=headers, json={"ids": [bid]})
    assert chk2.json() == {"missing": []}

    usage2 = await client.get("/v1/blobs:usage", headers=headers)
    assert usage2.json() == {"bytes": len(payload), "count": 1}

    # DELETE removes DB row and disk object and returns 204.
    deleted = await client.delete(f"/v1/blobs/{bid}", headers=headers)
    assert deleted.status_code == 204
    assert not disk_path.exists()
    assert (await client.delete(f"/v1/blobs/{bid}", headers=headers)).status_code == 204

    usage3 = await client.get("/v1/blobs:usage", headers=headers)
    assert usage3.json() == {"bytes": 0, "count": 0}


async def test_blob_check_max_1000_ids(client):
    headers = _auth_headers("owner-check")
    too_many = [_blob_id(f"b-{i}".encode()) for i in range(1001)]
    resp = await client.post("/v1/blobs:check", headers=headers, json={"ids": too_many})
    assert resp.status_code == 400
    assert resp.json()["code"] == "too_many_ids"


async def test_blob_list_prefix_and_cursor_pagination(client):
    headers = _auth_headers("owner-list")
    items = sorted([(_blob_id(f"item-{i}".encode()), f"item-{i}".encode()) for i in range(5)], key=lambda t: t[0])
    ids = [bid for bid, _ in items]
    for bid, body in items:
        resp = await client.put(f"/v1/blobs/{bid}", headers=headers, content=body)
        assert resp.status_code == 201

    page1 = await client.get("/v1/blobs?limit=2", headers=headers)
    assert page1.status_code == 200
    body1 = page1.json()
    assert body1["ids"] == ids[:2]
    assert body1["next"] == ids[1]

    page2 = await client.get(f"/v1/blobs?limit=2&cursor={body1['next']}", headers=headers)
    body2 = page2.json()
    assert body2["ids"] == ids[2:4]
    assert body2["next"] == ids[3]

    page3 = await client.get(f"/v1/blobs?limit=2&cursor={body2['next']}", headers=headers)
    body3 = page3.json()
    assert body3["ids"] == ids[4:]
    assert body3["next"] == ""

    prefixed = await client.get(f"/v1/blobs?prefix={ids[0][:4]}", headers=headers)
    assert ids[0] in prefixed.json()["ids"]


async def test_blob_rejects_over_16mib_with_413(client, monkeypatch):
    monkeypatch.setattr(settings, "SANDBOX_BLOB_MAX_BYTES", 1024)
    headers = _auth_headers("owner-big")
    bid = _blob_id(b"big")

    resp = await client.put(f"/v1/blobs/{bid}", headers=headers, content=b"a" * 1025)
    assert resp.status_code == 413
    assert resp.json()["code"] == "payload_too_large"

    # Confirm nothing persisted.
    async with AsyncSessionLocal() as db:
        row = await db.scalar(select(SandboxBlob).where(SandboxBlob.blob_id == bid))
        assert row is None


async def test_blob_enforces_owner_quota_with_507(client):
    # Register a real Drive user with a small quota.
    reg = await client.post(
        "/api/v1/auth/register",
        json={"email": "quota_blob@example.com", "full_name": "Quota User", "password": "StrongPass!123"},
    )
    assert reg.status_code == 201
    user_id = reg.json()["id"]

    async with AsyncSessionLocal() as db:
        user = await db.scalar(select(User).where(User.email == "quota_blob@example.com"))
        assert user is not None
        user.storage_quota_bytes = 100
        await db.commit()

    headers = _auth_headers(user_id)
    body1 = b"a" * 80
    body2 = b"b" * 30
    b1 = _blob_id(body1)
    b2 = _blob_id(body2)

    assert (await client.put(f"/v1/blobs/{b1}", headers=headers, content=body1)).status_code == 201
    resp = await client.put(f"/v1/blobs/{b2}", headers=headers, content=body2)
    assert resp.status_code == 507
    body = resp.json()
    assert body["code"] == "quota_exceeded"
    assert body["used_bytes"] == 80
    assert body["quota_bytes"] == 100
