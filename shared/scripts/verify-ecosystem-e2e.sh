#!/usr/bin/env bash
# Reproducible Phase 7 Cross-Platform KAT & Live E2E Verification Suite
set -euo pipefail

SUPER_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DRIVE_VENV_PY="${SUPER_ROOT}/Drive/backend/.venv/bin/python"
DRIVE_VENV_PYTEST="${SUPER_ROOT}/Drive/backend/.venv/bin/pytest"
DRIVE_VENV_UVICORN="${DRIVE_VENV_PY} -m uvicorn"
DRIVE_VENV_ALEMBIC="${SUPER_ROOT}/Drive/backend/.venv/bin/alembic"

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

echo "--> [1/4] Python (pqc_vault_suite-v2/pqc_vault)"
(cd "${SUPER_ROOT}/pqc_vault_suite-v2/pqc_vault" && "${DRIVE_VENV_PYTEST}" -v tests/test_kat_vectors.py)

echo "--> [2/4] TypeScript (packages/ecosystem-pqc-ts)"
(cd "${SUPER_ROOT}/packages/ecosystem-pqc-ts" && pnpm exec vitest run tests/kat.test.ts)

echo "--> [3/4] Kotlin JVM (vault-sync-android-main)"
(cd "${SUPER_ROOT}/vault-sync-android-main" && ./gradlew testDebugUnitTest --offline --tests ir.jklqw.vaultsync.PqcKatTest)

echo "--> [4/4] Go (strata STRB v3 + Python independent KAT verifier)"
(cd "${SUPER_ROOT}/strata" && go test -v ./internal/crypto/... -run TestSTRBV3MatchesEcosystemPQCKATVectors && "${DRIVE_VENV_PY}" ./scripts/verify-crypto-vectors.py)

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
  cd "${SUPER_ROOT}/Drive/backend"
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

DRIVE_URL="http://127.0.0.1:${E2E_PORT}" E2E_TRANSCRIPT_PATH="${E2E_TRANSCRIPT}" node "${SUPER_ROOT}/scripts/verify_live_e2e.mjs"
E2E_TRANSCRIPT_PATH="${E2E_TRANSCRIPT}" "${DRIVE_VENV_PY}" "${SUPER_ROOT}/scripts/verify_live_e2e_python.py"

echo ""
echo "====================================================================="
echo "PART C — Zero-WASM Web Production Bundle Sweep"
echo "====================================================================="
for dist in calendar-vault/dist MEMOIR/apps/web/dist syncboard/apps/web/dist Drive/frontend/dist; do
  count="$(find "${SUPER_ROOT}/${dist}" -name '*.wasm' 2>/dev/null | wc -l | tr -d ' ')"
  echo "  ${dist}: ${count} .wasm files"
  if [[ "${count}" != "0" ]]; then
    echo "ERROR: unexpected .wasm file(s) in ${dist}"
    exit 1
  fi
done

echo ""
echo "SUCCESS: All Phase 7 cross-platform KAT, live E2E, and zero-WASM checks passed!"
