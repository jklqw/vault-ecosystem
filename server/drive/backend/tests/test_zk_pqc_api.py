"""Phase 2 tests: ZK Vault Bootstrap, ZK Blobs, Hybrid PQC Server Signatures, and Audit Fixes."""

from __future__ import annotations

import hashlib
import json
import struct
import time
from pathlib import Path

import pytest
from cryptography.hazmat.primitives.asymmetric import mldsa
from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PublicKey
from httpx import AsyncClient

from app.core.config import settings
from app.core.token_store import TokenRevocationStore
from app.services.server_signer import (
    DOMAIN_SIG,
    MAGIC_BYTES,
    PROTOCOL_VERSION,
    SERVER_SIG_ALG,
    HybridServerSigner,
    b64url_decode,
    b64url_encode,
    set_server_signer_for_tests,
)

KAT_PATH = Path(__file__).resolve().parents[4] / "shared" / "pqc-kat-vectors.json"


async def _register_and_login(client: AsyncClient, email: str, password: str = "Str0ng!Password123") -> dict[str, str]:
    r_reg = await client.post(
        "/api/v1/auth/register",
        json={"email": email, "full_name": email.split("@")[0], "password": password},
    )
    assert r_reg.status_code == 201
    r_login = await client.post("/api/v1/auth/login", json={"email": email, "password": password})
    assert r_login.status_code == 200
    return {"Authorization": f"Bearer {r_login.json()['access_token']}"}


def _verify_hybrid_http_signature(
    method: str,
    path_with_query: str,
    body: bytes,
    headers: dict[str, str],
    pub_payload: dict[str, str],
) -> bool:
    lower = {k.lower(): v for k, v in headers.items()}
    assert lower.get("x-server-alg") == SERVER_SIG_ALG
    ts = lower["x-server-timestamp"]
    sig_raw = b64url_decode(lower["x-server-signature"])
    assert len(sig_raw) == 4700
    assert sig_raw[:4] == MAGIC_BYTES
    ver, len_ed, len_pq = struct.unpack(">BHH", sig_raw[4:9])
    assert ver == PROTOCOL_VERSION and len(sig_raw) == 9 + len_ed + len_pq
    sig_ed = sig_raw[9 : 9 + len_ed]
    sig_pq = sig_raw[9 + len_ed :]

    body_sha = hashlib.sha256(body).hexdigest()
    canonical = f"{method.upper()}|{path_with_query}|{ts}|{body_sha}".encode("utf-8")
    digest = DOMAIN_SIG + hashlib.sha3_512(canonical).digest()

    ed_pub = Ed25519PublicKey.from_public_bytes(b64url_decode(pub_payload["ed25519PublicKey"]))
    ed_pub.verify(sig_ed, digest)
    pq_pub = mldsa.MLDSA87PublicKey.from_public_bytes(b64url_decode(pub_payload["mlDsa87PublicKey"]))
    pq_pub.verify(sig_pq, digest)
    return True


def _sample_bootstrap(vault_id: str = "vault_test_1") -> dict:
    return {
        "schemaVersion": 2,
        "vaultId": vault_id,
        "kdf": {
            "algorithm": "ARGON2ID",
            "memoryKiB": 65536,
            "iterations": 3,
            "parallelism": 1,
            "hashLen": 32,
            "salt": b64url_encode(b"\x01" * 32),
        },
        "wrappedDek": b64url_encode(b"\x02" * 48),
        "wrappedDekNonce": b64url_encode(b"\x03" * 12),
        "recovery": {
            "salt": b64url_encode(b"\x04" * 32),
            "fingerprint": "abcdefghijkl",
            "wrappedDek": b64url_encode(b"\x05" * 48),
            "nonce": b64url_encode(b"\x06" * 12),
        },
        "publicKeys": {
            "encAlg": "ML-KEM-1024+X25519",
            "encKid": "0123456789abcdef",
            "x25519": b64url_encode(b"\x07" * 32),
            "mlKem1024": b64url_encode(b"\x08" * 1568),
            "signAlg": "ML-DSA-87+Ed25519",
            "signKid": "fedcba9876543210",
            "ed25519": b64url_encode(b"\x09" * 32),
            "mlDsa87": b64url_encode(b"\x0a" * 2592),
        },
        "wrappedKeyBundle": b64url_encode(b"\x0b" * 128),
        "wrappedKeyBundleNonce": b64url_encode(b"\x0c" * 12),
    }


