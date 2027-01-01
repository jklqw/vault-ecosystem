#!/usr/bin/env python3
"""Independent Python (`pqc_vault`) verification of a live TS -> Drive E2E transcript."""

from __future__ import annotations

import hashlib
import json
import os
import sys
from pathlib import Path

from cryptography.hazmat.primitives.ciphers.aead import AESGCM

SUPER_ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(SUPER_ROOT / "pqc_vault_suite-v2" / "pqc_vault" / "src"))

from pqc_vault.core import HybridSignPublicKey  # noqa: E402
from pqc_vault.ecosystem import (  # noqa: E402
    b64url_decode,
    decode_recovery_key,
    decrypt_envelope_v2_mode_a,
    decrypt_envelope_v2_mode_b,
    derive_argon2id_master,
    derive_blind_id_key,
    derive_blinded_blob_id,
    derive_passphrase_kek,
    derive_recovery_kek,
    enc_keypair_from_seeds,
    verify_http_response,
)


def main() -> int:
    transcript_path = Path(os.environ.get("E2E_TRANSCRIPT_PATH", "/tmp/e2e_drive_transcript.json"))
    data = json.loads(transcript_path.read_text(encoding="utf-8"))

    # 1. Verify EVERY captured live Drive HTTP server signature with pqc_vault!
    spk_json = data["serverPublicKey"]
    server_sign_pub = HybridSignPublicKey(
        ed25519_public=b64url_decode(spk_json["ed25519PublicKey"]),
        ml_dsa_public=b64url_decode(spk_json["mlDsa87PublicKey"]),
    )
    assert server_sign_pub.kid == spk_json["kid"], "server signing kid mismatch"
    exchanges = data["signedExchanges"]
    assert len(exchanges) >= 10, f"expected >=10 signed exchanges, got {len(exchanges)}"
    for ex in exchanges:
        body = b64url_decode(ex["bodyB64u"])
        assert ex["headers"]["X-Server-Alg"] == "HYBRID-MLDSA87-ED25519"
        ok = verify_http_response(
            method=ex["method"],
            path_with_query=ex["pathWithQuery"],
            timestamp=ex["headers"]["X-Server-Timestamp"],
            body=body,
            signature_b64url=ex["headers"]["X-Server-Signature"],
            signing_pub=server_sign_pub,
        )
        assert ok, f"Signature verification failed for {ex['method']} {ex['pathWithQuery']}"
    print(f"[python-verify] Verified {len(exchanges)}/{len(exchanges)} live Drive HYBRID-MLDSA87-ED25519 response signatures")

    # 2. Unlock bootstrap with BOTH passphrase and 53-char Crockford Base32 recovery key
    boot = data["bootstrap"]
    vault_id = boot["vaultId"]
    kdf_salt = b64url_decode(boot["kdf"]["salt"])
    pass_master = derive_argon2id_master(data["passphrase"], kdf_salt)
    pass_kek = derive_passphrase_kek(pass_master, kdf_salt)
    dek_from_pass = AESGCM(pass_kek).decrypt(
        b64url_decode(boot["wrappedDekNonce"]),
        b64url_decode(boot["wrappedDek"]),
        f"jklqw:zk:v2|dek-wrap|{vault_id}".encode("utf-8"),
    )

    rec_raw = decode_recovery_key(data["recoveryKeyFormatted"])
    rec_salt = b64url_decode(boot["recovery"]["salt"])
    rec_kek = derive_recovery_kek(rec_raw, rec_salt)
    dek_from_rec = AESGCM(rec_kek).decrypt(
        b64url_decode(boot["recovery"]["nonce"]),
        b64url_decode(boot["recovery"]["wrappedDek"]),
        f"jklqw:zk:v2|recovery-wrap|{vault_id}".encode("utf-8"),
    )
    assert dek_from_pass == dek_from_rec, "DEK_root mismatch between passphrase and recovery unlock"

    bundle_bytes = AESGCM(dek_from_pass).decrypt(
        b64url_decode(boot["wrappedKeyBundleNonce"]),
        b64url_decode(boot["wrappedKeyBundle"]),
        f"jklqw:zk:v2|keybundle|{vault_id}".encode("utf-8"),
    )
    bundle = json.loads(bundle_bytes.decode("utf-8"))
    enc_priv, enc_pub = enc_keypair_from_seeds(
        b64url_decode(bundle["encPriv"]["x25519"]),
        b64url_decode(bundle["encPriv"]["mlKem1024Seed"]),
    )
    assert enc_pub.kid == boot["publicKeys"]["encKid"], "encKid mismatch after bootstrap unwrap"
    print("[python-verify] Unlocked live TS bootstrap via passphrase + recovery key + ML-KEM-1024 keybundle")

    # 3. Unwrap Mode A module manifests & epoch keys, then decrypt Mode B records across mem/, cal/, sbd/
    blobs = data["blobs"]
    manifest_specs = [
        ("memManifest", "memoir", "ep_mem_2027_01_01"),
        ("calManifest", "calendar", "ep_cal_2027_01_01"),
        ("sbdManifest", "syncboard", "ep_sbd_2027_01_01"),
    ]
    epochs: dict[str, bytes] = {}
    for manifest_key, ns, expected_epoch in manifest_specs:
        manifest_env = json.loads(blobs[manifest_key])
        manifest_pt = decrypt_envelope_v2_mode_a(manifest_env, enc_priv)
        manifest = json.loads(manifest_pt.decode("utf-8"))
        wrapped_epoch = manifest["epochs"][expected_epoch]
        epoch_key = decrypt_envelope_v2_mode_a(wrapped_epoch, enc_priv)
        epochs[expected_epoch] = epoch_key
    print("[python-verify] Unwrapped Mode A manifests & epoch keys (ep_mem_, ep_cal_, ep_sbd_)")

    record_checks = [
        ("memRecord", "mem", "memoir", "ep_mem_2027_01_01"),
        ("calEvent", "cal", "calendar", "ep_cal_2027_01_01"),
        ("calTask", "cal", "calendar", "ep_cal_2027_01_01"),
        ("sbdDoc", "sbd", "syncboard", "ep_sbd_2027_01_01"),
    ]
    k_blind = derive_blind_id_key(dek_from_pass)
    for key, prefix, ns, epoch_id in record_checks:
        rec_info = blobs[key]
        expected_blob_id = derive_blinded_blob_id(k_blind, prefix, rec_info["expectedId"])
        assert expected_blob_id == rec_info["blobId"], f"{key}: blinded blob ID mismatch"

        env = json.loads(rec_info["wireJson"])
        wire_sha = hashlib.sha256(rec_info["wireJson"].encode("utf-8")).hexdigest()
        assert env["ciphertextSha256"] != wire_sha, f"{key}: ciphertextSha256 must differ from wireSha256"

        pt_bytes = decrypt_envelope_v2_mode_b(env, epochs[epoch_id], dek_from_pass)
        record = json.loads(pt_bytes.decode("utf-8"))
        assert record["id"] == rec_info["expectedId"], f"{key}: decrypted id mismatch"
        assert record["title"] == rec_info["expectedTitle"], f"{key}: decrypted title mismatch"
        print(f"[python-verify] Decrypted {prefix}/ {rec_info['expectedId']} ({rec_info['expectedTitle']!r}) OK")

    print("[python-verify] ALL LIVE CROSS-LANGUAGE PYTHON <-> TS <-> DRIVE CHECKS PASSED")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
