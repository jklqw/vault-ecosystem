"""End-to-end Phase H1 regression suite covering Drive <-> Hearth/Strata surface (H014)."""

from __future__ import annotations

import base64
import hashlib
from pathlib import Path

from alembic.config import Config
from alembic.script import ScriptDirectory
from sqlalchemy import select

from app.core.config import settings
from app.db.session import AsyncSessionLocal
from app.models import User

SERVICE_TOKEN = "phase-h1-e2e-service-token-9988"
MASTER_KEY_HEX = "abcdef0123456789" * 4


def _sha(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def _svc(owner_id: str) -> dict[str, str]:
    return {"Authorization": f"Bearer {SERVICE_TOKEN}", "X-Strata-Owner": owner_id}


async def _register_login(client, email: str) -> tuple[str, dict[str, str]]:
    reg = await client.post(
        "/api/v1/auth/register",
        json={"email": email, "full_name": email.split("@")[0], "password": "StrongPass!123"},
    )
    assert reg.status_code == 201
    user_id = reg.json()["id"]
    login = await client.post(
        "/api/v1/auth/login", json={"email": email, "password": "StrongPass!123"}
    )
    assert login.status_code == 200
    return user_id, {"Authorization": f"Bearer {login.json()['access_token']}"}


async def test_phase_h1_full_drive_hearth_strata_journey(client, monkeypatch):
    monkeypatch.setattr(settings, "DRIVE_SANDBOX_SERVICE_TOKEN", SERVICE_TOKEN)
    monkeypatch.setattr(settings, "DRIVE_KEY_DERIVATION_MASTER_KEY", MASTER_KEY_HEX)

    alice_id, alice_hdrs = await _register_login(client, "alice_h1@example.com")
    bob_id, _ = await _register_login(client, "bob_h1@example.com")

    # 1. Contract A.2: derive keys deterministically and confirm cross-owner independence.
    ka1 = await client.post(
        "/v1/keys:derive",
        headers=_svc(alice_id),
        json={"owner_id": alice_id, "purpose": "owner", "key_version": 1},
    )
    ka2 = await client.post(
        "/v1/keys:derive",
        headers=_svc(alice_id),
        json={"owner_id": alice_id, "purpose": "owner", "key_version": 1},
    )
    kb = await client.post(
        "/v1/keys:derive",
        headers=_svc(bob_id),
        json={"owner_id": bob_id, "purpose": "owner", "key_version": 1},
    )
    assert ka1.status_code == 200 and ka1.json() == ka2.json()
    assert len(base64.b64decode(ka1.json()["key"])) == 32
    assert ka1.json()["key"] != kb.json()["key"]

    # 2. Contract A.1: Alice stores opaque blob; Bob sees zero cross-owner dedupe.
    blob_a = b"encrypted-checkpoint-slice-alice"
    blob_b = b"encrypted-checkpoint-slice-bob-longer"
    bid = _sha(blob_a)

    assert (await client.put(f"/v1/blobs/{bid}", headers=_svc(alice_id), content=blob_a)).status_code == 201
    assert (await client.put(f"/v1/blobs/{bid}", headers=_svc(alice_id), content=blob_a)).status_code == 200
    assert (await client.put(f"/v1/blobs/{bid}", headers=_svc(alice_id), content=blob_a + b"!")).status_code == 422

    # Bob cannot read/detect Alice's blob and can store his own content-hashed blob in isolation.
    bid_b = _sha(blob_b)
    assert (await client.head(f"/v1/blobs/{bid}", headers=_svc(bob_id))).status_code == 404
    assert (await client.put(f"/v1/blobs/{bid_b}", headers=_svc(bob_id), content=blob_b)).status_code == 201
    assert (await client.get(f"/v1/blobs/{bid}", headers=_svc(alice_id))).content == blob_a
    assert (await client.get(f"/v1/blobs/{bid_b}", headers=_svc(bob_id))).content == blob_b

    # Quota 507 check when Alice exceeds her quota.
    async with AsyncSessionLocal() as db:
        alice = await db.scalar(select(User).where(User.email == "alice_h1@example.com"))
        assert alice is not None
        alice.storage_quota_bytes = len(blob_a) + 10
        await db.commit()

    over_bytes = b"x" * 20
    over = await client.put(
        f"/v1/blobs/{_sha(over_bytes)}", headers=_svc(alice_id), content=over_bytes
    )
    assert over.status_code == 507
    assert over.json()["code"] == "quota_exceeded"

    # Raise Alice's quota for file upload & sync steps.
    async with AsyncSessionLocal() as db:
        alice = await db.scalar(select(User).where(User.email == "alice_h1@example.com"))
        assert alice is not None
        alice.storage_quota_bytes = 1024 * 1024
        await db.commit()

    # 3. Bind sandbox_home root folder and verify dual file policy + lock guard.
    home = (
        await client.post(
            "/v1/sandbox-homes",
            headers=_svc(alice_id),
            json={"container_name": "alice-box", "sandbox_id": "sbx_alice_h1"},
        )
    ).json()
    home_id = home["id"]

    # Code and dotfiles succeed in sandbox_home, served safely with nosniff + sandbox CSP.
    up_py = await client.post(
        "/api/v1/files/upload",
        headers=alice_hdrs,
        data={"folder_id": home_id},
        files={"file": ("server.py", b"print('ok')\n", "text/plain")},
    )
    assert up_py.status_code == 201
    up_rc = await client.post(
        "/api/v1/files/upload",
        headers=alice_hdrs,
        data={"folder_id": home_id},
        files={"file": (".bashrc", b"alias ll='ls -la'\n", "text/plain")},
    )
    assert up_rc.status_code == 201
    dl = await client.get(f"/api/v1/files/{up_py.json()['id']}/download", headers=alice_hdrs)
    assert dl.headers["x-content-type-options"] == "nosniff"
    assert dl.headers["content-disposition"].startswith("attachment;")
    assert dl.headers["content-type"] == "application/octet-stream"

    # Standard Drive folder still blocks .py / .bashrc / .html.
    std = (await client.post("/api/v1/folders", headers=alice_hdrs, json={"name": "Docs"})).json()
    for restricted in ("server.py", ".bashrc", "evil.html"):
        blocked = await client.post(
            "/api/v1/files/upload",
            headers=alice_hdrs,
            data={"folder_id": std["id"]},
            files={"file": (restricted, b"x", "text/plain")},
        )
        assert blocked.status_code in (400, 415)

    # Lock guard rejects rename, move, and delete with 409 locked_by_sandbox.
    assert (
        await client.patch(f"/api/v1/folders/{home_id}", headers=alice_hdrs, json={"name": "nope"})
    ).status_code == 409
    assert (
        await client.patch(
            f"/api/v1/folders/{home_id}", headers=alice_hdrs, json={"parent_id": std["id"]}
        )
    ).status_code == 409
    assert (await client.delete(f"/api/v1/folders/{home_id}", headers=alice_hdrs)).status_code == 409

    # 4. Home Sync optimistic commit + conflict + change-feed resume.
    c1 = await client.post(
        "/v1/sandbox-homes/sbx_alice_h1/sync/commit",
        headers=_svc(alice_id),
        json={
            "base_version": 0,
            "ops": [
                {"op": "upsert", "path": "server.py", "size_bytes": 12, "sha256": _sha(b"print('ok')\n")},
            ],
        },
    )
    assert c1.status_code == 200 and c1.json()["version"] == 1

    stale = await client.post(
        "/v1/sandbox-homes/sbx_alice_h1/sync/commit",
        headers=_svc(alice_id),
        json={"base_version": 0, "ops": [{"op": "delete", "path": "server.py"}]},
    )
    assert stale.status_code == 409 and stale.json()["current_version"] == 1

    feed = await client.get(
        "/v1/sandbox-homes/sbx_alice_h1/sync/changes?cursor=0&limit=10",
        headers=_svc(alice_id),
    )
    assert feed.status_code == 200
    assert feed.json()["current_version"] == 1
    assert len(feed.json()["changes"]) == 1

    # 5. Service unlock allows user to delete the unbound folder.
    assert (
        await client.post(f"/v1/sandbox-homes/{home_id}:unlock", headers=_svc(alice_id))
    ).status_code == 200
    assert (await client.delete(f"/api/v1/folders/{home_id}", headers=alice_hdrs)).status_code == 204


def test_alembic_migration_chain_linear_single_head():
    backend_dir = Path(__file__).resolve().parents[1]
    cfg = Config(str(backend_dir / "alembic.ini"))
    cfg.set_main_option("script_location", str(backend_dir / "alembic"))
    script = ScriptDirectory.from_config(cfg)

    heads = script.get_heads()
    assert heads == ["0005_zk_vault_and_blobs"]

    revisions = [rev.revision for rev in script.walk_revisions()]
    assert revisions == [
        "0005_zk_vault_and_blobs",
        "0004_sandbox_home_sync",
        "0003_sandbox_home_folder",
        "0002_sandbox_blobs",
        "0001_initial_schema",
    ]
    for rev in script.walk_revisions():
        assert callable(rev.module.upgrade)
        assert callable(rev.module.downgrade)
