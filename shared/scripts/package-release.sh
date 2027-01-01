#!/usr/bin/env bash
# Local reproducible dual-artifact release packager for vault-ecosystem.
# Outputs cleanly into gitignored `dist-release/<version>/`:
#   - server-deploy-<version>.tar.gz
#   - VaultSync-<version>.apk
#   - SHA256SUMS
#   - SHA256SUMS.pqcv.sig & RELEASE_SIGN_PUBLIC_KEY.json (when signing seeds provided)
#
# Usage:
#   ./shared/scripts/package-release.sh <version> [--offline] [--skip-android-build] [--sign-seeds-env <file>]
set -euo pipefail

if [[ $# -lt 1 ]]; then
  echo "Usage: $0 <version> [--offline] [--skip-android-build] [--sign-seeds-env <file>]" >&2
  exit 2
fi

VERSION="$1"
shift
OFFLINE=0
SKIP_ANDROID=0
SIGN_SEEDS_ENV=""

while [[ $# -gt 0 ]]; do
  case "$1" in
    --offline) OFFLINE=1; shift ;;
    --skip-android-build) SKIP_ANDROID=1; shift ;;
    --sign-seeds-env) SIGN_SEEDS_ENV="${2:-}"; shift 2 ;;
    *) echo "Unknown option: $1" >&2; exit 2 ;;
  esac
done

MONO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
OUT_DIR="${MONO_ROOT}/dist-release/${VERSION}"
rm -rf "${OUT_DIR}"
mkdir -p "${OUT_DIR}"

PYTHON_BIN="${DRIVE_VENV_PY:-${MONO_ROOT}/server/drive/backend/.venv/bin/python}"
if [[ ! -x "${PYTHON_BIN}" && -x "/home/vbnm/Projects/SUPER/Drive/backend/.venv/bin/python" ]]; then
  PYTHON_BIN="/home/vbnm/Projects/SUPER/Drive/backend/.venv/bin/python"
fi
if [[ ! -x "${PYTHON_BIN}" ]]; then
  PYTHON_BIN="$(command -v python3)"
fi

echo "--> [1/4] Packaging server-deploy-${VERSION}.tar.gz"
tar -czf "${OUT_DIR}/server-deploy-${VERSION}.tar.gz" \
  -C "${MONO_ROOT}" \
  --exclude='.git' \
  --exclude='node_modules' \
  --exclude='.venv' \
  --exclude='dist' \
  --exclude='build' \
  --exclude='.next' \
  --exclude='coverage' \
  --exclude='__pycache__' \
  --exclude='.pytest_cache' \
  --exclude='.env' \
  --exclude='*.env' \
  --exclude='*.key' \
  --exclude='*.pem' \
  --exclude='*.jks' \
  --exclude='*.keystore' \
  --exclude='*.log' \
  server shared/ECOSYSTEM_PQC_SPEC.md shared/pqc-kat-vectors.json

echo "--> [2/4] Building & packaging VaultSync-${VERSION}.apk"
ANDROID_DIR="${MONO_ROOT}/android/vault-sync-android"
if [[ "${SKIP_ANDROID}" == "0" ]]; then
  GRADLE_ARGS=(assembleRelease)
  if [[ "${OFFLINE}" == "1" ]]; then
    GRADLE_ARGS+=(--offline -x lintVitalAnalyzeRelease -x lintVitalReportRelease -x lintVitalRelease)
  fi
  (cd "${ANDROID_DIR}" && ./gradlew "${GRADLE_ARGS[@]}")
fi

SIGNED_APK="${ANDROID_DIR}/app/build/outputs/apk/release/app-release.apk"
UNSIGNED_APK="${ANDROID_DIR}/app/build/outputs/apk/release/app-release-unsigned.apk"
if [[ -f "${SIGNED_APK}" ]]; then
  APK_SRC="${SIGNED_APK}"
  APKSIGNER="$(find "${HOME}/Android/Sdk/build-tools" "${ANDROID_HOME:-/nonexistent}/build-tools" -name apksigner 2>/dev/null | sort -V | tail -n 1 || true)"
  if [[ -n "${APKSIGNER}" ]]; then
    "${APKSIGNER}" verify --verbose "${APK_SRC}"
  fi