@pytest.mark.asyncio
async def test_server_signer_matches_kat_vector_format() -> None:
    kat = json.loads(KAT_PATH.read_text(encoding="utf-8"))
    srv = kat["keys"]["server_sign"]
    signer = HybridServerSigner.from_seeds(
        b64url_decode(srv["ed25519_priv_b64u"]),
        b64url_decode(srv["ml_dsa_87_seed_b64u"]),
    )
    pub = signer.public_key_payload()
    assert pub["alg"] == SERVER_SIG_ALG
    assert pub["kid"] == srv["kid"]
    assert pub["ed25519PublicKey"] == srv["ed25519_pub_b64u"]
    assert pub["mlDsa87PublicKey"] == srv["ml_dsa_87_pub_b64u"]

    http_kat = kat["hybrid_signature"]["http_server_response"]
    body = http_kat["body_utf8"].encode("utf-8")
    headers = signer.sign_response_headers(
        http_kat["method"],
        http_kat["path_with_query"],
        body,
        timestamp=http_kat["headers"]["X-Server-Timestamp"],
    )
    assert _verify_hybrid_http_signature(
        http_kat["method"], http_kat["path_with_query"], body, headers, pub
    )


@pytest.mark.asyncio
async def test_vault_bootstrap_roundtrip_isolation_and_signatures(client: AsyncClient) -> None:
    signer = HybridServerSigner.generate()
    set_server_signer_for_tests(signer)
    try:
        r_pk = await client.get("/api/v1/vault/server-public-key")
        assert r_pk.status_code == 200
        pub = r_pk.json()
        assert pub["alg"] == SERVER_SIG_ALG
        assert _verify_hybrid_http_signature("GET", "/api/v1/vault/server-public-key", r_pk.content, dict(r_pk.headers), pub)

        h1 = await _register_and_login(client, "vault1@example.com")
        h2 = await _register_and_login(client, "vault2@example.com")

        # Empty initially -> 404
        assert (await client.get("/api/v1/vault/bootstrap", headers=h1)).status_code == 404

        # PUT bootstrap with valid SHA-256
        boot = _sample_bootstrap("vault_alice")
        raw = json.dumps(boot).encode("utf-8")
        sha = hashlib.sha256(raw).hexdigest()
        r_put = await client.put(
            "/api/v1/vault/bootstrap",
            content=raw,
            headers={**h1, "Content-Type": "application/json", "X-Ciphertext-SHA256": sha},
        )
        assert r_put.status_code == 201
        etag1 = r_put.headers["ETag"]
        assert _verify_hybrid_http_signature("PUT", "/api/v1/vault/bootstrap", r_put.content, dict(r_put.headers), pub)

        # GET bootstrap returns exact payload + strict CSP + valid hybrid sig
        r_get = await client.get("/api/v1/vault/bootstrap", headers=h1)
        assert r_get.status_code == 200
        assert r_get.json()["vaultId"] == "vault_alice"
        assert r_get.headers["ETag"] == etag1
        assert "default-src 'none'" in r_get.headers["Content-Security-Policy"]
        assert _verify_hybrid_http_signature("GET", "/api/v1/vault/bootstrap", r_get.content, dict(r_get.headers), pub)

        # User 2 is completely isolated
        assert (await client.get("/api/v1/vault/bootstrap", headers=h2)).status_code == 404

        # Bad If-Match -> 412, bad hash -> 422
        r_conflict = await client.put(
            "/api/v1/vault/bootstrap",
            content=raw,
            headers={**h1, "Content-Type": "application/json", "If-Match": '"stale-etag"'},
        )
        assert r_conflict.status_code == 412
        r_bad_sha = await client.put(
            "/api/v1/vault/bootstrap",
            content=raw,
            headers={**h1, "Content-Type": "application/json", "X-Ciphertext-SHA256": "0" * 64},
        )
        assert r_bad_sha.status_code == 422
    finally:
        set_server_signer_for_tests(None)


