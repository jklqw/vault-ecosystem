"""Dedicated negative security tests for sandbox_blobs (H009)."""

from __future__ import annotations

import hashlib

import pytest
from sqlalchemy import select

from app.core.config import settings
from app.core.sandbox_auth import (
    SandboxContractError,
    redact_service_token,
    validate_owner_id,
    verify_service_token,
)
from app.db.session import AsyncSessionLocal
from app.models import AuditLog

TOKEN = "drive-sandbox-secret-token-7e4b2c99"


def _bid(seed: bytes) -> str:
    return hashlib.sha256(seed).hexdigest()


def _hdrs(owner: str, token: str = TOKEN) -> dict[str, str]:
    return {"Authorization": f"Bearer {token}", "X-Strata-Owner": owner}


def test_constant_time_token_verifier_and_redaction(monkeypatch):
    monkeypatch.setattr(settings, "DRIVE_SANDBOX_SERVICE_TOKEN", TOKEN)
    assert verify_service_token(TOKEN, TOKEN) is True
    assert verify_service_token(TOKEN, "") is False
    assert verify_service_token("", TOKEN) is False
    assert verify_service_token("short", TOKEN) is False
    assert verify_service_token(TOKEN + "x", TOKEN) is False
    assert verify_service_token(TOKEN[:-1] + "0", TOKEN) is False

    leaked = f"auth failed for Bearer {TOKEN} raw={TOKEN}"
    redacted = redact_service_token(leaked)
    assert TOKEN not in redacted
    assert "[redacted]" in redacted

    for raw in ["a\x00b", "a\nb", "a\rb", "a\x7fb"]:
        with pytest.raises(SandboxContractError):
            validate_owner_id(raw)


async def test_fail_closed_when_service_token_unconfigured(client, monkeypatch):
    monkeypatch.setattr(settings, "DRIVE_SANDBOX_SERVICE_TOKEN", "")
    bid = _bid(b"x")
    resp = await client.get(f"/v1/blobs/{bid}", headers=_hdrs("owner-a", token="anything"))
    assert resp.status_code == 401
    assert resp.json()["code"] == "unauthorized"


@pytest.mark.parametrize(
    "auth_header",
    [None, "", "Basic abcdef", "Bearer ", f"Bearer {TOKEN}-wrong"],
)
async def test_rejects_missing_or_invalid_bearer_token_without_leaking(
    client, monkeypatch, auth_header
):
    monkeypatch.setattr(settings, "DRIVE_SANDBOX_SERVICE_TOKEN", TOKEN)
    headers = {"X-Strata-Owner": "owner-a"}
    if auth_header is not None:
        headers["Authorization"] = auth_header

    resp = await client.get("/v1/blobs:usage", headers=headers)
    assert resp.status_code == 401
    assert resp.json()["code"] == "unauthorized"
    assert TOKEN not in resp.text

    # Confirm audit log never stores raw candidate token.
    async with AsyncSessionLocal() as db:
        logs = (
            await db.execute(
                select(AuditLog).where(AuditLog.action == "SANDBOX_SERVICE_AUTH_DENIED")
            )
        ).scalars().all()
        assert len(logs) >= 1
        assert TOKEN not in str(logs[-1].details)


@pytest.mark.parametrize(
    "bad_owner",
    ["", "   ", "../admin", "a/b", "a\\b", ".", "..", "a..b", "a" * 129],
)
async def test_rejects_malformed_owner_header(client, monkeypatch, bad_owner):
    monkeypatch.setattr(settings, "DRIVE_SANDBOX_SERVICE_TOKEN", TOKEN)
    resp = await client.get(
        "/v1/blobs:usage",
        headers={"Authorization": f"Bearer {TOKEN}", "X-Strata-Owner": bad_owner},
    )
    assert resp.status_code == 400
    assert resp.json()["code"] == "invalid_owner"


@pytest.mark.parametrize(
    "bad_id",
    [
        "A" * 64,  # uppercase
        "a" * 63,  # too short
        "a" * 65,  # too long
        "z" * 64,  # non-hex
        "not-a-hash",
    ],
)
async def test_rejects_invalid_blob_id(client, monkeypatch, bad_id):
    monkeypatch.setattr(settings, "DRIVE_SANDBOX_SERVICE_TOKEN", TOKEN)
    resp = await client.get(f"/v1/blobs/{bad_id}", headers=_hdrs("owner-a"))
    assert resp.status_code == 400
    assert resp.json()["code"] == "invalid_blob_id"

    chk = await client.post("/v1/blobs:check", headers=_hdrs("owner-a"), json={"ids": [bad_id]})
    assert chk.status_code == 400
    assert chk.json()["code"] == "invalid_blob_id"


