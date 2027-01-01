#!/usr/bin/env bash
# Unified fail-fast database migration runner for all 4 stateful services.
#
# Modes:
#   ./server/deploy/scripts/run-migrations.sh --compose [ENV_FILE]
#   ./server/deploy/scripts/run-migrations.sh --local
#
# In --local mode, callers provide:
#   DRIVE_DATABASE_URL, SYNCBOARD_DATABASE_URL, MEMOIR_DATABASE_URL, HEARTH_DATABASE_URL
set -euo pipefail

DEPLOY_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
MONO_ROOT="$(cd "${DEPLOY_DIR}/../.." && pwd)"
MODE="${1:---compose}"
ENV_FILE="${2:-${DEPLOY_DIR}/.env}"

if [[ "${MODE}" == "--compose" ]]; then
  COMPOSE=(docker compose --env-file "${ENV_FILE}" -f "${DEPLOY_DIR}/docker-compose.yml")
  echo "--> [1/4] Drive Backend (alembic upgrade head -> 0005_zk_vault_and_blobs)"
  "${COMPOSE[@]}" exec -T drive-backend alembic upgrade head

  echo "--> [2/4] SyncBoard Server (prisma migrate deploy -> 20270101000000_pqc_e2ee_and_hashed_share_token)"
  "${COMPOSE[@]}" exec -T syncboard-server pnpm --filter server exec prisma migrate deploy

  echo "--> [3/4] MEMOIR API (prisma migrate deploy)"
  "${COMPOSE[@]}" exec -T memoir-api pnpm exec prisma migrate deploy

  echo "--> [4/4] Hearth (prisma migrate deploy)"
  "${COMPOSE[@]}" exec -T hearth-api pnpm db:migrate
elif [[ "${MODE}" == "--local" ]]; then
  : "${DRIVE_DATABASE_URL:?Set DRIVE_DATABASE_URL for --local mode}"
  : "${SYNCBOARD_DATABASE_URL:?Set SYNCBOARD_DATABASE_URL for --local mode}"
  : "${MEMOIR_DATABASE_URL:?Set MEMOIR_DATABASE_URL for --local mode}"
  : "${HEARTH_DATABASE_URL:?Set HEARTH_DATABASE_URL for --local mode}"

  ALEMBIC_BIN="${DRIVE_VENV_ALEMBIC:-${MONO_ROOT}/server/drive/backend/.venv/bin/alembic}"
  if [[ ! -x "${ALEMBIC_BIN}" && -x "/home/vbnm/Projects/SUPER/Drive/backend/.venv/bin/alembic" ]]; then
    ALEMBIC_BIN="/home/vbnm/Projects/SUPER/Drive/backend/.venv/bin/alembic"
  fi

  echo "--> [1/4] Drive Backend (alembic upgrade head)"
  (cd "${MONO_ROOT}/server/drive/backend" && DATABASE_URL="${DRIVE_DATABASE_URL}" "${ALEMBIC_BIN}" upgrade head)

  echo "--> [2/4] SyncBoard Server (prisma migrate deploy)"
  (cd "${MONO_ROOT}/server/syncboard" && DATABASE_URL="${SYNCBOARD_DATABASE_URL}" pnpm --filter server exec prisma migrate deploy)

  echo "--> [3/4] MEMOIR API (prisma migrate deploy)"
  (cd "${MONO_ROOT}/server/memoir" && DATABASE_URL="${MEMOIR_DATABASE_URL}" pnpm --filter @memoir/api exec prisma migrate deploy)

  echo "--> [4/4] Hearth (prisma migrate deploy)"
  (cd "${MONO_ROOT}/server/hearth" && DATABASE_URL="${HEARTH_DATABASE_URL}" pnpm db:migrate)
else
  echo "Usage: $0 [--compose [ENV_FILE] | --local]" >&2
  exit 2
fi

echo "SUCCESS: All 4 database migrations completed."
