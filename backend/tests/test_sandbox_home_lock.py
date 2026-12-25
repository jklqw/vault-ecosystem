"""Tests for sandbox_home root folder kind and 409 locked_by_sandbox guard (H010)."""

from __future__ import annotations

from app.core.config import settings
from tests.test_security import make_user

SERVICE_TOKEN = "test-sandbox-home-service-token-xyz"


def _svc_headers(owner_id: str) -> dict[str, str]:
    return {"Authorization": f"Bearer {SERVICE_TOKEN}", "X-Strata-Owner": owner_id}


async def _register_with_id(client, email: str) -> tuple[str, dict[str, str]]:
    reg = await client.post(
        "/api/v1/auth/register",
        json={"email": email, "full_name": "Home User", "password": "StrongPass!123"},
    )
    assert reg.status_code == 201
    user_id = reg.json()["id"]
    login = await client.post(
        "/api/v1/auth/login", json={"email": email, "password": "StrongPass!123"}
    )
    assert login.status_code == 200
    token = login.json()["access_token"]
    return user_id, {"Authorization": f"Bearer {token}"}


async def test_sandbox_home_locked_blocks_rename_move_delete(client, monkeypatch):
    monkeypatch.setattr(settings, "DRIVE_SANDBOX_SERVICE_TOKEN", SERVICE_TOKEN)
    user_id, user_headers = await _register_with_id(client, "home_lock@example.com")

    # Create a standard destination folder for move tests.
    dest = await client.post("/api/v1/folders", headers=user_headers, json={"name": "Archive"})
    assert dest.status_code == 201
    dest_id = dest.json()["id"]

    # Service binds root sandbox_home folder.
    created = await client.post(
        "/v1/sandbox-homes",
        headers=_svc_headers(user_id),
        json={"container_name": "devbox-1", "sandbox_id": "sbx_123"},
    )
    assert created.status_code == 201
    home = created.json()
    home_id = home["id"]
    assert home["kind"] == "sandbox_home"
    assert home["sandbox_id"] == "sbx_123"
    assert home["locked_by_sandbox"] is True
    assert home["parent_id"] is None

    # Rename fails with 409 locked_by_sandbox.
    ren = await client.patch(
        f"/api/v1/folders/{home_id}", headers=user_headers, json={"name": "renamed"}
    )
    assert ren.status_code == 409
    assert ren.json()["code"] == "locked_by_sandbox"

    # Move fails with 409 locked_by_sandbox.
    mov = await client.patch(
        f"/api/v1/folders/{home_id}", headers=user_headers, json={"parent_id": dest_id}
    )
    assert mov.status_code == 409
    assert mov.json()["code"] == "locked_by_sandbox"

    # Delete fails with 409 locked_by_sandbox.
    dele = await client.delete(f"/api/v1/folders/{home_id}", headers=user_headers)
    assert dele.status_code == 409
    assert dele.json()["code"] == "locked_by_sandbox"

    # Folder remains intact at Drive root.
    root = await client.get("/api/v1/folders", headers=user_headers)
    assert any(f["id"] == home_id and f["name"] == "devbox-1" for f in root.json()["folders"])

    # Unlock endpoint rejects unauthenticated caller.
    unauth = await client.post(f"/v1/sandbox-homes/{home_id}:unlock")
    assert unauth.status_code == 401

    # Service unlock allows user rename and delete.
    unlocked = await client.post(
        f"/v1/sandbox-homes/{home_id}:unlock", headers=_svc_headers(user_id)
    )
    assert unlocked.status_code == 200
    assert unlocked.json()["locked_by_sandbox"] is False
    assert unlocked.json()["sandbox_id"] is None

    ren_ok = await client.patch(
        f"/api/v1/folders/{home_id}", headers=user_headers, json={"name": "old-devbox"}
    )
    assert ren_ok.status_code == 200
    assert ren_ok.json()["name"] == "old-devbox"

    del_ok = await client.delete(f"/api/v1/folders/{home_id}", headers=user_headers)
    assert del_ok.status_code == 204


async def test_standard_folder_rename_move_delete_still_works(client):
    user = await make_user(client, "std_folder@example.com")
    f1 = (await client.post("/api/v1/folders", headers=user["headers"], json={"name": "Docs"})).json()
    f2 = (await client.post("/api/v1/folders", headers=user["headers"], json={"name": "Work"})).json()

    assert f1["kind"] == "standard"
    assert f1["locked_by_sandbox"] is False

    renamed = await client.patch(
        f"/api/v1/folders/{f1['id']}", headers=user["headers"], json={"name": "Papers"}
    )
    assert renamed.status_code == 200
    assert renamed.json()["name"] == "Papers"

    moved = await client.patch(
        f"/api/v1/folders/{f1['id']}", headers=user["headers"], json={"parent_id": f2["id"]}
    )
    assert moved.status_code == 200
    assert moved.json()["parent_id"] == f2["id"]

    deleted = await client.delete(f"/api/v1/folders/{f2['id']}", headers=user["headers"])
    assert deleted.status_code == 204