@pytest.mark.asyncio
async def test_zk_blobs_crud_validation_conflicts_quota_and_signatures(
    client: AsyncClient, monkeypatch
) -> None:
    signer = HybridServerSigner.generate()
    set_server_signer_for_tests(signer)
    try:
        pub = (await client.get("/api/v1/vault/server-public-key")).json()
        h1 = await _register_and_login(client, "blob1@example.com")
        h2 = await _register_and_login(client, "blob2@example.com")

        blob_id = "cal/rec_" + "a" * 32 + ".enc"
        data1 = b'{"v":2,"ciphertext":"opaque-blob-1"}'
        sha1 = hashlib.sha256(data1).hexdigest()

        # Invalid path traversal / unknown prefix -> 400
        for bad in ["%2e%2e/etc/passwd", "evil/rec_" + "a" * 32 + ".enc", "cal/plaintext-uuid.enc"]:
            r_bad = await client.put(f"/api/v1/blobs/{bad}", content=data1, headers=h1)
            assert r_bad.status_code == 400, f"Expected 400 for {bad}, got {r_bad.status_code}"

        # Wrong X-Ciphertext-SHA256 -> 422
        r_sha = await client.put(
            f"/api/v1/blobs/{blob_id}",
            content=data1,
            headers={**h1, "X-Ciphertext-SHA256": "f" * 64, "X-Vault-Data-Type": "calendar"},
        )
        assert r_sha.status_code == 422

        # Valid PUT -> 201
        r_put = await client.put(
            f"/api/v1/blobs/{blob_id}",
            content=data1,
            headers={
                **h1,
                "Content-Type": "application/octet-stream",
                "X-Vault-Data-Type": "calendar",
                "X-Blob-Kind": "record",
                "X-Ciphertext-SHA256": sha1,
            },
        )
        assert r_put.status_code == 201
        etag1 = r_put.headers["ETag"]
        assert "default-src 'none'" in r_put.headers["Content-Security-Policy"]
        assert _verify_hybrid_http_signature("PUT", f"/api/v1/blobs/{blob_id}", r_put.content, dict(r_put.headers), pub)

        # GET returns exact bytes + headers + valid hybrid sig
        r_get = await client.get(f"/api/v1/blobs/{blob_id}", headers=h1)
        assert r_get.status_code == 200
        assert r_get.content == data1
        assert r_get.headers["ETag"] == etag1
        assert r_get.headers["X-Vault-Data-Type"] == "calendar"
        assert r_get.headers["X-Blob-Kind"] == "record"
        assert r_get.headers["X-Ciphertext-SHA256"] == sha1
        assert _verify_hybrid_http_signature("GET", f"/api/v1/blobs/{blob_id}", r_get.content, dict(r_get.headers), pub)

        # List with query string verified against exact path+query signature
        r_list = await client.get("/api/v1/blobs?prefix=cal%2F&dataType=calendar", headers=h1)
        assert r_list.status_code == 200
        items = r_list.json()
        assert len(items) == 1 and items[0]["blobId"] == blob_id
        assert _verify_hybrid_http_signature(
            "GET", "/api/v1/blobs?prefix=cal%2F&dataType=calendar", r_list.content, dict(r_list.headers), pub
        )

        # User 2 cannot read User 1's blob
        assert (await client.get(f"/api/v1/blobs/{blob_id}", headers=h2)).status_code == 404

        # If-Match conflict -> 412
        data2 = b'{"v":2,"ciphertext":"opaque-blob-2"}'
        r_412 = await client.put(
            f"/api/v1/blobs/{blob_id}",
            content=data2,
            headers={**h1, "If-Match": '"wrong-etag"', "X-Ciphertext-SHA256": hashlib.sha256(data2).hexdigest()},
        )
        assert r_412.status_code == 412

        # Quota enforcement -> 507
        monkeypatch.setattr(settings, "DEFAULT_USER_QUOTA_BYTES", 10)
        h_small = await _register_and_login(client, "smallquota@example.com")
        r_quota = await client.put(
            f"/api/v1/blobs/{blob_id}",
            content=data1,
            headers={**h_small, "X-Ciphertext-SHA256": sha1},
        )
        assert r_quota.status_code == 507

        # DELETE with stale If-Match -> 412, then valid DELETE -> 204
        assert (await client.delete(f"/api/v1/blobs/{blob_id}", headers={**h1, "If-Match": '"stale"'})).status_code == 412
        r_del = await client.delete(f"/api/v1/blobs/{blob_id}", headers={**h1, "If-Match": etag1})
        assert r_del.status_code == 204
        assert _verify_hybrid_http_signature("DELETE", f"/api/v1/blobs/{blob_id}", b"", dict(r_del.headers), pub)
        assert (await client.get(f"/api/v1/blobs/{blob_id}", headers=h1)).status_code == 404
    finally:
        set_server_signer_for_tests(None)


