#!/usr/bin/env bash
# Extracts Base64-encoded SHA-256 TLS SPKI pins suitable for VaultSync AllowedServerConfig.
# Supports BOTH live endpoints (host[:port]) and local PEM certificate chains (--cert).
#
# Usage:
#   ./android/scripts/extract-spki-pin.sh drive.example.com:443
#   ./android/scripts/extract-spki-pin.sh --cert server/deploy/certs/fullchain.pem
set -euo pipefail

if [[ $# -lt 1 ]]; then
  echo "Usage: $0 [--cert <PEM_FILE> | <HOST[:PORT]>]" >&2
  exit 2
fi

if [[ "${1}" == "--cert" ]]; then
  CERT_FILE="${2:-}"
  if [[ -z "${CERT_FILE}" || ! -f "${CERT_FILE}" ]]; then
    echo "ERROR: certificate file not found: ${CERT_FILE}" >&2
    exit 1
  fi
  CHAIN_PEM="$(cat "${CERT_FILE}")"
else
  TARGET="${1}"
  HOST="${TARGET%%:*}"
  PORT="${TARGET#*:}"
  if [[ "${PORT}" == "${TARGET}" || -z "${PORT}" ]]; then
    PORT="443"
  fi
  CHAIN_PEM="$(openssl s_client -showcerts -servername "${HOST}" -connect "${HOST}:${PORT}" </dev/null 2>/dev/null || true)"
  if [[ -z "${CHAIN_PEM}" ]]; then
    echo "ERROR: could not fetch certificate chain from ${HOST}:${PORT}" >&2
    exit 1
  fi
fi

# Split PEM bundle and print one SPKI SHA-256 Base64 pin per certificate.
PINS=()
TMP_DIR="$(mktemp -d)"
trap 'rm -rf "${TMP_DIR}"' EXIT

python3 - "${TMP_DIR}" << PYEOF
import re, sys
from pathlib import Path

pem = """${CHAIN_PEM}"""
certs = re.findall(r"-----BEGIN CERTIFICATE-----.*?-----END CERTIFICATE-----", pem, flags=re.S)
if not certs:
    print("ERROR: no PEM certificates found", file=sys.stderr)
    sys.exit(1)
out_dir = Path(sys.argv[1])
for idx, c in enumerate(certs):
    (out_dir / f"{idx:02d}.pem").write_text(c + "\n", encoding="utf-8")
PYEOF

for pem_file in "${TMP_DIR}"/*.pem; do
  subject="$(openssl x509 -in "${pem_file}" -noout -subject | sed 's/^subject= *//')"
  pin="$(openssl x509 -in "${pem_file}" -pubkey -noout \
    | openssl pkey -pubin -outform der \
    | openssl dgst -sha256 -binary \
    | openssl enc -base64 | tr -d '\n')"
  PINS+=("${pin}")
  echo "Cert $(basename "${pem_file}" .pem): ${subject}"
  echo "  SPKI_SHA256=${pin}"
done

IFS=,
echo "VAULT_PROD_SPKI_PINS=${PINS[*]}"