async def test_rejects_traversal_blob_id_and_bad_list_params(client, monkeypatch):
    monkeypatch.setattr(settings, "DRIVE_SANDBOX_SERVICE_TOKEN", TOKEN)
    for path in ["/v1/blobs/..%2fetc%2fpasswd", "/v1/blobs/%2e%2e"]:
        resp = await client.get(path, headers=_hdrs("owner-a"))
        assert resp.status_code in (400, 404)

    bad_prefix = await client.get("/v1/blobs?prefix=../", headers=_hdrs("owner-a"))
    assert bad_prefix.status_code == 400
    assert bad_prefix.json()["code"] == "invalid_query"

    bad_cursor = await client.get("/v1/blobs?cursor=UPPER", headers=_hdrs("owner-a"))
    assert bad_cursor.status_code == 400
    assert bad_cursor.json()["code"] == "invalid_query"


async def test_cross_owner_zero_dedupe_isolation(client, monkeypatch):
    monkeypatch.setattr(settings, "DRIVE_SANDBOX_SERVICE_TOKEN", TOKEN)
    data_a = b"owner-a-secret-encrypted-block"
    data_b = b"owner-b-different-size-block-123456"
    bid = _bid(data_a)

    # Owner A uploads blob X.
    put_a = await client.put(f"/v1/blobs/{bid}", headers=_hdrs("owner-a"), content=data_a)
    assert put_a.status_code == 201

    # Owner B cannot detect, HEAD, GET, list, or see A's usage.
    assert (
        await client.post("/v1/blobs:check", headers=_hdrs("owner-b"), json={"ids": [bid]})
    ).json() == {"missing": [bid]}
    assert (await client.head(f"/v1/blobs/{bid}", headers=_hdrs("owner-b"))).status_code == 404
    assert (await client.get(f"/v1/blobs/{bid}", headers=_hdrs("owner-b"))).status_code == 404
    assert (await client.get("/v1/blobs", headers=_hdrs("owner-b"))).json() == {
        "ids": [],
        "next": "",
    }
    assert (await client.get("/v1/blobs:usage", headers=_hdrs("owner-b"))).json() == {
        "bytes": 0,
        "count": 0,
    }

    # Owner B calling DELETE on X leaves Owner A's blob untouched.
    assert (await client.delete(f"/v1/blobs/{bid}", headers=_hdrs("owner-b"))).status_code == 204
    assert (await client.get(f"/v1/blobs/{bid}", headers=_hdrs("owner-a"))).content == data_a

    # Owner B PUT with same content succeeds in B's own isolated shard (zero cross-owner dedupe).
    put_b = await client.put(f"/v1/blobs/{bid}", headers=_hdrs("owner-b"), content=data_a)
    assert put_b.status_code == 201
    bid_b = _bid(data_b)
    assert (await client.put(f"/v1/blobs/{bid_b}", headers=_hdrs("owner-b"), content=data_b)).status_code == 201

    assert (await client.get(f"/v1/blobs/{bid}", headers=_hdrs("owner-a"))).content == data_a
    assert (await client.get(f"/v1/blobs/{bid_b}", headers=_hdrs("owner-b"))).content == data_b
    assert (await client.get("/v1/blobs:usage", headers=_hdrs("owner-a"))).json() == {
        "bytes": len(data_a),
        "count": 1,
    }
    assert (await client.get("/v1/blobs:usage", headers=_hdrs("owner-b"))).json() == {
        "bytes": len(data_a) + len(data_b),
        "count": 2,
    }


async def test_put_blob_x_ciphertext_sha256_header_contract(client, monkeypatch):
    monkeypatch.setattr(settings, "DRIVE_SANDBOX_SERVICE_TOKEN", TOKEN)
    body = b"strata-keyed-hmac-convergent-ciphertext"
    body_sha = hashlib.sha256(body).hexdigest()
    hmac_blob_id = hashlib.sha256(b"keyed-hmac-id:" + body).hexdigest()
    assert hmac_blob_id != body_sha

    # Absent header with non-content-addressed ID falls back to sha256(body)==blob_id -> 422.
    no_hdr = await client.put(
        f"/v1/blobs/{hmac_blob_id}",
        headers=_hdrs("owner-c"),
        content=body,
    )
    assert no_hdr.status_code == 422
    assert no_hdr.json()["code"] == "hash_mismatch"

    # Mismatched X-Ciphertext-SHA256 header -> 422.
    bad_hdr = await client.put(
        f"/v1/blobs/{hmac_blob_id}",
        headers={**_hdrs("owner-c"), "X-Ciphertext-SHA256": "0" * 64},
        content=body,
    )
    assert bad_hdr.status_code == 422
    assert bad_hdr.json()["code"] == "hash_mismatch"

    # Matching X-Ciphertext-SHA256 allows keyed HMAC IDs (strata STRB v2/v3).
    ok_hdr = await client.put(
        f"/v1/blobs/{hmac_blob_id}",
        headers={**_hdrs("owner-c"), "X-Ciphertext-SHA256": body_sha},
        content=body,
    )
    assert ok_hdr.status_code == 201
    assert (await client.get(f"/v1/blobs/{hmac_blob_id}", headers=_hdrs("owner-c"))).content == body

    # Absent header with sha256(body)==blob_id continues to succeed.
    ok_fallback = await client.put(
        f"/v1/blobs/{body_sha}",
        headers=_hdrs("owner-c"),
        content=body,
    )
    assert ok_fallback.status_code == 201
