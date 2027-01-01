"""Integration tests for PQC Vault FastAPI REST service."""

import base64
import json
from fastapi.testclient import TestClient

from pqc_vault.api.app import create_app


def test_health_endpoint():
    client = TestClient(create_app())
    r = client.get("/health")
    assert r.status_code == 200
    body = r.json()
    assert body["status"] == "ok"
    assert "ML-KEM-1024" in body["kem_algorithm"]
    assert "ML-DSA-87" in body["signature_algorithm"]


def test_api_key_authentication(monkeypatch):
    monkeypatch.setenv("PQC_VAULT_API_KEY", "super-secret-token")
    client = TestClient(create_app())

    # Without API key -> 401
    r = client.post("/v1/keys/encryption/generate", json={})
    assert r.status_code == 401

    # With valid API key -> 200
    r = client.post(
        "/v1/keys/encryption/generate",
        json={},
        headers={"X-API-Key": "super-secret-token"},
    )
    assert r.status_code == 200


def test_full_api_crypto_workflow(monkeypatch):
    monkeypatch.delenv("PQC_VAULT_API_KEY", raising=False)
    client = TestClient(create_app())

    # 1. Generate encryption & signing keys with passphrase
    enc_res = client.post(
        "/v1/keys/encryption/generate", json={"passphrase": "KeyPassword123!"}
    ).json()
    sign_res = client.post(
        "/v1/keys/signing/generate", json={"passphrase": "SignPassword123!"}
    ).json()

    pt_b64 = base64.b64encode(b"REST API Quantum Payload").decode("ascii")
    aad_b64 = base64.b64encode(b"context:test").decode("ascii")

    # 2. Encrypt & Decrypt
    c_res = client.post(
        "/v1/encrypt",
        json={
            "plaintext_b64": pt_b64,
            "recipient_public_key": enc_res["public_key"],
            "aad_b64": aad_b64,
        },
    )
    assert c_res.status_code == 200
    env_b64 = c_res.json()["envelope_b64"]

    d_res = client.post(
        "/v1/decrypt",
        json={
            "envelope_b64": env_b64,
            "private_key": {
                "keystore": enc_res["private_key_keystore"],
                "passphrase": "KeyPassword123!",
            },
            "aad_b64": aad_b64,
        },
    )
    assert d_res.status_code == 200
    assert d_res.json()["plaintext_b64"] == pt_b64

    # 3. Sign & Verify
    s_res = client.post(
        "/v1/sign",
        json={
            "data_b64": pt_b64,
            "signing_key": {
                "keystore": sign_res["private_key_keystore"],
                "passphrase": "SignPassword123!",
            },
        },
    )
    assert s_res.status_code == 200
    sig_b64 = s_res.json()["signature_b64"]

    v_res = client.post(
        "/v1/verify",
        json={
            "data_b64": pt_b64,
            "signature_b64": sig_b64,
            "signer_public_key": sign_res["public_key"],
        },
    )
    assert v_res.status_code == 200
    assert v_res.json()["valid"] is True

    # 4. Seal & Open
    seal_res = client.post(
        "/v1/seal",
        json={
            "plaintext_b64": pt_b64,
            "recipient_public_key": enc_res["public_key"],
            "sender_signing_key": {
                "keystore": sign_res["private_key_keystore"],
                "passphrase": "SignPassword123!",
            },
            "aad_b64": aad_b64,
        },
    )
    assert seal_res.status_code == 200

    open_res = client.post(
        "/v1/open",
        json={
            "envelope_b64": seal_res.json()["envelope_b64"],
            "recipient_private_key": {
                "keystore": enc_res["private_key_keystore"],
                "passphrase": "KeyPassword123!",
            },
            "sender_public_key": sign_res["public_key"],
            "aad_b64": aad_b64,
        },
    )
    assert open_res.status_code == 200
    assert open_res.json()["plaintext_b64"] == pt_b64
    assert open_res.json()["verified"] is True

    # 5. File Upload Encrypt & Decrypt
    raw_file = b"Binary file content for PQC streaming API test! " * 2000
    f_enc = client.post(
        "/v1/files/encrypt",
        files={"file": ("secret.bin", raw_file, "application/octet-stream")},
        data={"recipient_public_key_json": json.dumps(enc_res["public_key"])},
    )
    assert f_enc.status_code == 200
    encrypted_bytes = f_enc.content

    f_dec = client.post(
        "/v1/files/decrypt",
        files={"file": ("secret.bin.pqc", encrypted_bytes, "application/octet-stream")},
        data={
            "private_key_keystore_json": json.dumps(enc_res["private_key_keystore"]),
            "passphrase": "KeyPassword123!",
        },
    )
    assert f_dec.status_code == 200
    assert f_dec.content == raw_file
