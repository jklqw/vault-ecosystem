#!/usr/bin/env python3
"""Verify release SHA256SUMS digests and HYBRID-MLDSA87-ED25519 PQCV v1 signature."""

from __future__ import annotations

import hashlib
import hmac
import json
import sys
from pathlib import Path

MONO_ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(MONO_ROOT / "server" / "pqc-vault" / "pqc_vault" / "src"))

from pqc_vault.core import HybridSignPublicKey, PQCVault  # noqa: E402
from pqc_vault.ecosystem import b64url_decode  # noqa: E402


def verify_release_dir(release_dir: Path) -> None:
    sums_path = release_dir / "SHA256SUMS"
    if not sums_path.is_file():
        raise FileNotFoundError(f"Missing {sums_path}")

    sums_bytes = sums_path.read_bytes()
    lines = [ln.strip() for ln in sums_bytes.decode("utf-8").splitlines() if ln.strip()]
    if not lines:
        raise ValueError("SHA256SUMS is empty")

    for line in lines:
        expected_hex, rel_name = line.split(None, 1)
        rel_name = rel_name.lstrip("*")
        target = (release_dir / rel_name).resolve()
        if target.parent != release_dir.resolve() or not target.is_file():
            raise FileNotFoundError(f"Artifact listed in SHA256SUMS missing or unsafe: {rel_name}")
        actual_hex = hashlib.sha256(target.read_bytes()).hexdigest()
        if not hmac.compare_digest(actual_hex, expected_hex.lower()):
            raise AssertionError(f"SHA-256 mismatch for {rel_name}: got {actual_hex}, want {expected_hex}")
        print(f"OK sha256: {rel_name} ({actual_hex[:16]}...)")

    sig_path = release_dir / "SHA256SUMS.pqcv.sig"
    pub_path = release_dir / "RELEASE_SIGN_PUBLIC_KEY.json"
    if sig_path.is_file() or pub_path.is_file():
        if not (sig_path.is_file() and pub_path.is_file()):
            raise FileNotFoundError("Both SHA256SUMS.pqcv.sig and RELEASE_SIGN_PUBLIC_KEY.json are required")
        pub_doc = json.loads(pub_path.read_text(encoding="utf-8"))
        if pub_doc.get("alg") != "HYBRID-MLDSA87-ED25519":
            raise AssertionError(f"Unexpected signature algorithm: {pub_doc.get('alg')}")
        pub = HybridSignPublicKey(
            ed25519_public=b64url_decode(pub_doc["ed25519PublicKey"]),
            ml_dsa_public=b64url_decode(pub_doc["mlDsa87PublicKey"]),
        )
        if pub.kid != pub_doc.get("kid"):
            raise AssertionError(f"Public key KID mismatch: computed {pub.kid}, declared {pub_doc.get('kid')}")
        sig_bytes = sig_path.read_bytes()
        if len(sig_bytes) != 4700:
            raise AssertionError(f"Unexpected PQCV v1 hybrid signature length: {len(sig_bytes)} (expected 4700)")
        if not PQCVault.verify(sums_bytes, sig_bytes, pub):
            raise AssertionError("HYBRID-MLDSA87-ED25519 signature verification FAILED for SHA256SUMS")
        print(f"OK signature: SHA256SUMS.pqcv.sig verified (HYBRID-MLDSA87-ED25519, kid={pub.kid}, 4700B)")
    else:
        print("WARN: no SHA256SUMS.pqcv.sig present; checksums verified without PQC signature")


def main() -> int:
    if len(sys.argv) != 2:
        print(f"Usage: {sys.argv[0]} <RELEASE_DIR>", file=sys.stderr)
        return 2
    verify_release_dir(Path(sys.argv[1]))
    print("SUCCESS: Release artifacts verified.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
