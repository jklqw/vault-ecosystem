"""Regression tests for dual file policy: sandbox_home vs standard Drive folders (H011)."""

from __future__ import annotations

import pytest

from app.core.config import settings
from app.services.storage_service import STORAGE_KEY_RE, resolve_safe_path

SERVICE_TOKEN = "test-sandbox-policy-service-token"


async def _register_and_login(client, email: str) -> tuple[str, dict[str, str]]:
    reg = await client.post(
        "/api/v1/auth/register",
        json={"email": email, "full_name": "Policy User", "password": "StrongPass!123"},
    )
    assert reg.status_code == 201
    user_id = reg.json()["id"]
    login = await client.post(
        "/api/v1/auth/login", json={"email": email, "password": "StrongPass!123"}
    )
    assert login.status_code == 200
    token = login.json()["access_token"]
    return user_id, {"Authorization": f"Bearer {token}"}


@pytest.mark.parametrize(
    ("filename", "content"),
    [
        ("main.py", b"print('hello')\n"),
        ("deploy.sh", b"#!/bin/sh\necho ok\n"),
        (".gitignore", b"node_modules/\n"),
        (".bashrc", b"export PATH=$PATH:/usr/local/bin\n"),
        (".env.example", b"FOO=bar\n"),
        ("Makefile", b"all:\n\techo hi\n"),
        ("Dockerfile", b"FROM ubuntu:24.04\n"),
        ("index.html", b"<html><script>alert(1)</script></html>"),
        ("app.js", b"console.log('hi')"),
        ("__init__.py", b""),  # 0-byte source file allowed in sandbox_home
    ],
)
async def test_sandbox_home_allows_code_and_dotfiles(client, monkeypatch, filename, content):
    monkeypatch.setattr(settings, "DRIVE_SANDBOX_SERVICE_TOKEN", SERVICE_TOKEN)
    slug = filename.replace(".", "_") or "file"
    user_id, headers = await _register_and_login(client, f"sbx_{slug}@example.com")

    home = (
        await client.post(
            "/v1/sandbox-homes",
            headers={"Authorization": f"Bearer {SERVICE_TOKEN}", "X-Strata-Owner": user_id},
            json={"container_name": "codebox", "sandbox_id": f"sbx_{slug}"},
        )
    ).json()

    resp = await client.post(
        "/api/v1/files/upload",
        headers=headers,
        data={"folder_id": home["id"]},
        files={"file": (filename, content, "text/plain")},
    )
    assert resp.status_code == 201, f"{filename}: {resp.text}"
    body = resp.json()
    assert body["original_filename"] == filename
    assert body["detected_mime_type"] == "application/octet-stream"

    # Confirm physical storage key remains an extensionless UUIDv4 inside the vault.
    dl = await client.get(f"/api/v1/files/{body['id']}/download", headers=headers)
    assert dl.status_code == 200
    assert dl.content == content
    assert dl.headers["x-content-type-options"] == "nosniff"
    assert dl.headers["content-disposition"].startswith("attachment;")
    assert "sandbox" in dl.headers["content-security-policy"]
    assert dl.headers["content-type"] == "application/octet-stream"


async def test_sandbox_home_subfolder_inherits_policy(client, monkeypatch):
    monkeypatch.setattr(settings, "DRIVE_SANDBOX_SERVICE_TOKEN", SERVICE_TOKEN)
    user_id, headers = await _register_and_login(client, "sbx_sub@example.com")

    home = (
        await client.post(
            "/v1/sandbox-homes",
            headers={"Authorization": f"Bearer {SERVICE_TOKEN}", "X-Strata-Owner": user_id},
            json={"container_name": "subbox", "sandbox_id": "sbx_sub"},
        )
    ).json()
    vscode = (
        await client.post(
            "/api/v1/folders",
            headers=headers,
            json={"name": ".vscode", "parent_id": home["id"]},
        )
    ).json()

    resp = await client.post(
        "/api/v1/files/upload",
        headers=headers,
        data={"folder_id": vscode["id"]},
        files={"file": ("settings.json", b'{"editor.tabSize": 2}', "application/json")},
    )
    assert resp.status_code == 201
    assert resp.json()["original_filename"] == "settings.json"


@pytest.mark.parametrize(
    "filename",
    ["main.py", "deploy.sh", ".gitignore", ".bashrc", "index.html", "app.js"],
)
async def test_standard_folder_still_blocks_code_and_dotfiles(client, filename):
    _, headers = await _register_and_login(client, f"std_{filename.replace('.', '_')}@example.com")
    std_folder = (
        await client.post("/api/v1/folders", headers=headers, json={"name": "Documents"})
    ).json()

    resp = await client.post(
        "/api/v1/files/upload",
        headers=headers,
        data={"folder_id": std_folder["id"]},
        files={"file": (filename, b"payload", "application/octet-stream")},
    )
    assert resp.status_code in (400, 415), f"expected block for {filename}, got {resp.status_code}"


@pytest.mark.parametrize(
    "bad_name",
    ["../evil.py", "/etc/passwd", "foo/../bar.py", "a\\b.py", "..", ".", "CON.py"],
)
async def test_sandbox_home_still_rejects_traversal_and_unsafe_names(client, monkeypatch, bad_name):
    from app.services.sandbox_home_policy import validate_sandbox_home_filename

    with pytest.raises(ValueError):
        validate_sandbox_home_filename(bad_name)

    monkeypatch.setattr(settings, "DRIVE_SANDBOX_SERVICE_TOKEN", SERVICE_TOKEN)
    # Also exercise HTTP endpoint rejection on traversal name.
    user_id, headers = await _register_and_login(client, f"trav_{hash(bad_name) & 0xffff}@example.com")
    home = (
        await client.post(
            "/v1/sandbox-homes",
            headers={"Authorization": f"Bearer {SERVICE_TOKEN}", "X-Strata-Owner": user_id},
            json={"container_name": "travbox", "sandbox_id": f"sbx_t_{hash(bad_name) & 0xffff}"},
        )
    ).json()

    resp = await client.post(
        "/api/v1/files/upload",
        headers=headers,
        data={"folder_id": home["id"]},
        files={"file": (bad_name, b"x", "text/plain")},
    )
    assert resp.status_code == 400


def test_storage_key_regex_unchanged():
    # Sanity check Control #4: physical storage key format untouched.
    assert STORAGE_KEY_RE.fullmatch("550e8400-e29b-41d4-a716-446655440000")
    assert resolve_safe_path("550e8400-e29b-41d4-a716-446655440000").suffix == ""