@pytest.mark.asyncio
async def test_audit_bug_fixes(client: AsyncClient, monkeypatch) -> None:
    # 1. Folder move cycle blocked
    h = await _register_and_login(client, "fixes@example.com")
    r_parent = await client.post("/api/v1/folders", json={"name": "Parent"}, headers=h)
    parent_id = r_parent.json()["id"]
    r_child = await client.post("/api/v1/folders", json={"name": "Child", "parent_id": parent_id}, headers=h)
    child_id = r_child.json()["id"]
    r_cycle = await client.patch(f"/api/v1/folders/{parent_id}", json={"parent_id": child_id}, headers=h)
    assert r_cycle.status_code == 400

    # 2. File rename enforces extension allowlist
    r_up = await client.post(
        "/api/v1/files/upload",
        headers=h,
        files={"file": ("note.txt", b"hello world", "text/plain")},
    )
    assert r_up.status_code == 201
    file_id = r_up.json()["id"]
    r_bad_ren = await client.patch(f"/api/v1/files/{file_id}", json={"name": "evil.html"}, headers=h)
    assert r_bad_ren.status_code == 400
    r_ok_ren = await client.patch(f"/api/v1/files/{file_id}", json={"name": "renamed.txt"}, headers=h)
    assert r_ok_ren.status_code == 200

    # 3. Internal /v1/blobs enforces SHA-256 == blob_id AND strict CSP
    token = "internal-svc-tok-123456"
    monkeypatch.setattr(settings, "DRIVE_SANDBOX_SERVICE_TOKEN", token)
    bad_id = "b" * 64
    r_sbx_bad = await client.put(
        f"/v1/blobs/{bad_id}",
        content=b"mismatched-content",
        headers={"Authorization": f"Bearer {token}", "X-Strata-Owner": "owner-1"},
    )
    assert r_sbx_bad.status_code == 422
    assert "default-src 'none'" in r_sbx_bad.headers["Content-Security-Policy"]

    good_bytes = b"exact-content-hashed"
    good_id = hashlib.sha256(good_bytes).hexdigest()
    r_sbx_ok = await client.put(
        f"/v1/blobs/{good_id}",
        content=good_bytes,
        headers={"Authorization": f"Bearer {token}", "X-Strata-Owner": "owner-1"},
    )
    assert r_sbx_ok.status_code == 201

    # 4. TokenRevocationStore auto-recovers Redis after cooldown
    store = TokenRevocationStore(retry_cooldown=0.05)

    class FlakyRedis:
        def __init__(self) -> None:
            self.fail = True
            self.data: dict[str, str] = {}

        async def setex(self, k: str, ttl: int, v: str) -> None:
            if self.fail:
                raise ConnectionError("redis down")
            self.data[k] = v

        async def exists(self, k: str) -> int:
            if self.fail:
                raise ConnectionError("redis down")
            return 1 if k in self.data else 0

    fake = FlakyRedis()
    store._redis = fake  # type: ignore[assignment]
    await store.revoke("jti-1", 60)
    assert not store._can_try_redis()
    fake.fail = False
    fake.data["sfmp:revoked:jti-remote"] = "1"
    # Before cooldown expires -> still fallback
    assert await store.is_revoked("jti-remote") is False
    time.sleep(0.06)
    # After cooldown expires -> recovers and reads Redis!
    assert await store.is_revoked("jti-remote") is True
