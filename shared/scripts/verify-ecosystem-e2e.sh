#!/usr/bin/env bash
# Reproducible Cross-Platform KAT & Live E2E Verification Suite (`vault-ecosystem`)
# Usage: ./shared/scripts/verify-ecosystem-e2e.sh [--offline]
#   --offline / GRADLE_OFFLINE=1  Run Gradle in offline mode (defaults to online for CI).
set -euo pipefail

GRADLE_OFFLINE="${GRADLE_OFFLINE:-0}"
while [[ $# -gt 0 ]]; do
  case "$1" in
    --offline) GRADLE_OFFLINE=1; shift ;;
    *) echo "Usage: $0 [--offline]" >&2; exit 2 ;;
  esac
done

GRADLE_ARGS=(testDebugUnitTest)
if [[ "${GRADLE_OFFLINE}" == "1" ]]; then
  GRADLE_ARGS+=(--offline)
fi
GRADLE_ARGS+=(--tests ir.jklqw.vaultsync.PqcKatTest)

MONO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
DEFAULT_VENV_DIR="${MONO_ROOT}/server/drive/backend/.venv"
if [[ ! -x "${DEFAULT_VENV_DIR}/bin/python" && -x "/home/vbnm/Projects/SUPER/Drive/backend/.venv/bin/python" ]]; then
  DEFAULT_VENV_DIR="/home/vbnm/Projects/SUPER/Drive/backend/.venv"
fi
VENV_DIR="${DRIVE_VENV_DIR:-${DEFAULT_VENV_DIR}}"
DRIVE_VENV_PY="${VENV_DIR}/bin/python"
DRIVE_VENV_PYTEST="${VENV_DIR}/bin/pytest"
DRIVE_VENV_ALEMBIC="${VENV_DIR}/bin/alembic"

E2E_PORT="${E2E_PORT:-18765}"
E2E_DB="/tmp/e2e_drive_$$.db"
E2E_STORAGE="/tmp/e2e_drive_storage_$$"
E2E_TRANSCRIPT="/tmp/e2e_drive_transcript_$$.json"
UVICORN_LOG="/tmp/e2e_drive_uvicorn_$$.log"
UVICORN_PID=""

cleanup() {
  if [[ -n "${UVICORN_PID}" ]]; then
    kill "${UVICORN_PID}" 2>/dev/null || true
    wait "${UVICORN_PID}" 2>/dev/null || true
  fi
  rm -rf "${E2E_DB}" "${E2E_STORAGE}" "${E2E_TRANSCRIPT}" "${UVICORN_LOG}"
}
trap cleanup EXIT

echo "====================================================================="
echo "PART A — 4-Language KAT Oracle Parity (shared/pqc-kat-vectors.json)"
echo "====================================================================="

echo "--> [1/4] Python (server/pqc-vault/pqc_vault)"
(cd "${MONO_ROOT}/server/pqc-vault/pqc_vault" && "${DRIVE_VENV_PYTEST}" -v tests/test_kat_vectors.py)

echo "--> [2/4] TypeScript (server/packages/ecosystem-pqc-ts)"
(cd "${MONO_ROOT}/server/packages/ecosystem-pqc-ts" && pnpm exec vitest run tests/kat.test.ts)

echo "--> [3/4] Kotlin JVM (android/vault-sync-android)"
if [[ ! -f "${MONO_ROOT}/android/vault-sync-android/local.properties" && -z "${ANDROID_HOME:-}" && -z "${ANDROID_SDK_ROOT:-}" ]]; then
  echo "ERROR: Neither local.properties nor ANDROID_HOME/ANDROID_SDK_ROOT is set." >&2
  exit 1
fi
(cd "${MONO_ROOT}/android/vault-sync-android" && ./gradlew "${GRADLE_ARGS[@]}")

echo "--> [4/4] Go (server/strata STRB v3 + Python independent KAT verifier)"
(cd "${MONO_ROOT}/server/strata" && go test -v ./internal/crypto/... -run TestSTRBV3MatchesEcosystemPQCKATVectors && "${DRIVE_VENV_PY}" ./scripts/verify-crypto-vectors.py)

echo ""
echo "====================================================================="
echo "PART B — Live E2E Encrypted Round-Trip Across Real Drive Backend"
echo "====================================================================="

mkdir -p "${E2E_STORAGE}"
export DATABASE_URL="sqlite+aiosqlite:///${E2E_DB}"
export STORAGE_ROOT="${E2E_STORAGE}"
export ENVIRONMENT="test"
export SECRET_KEY="e2e-test-jwt-secret-key-not-for-production-0123456789"
export DRIVE_SANDBOX_SERVICE_TOKEN="e2e-service-token-not-for-production"

(
  cd "${MONO_ROOT}/server/drive/backend"
  "${DRIVE_VENV_ALEMBIC}" upgrade head
  "${DRIVE_VENV_PY}" -m uvicorn app.main:app --host 127.0.0.1 --port "${E2E_PORT}" >"${UVICORN_LOG}" 2>&1 &
  echo $! > "/tmp/e2e_drive_pid_$$"
)
UVICORN_PID="$(cat "/tmp/e2e_drive_pid_$$")"
rm -f "/tmp/e2e_drive_pid_$$"

for i in $(seq 1 40); do
  if curl -sf "http://127.0.0.1:${E2E_PORT}/health" >/dev/null 2>&1 || curl -sf "http://127.0.0.1:${E2E_PORT}/api/v1/vault/server-public-key" >/dev/null 2>&1; then
    break
  fi
  sleep 0.5
done

if ! curl -sf "http://127.0.0.1:${E2E_PORT}/api/v1/vault/server-public-key" >/dev/null 2>&1; then
  echo "ERROR: Drive backend failed to start on port ${E2E_PORT}"
  cat "${UVICORN_LOG}" || true
  exit 1
fi

DRIVE_URL="http://127.0.0.1:${E2E_PORT}" E2E_TRANSCRIPT_PATH="${E2E_TRANSCRIPT}" node "${MONO_ROOT}/shared/scripts/verify_live_e2e.mjs"
E2E_TRANSCRIPT_PATH="${E2E_TRANSCRIPT}" "${DRIVE_VENV_PY}" "${MONO_ROOT}/shared/scripts/verify_live_e2e_python.py"

echo ""
echo "====================================================================="
echo "PART C — Zero-WASM Web Production Bundle Sweep"
echo "====================================================================="
for dist in server/calendar-vault/dist server/memoir/apps/web/dist server/syncboard/apps/web/dist server/drive/frontend/dist; do
  if [[ ! -d "${MONO_ROOT}/${dist}" ]]; then
    echo "ERROR: missing production bundle ${dist}"
    exit 1
  fi
  count="$(find "${MONO_ROOT}/${dist}" -name '*.wasm' 2>/dev/null | wc -l | tr -d ' ')"
  echo "  ${dist}: ${count} .wasm files"
  if [[ "${count}" != "0" ]]; then
    echo "ERROR: unexpected .wasm file(s) in ${dist}"
    exit 1
  fi
done

echo ""
echo "SUCCESS: All cross-platform KAT, live E2E, and zero-WASM checks passed in vault-ecosystem!"