elif [[ -f "${UNSIGNED_APK}" ]]; then
  APK_SRC="${UNSIGNED_APK}"
  echo "WARNING: packaging unsigned release APK (no release keystore configured)." >&2
else
  echo "ERROR: no release APK found under ${ANDROID_DIR}/app/build/outputs/apk/release/" >&2
  exit 1
fi
cp "${APK_SRC}" "${OUT_DIR}/VaultSync-${VERSION}.apk"

echo "--> [3/4] Generating SHA256SUMS"
(cd "${OUT_DIR}" && sha256sum "server-deploy-${VERSION}.tar.gz" "VaultSync-${VERSION}.apk" > SHA256SUMS)

echo "--> [4/4] Hybrid PQC release signing (HYBRID-MLDSA87-ED25519)"
if [[ -n "${SIGN_SEEDS_ENV}" ]]; then
  if [[ ! -f "${SIGN_SEEDS_ENV}" ]]; then
    echo "ERROR: signing seeds file not found: ${SIGN_SEEDS_ENV}" >&2
    exit 1
  fi
  # shellcheck disable=SC1090
  set -a
  source "${SIGN_SEEDS_ENV}"
  set +a
fi

ED_SEED="${RELEASE_SIGN_ED25519_PRIV_B64U:-${DRIVE_SERVER_SIGN_ED25519_PRIV_B64U:-}}"
PQ_SEED="${RELEASE_SIGN_MLDSA87_SEED_B64U:-${DRIVE_SERVER_SIGN_MLDSA87_SEED_B64U:-}}"

if [[ -n "${ED_SEED}" && -n "${PQ_SEED}" ]]; then
  "${PYTHON_BIN}" - "${MONO_ROOT}/server/pqc-vault/pqc_vault/src" "${OUT_DIR}" "${ED_SEED}" "${PQ_SEED}" << 'PYEOF'
import json, sys
from pathlib import Path

sys.path.insert(0, sys.argv[1])
from pqc_vault.core import PQCVault
from pqc_vault.ecosystem import b64url_decode, b64url_encode, sign_keypair_from_seeds

out_dir = Path(sys.argv[2])
priv, pub = sign_keypair_from_seeds(b64url_decode(sys.argv[3]), b64url_decode(sys.argv[4]))
data = (out_dir / "SHA256SUMS").read_bytes()
sig = PQCVault.sign(data, priv)
assert PQCVault.verify(data, sig, pub), "Hybrid PQC signature self-verify failed"
(out_dir / "SHA256SUMS.pqcv.sig").write_bytes(sig)
(out_dir / "RELEASE_SIGN_PUBLIC_KEY.json").write_text(
    json.dumps({
        "alg": "HYBRID-MLDSA87-ED25519",
        "kid": pub.kid,
        "ed25519PublicKey": b64url_encode(pub.ed25519_public),
        "mlDsa87PublicKey": b64url_encode(pub.ml_dsa_public),
    }, indent=2) + "\n",
    encoding="utf-8",
)
print(f"Signed SHA256SUMS with HYBRID-MLDSA87-ED25519 (kid={pub.kid}, sig={len(sig)} bytes)")
PYEOF
  "${PYTHON_BIN}" "${MONO_ROOT}/shared/scripts/verify-release-artifacts.py" "${OUT_DIR}"
else
  echo "INFO: No Hybrid PQC signing seeds provided; skipped SHA256SUMS.pqcv.sig."
fi

ls -lh "${OUT_DIR}"
echo "SUCCESS: Release bundle ready at ${OUT_DIR}"
