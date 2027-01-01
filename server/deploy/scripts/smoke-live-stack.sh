#!/usr/bin/env bash
# Live stack smoke test for vault-ecosystem behind unified Nginx TLS 1.3 ingress.
#
# Usage:
#   BASE_DOMAIN=example.com ./server/deploy/scripts/smoke-live-stack.sh
set -euo pipefail

DOMAIN="${BASE_DOMAIN:-example.com}"
CURL_FLAGS=(-sS --fail-with-body --max-time 10)
if [[ "${ALLOW_SELF_SIGNED:-0}" == "1" ]]; then
  CURL_FLAGS+=(-k)
fi

DRIVE_URL="https://drive.${DOMAIN}"
MEMOIR_URL="https://memoir.${DOMAIN}"
SYNCBOARD_URL="https://syncboard.${DOMAIN}"
CALENDAR_URL="https://calendar.${DOMAIN}"
HEARTH_URL="https://hearth.${DOMAIN}"

echo "--> [1/5] Checking Drive Hybrid PQC server public key & signature headers"
HDR_FILE="$(mktemp)"
trap 'rm -f "${HDR_FILE}"' EXIT
BODY="$(curl "${CURL_FLAGS[@]}" -D "${HDR_FILE}" "${DRIVE_URL}/api/v1/vault/server-public-key")"
echo "${BODY}" | grep -q '"alg":"HYBRID-MLDSA87-ED25519"' || { echo "ERROR: unexpected server-public-key body: ${BODY}"; exit 1; }
grep -qi '^x-server-alg: *HYBRID-MLDSA87-ED25519' "${HDR_FILE}" || { echo "ERROR: missing X-Server-Alg"; exit 1; }
grep -qi '^x-server-signature:' "${HDR_FILE}" || { echo "ERROR: missing X-Server-Signature"; exit 1; }
grep -qi '^x-server-timestamp:' "${HDR_FILE}" || { echo "ERROR: missing X-Server-Timestamp"; exit 1; }

echo "--> [2/5] Checking CORS preflight exposes PQC & ZK headers"
PRE_HDR="$(curl -sS -D - -o /dev/null --max-time 10 ${ALLOW_SELF_SIGNED:+-k} \
  -X OPTIONS "${DRIVE_URL}/api/v1/blobs/cal/manifest.enc" \
  -H "Origin: ${CALENDAR_URL}" \
  -H "Access-Control-Request-Method: PUT" \
  -H "Access-Control-Request-Headers: Authorization,If-Match,X-Ciphertext-SHA256,X-Vault-Data-Type,X-Blob-Kind")"
for hdr in ETag X-Ciphertext-SHA256 X-Server-Alg X-Server-Timestamp X-Server-Signature; do
  echo "${PRE_HDR}" | grep -qi "access-control-expose-headers:.*${hdr}" || { echo "ERROR: CORS missing exposed header ${hdr}"; exit 1; }
done

echo "--> [3/5] Checking internal endpoints are blocked (403) externally"
for url in \
  "${DRIVE_URL}/internal/users/sync" \
  "${DRIVE_URL}/v1/blobs/deadbeef" \
  "${DRIVE_URL}/v1/keys:derive" \
  "${DRIVE_URL}/v1/users/sync" \
  "${HEARTH_URL}/internal/users/sync"; do
  code="$(curl -s -o /dev/null -w '%{http_code}' --max-time 10 ${ALLOW_SELF_SIGNED:+-k} "${url}")"
  if [[ "${code}" != "403" ]]; then
    echo "ERROR: expected 403 for internal route ${url}, got ${code}"
    exit 1
  fi
done

echo "--> [4/5] Checking web frontend health & zero-WASM strict CSP"
for url in "${DRIVE_URL}/" "${MEMOIR_URL}/" "${SYNCBOARD_URL}/" "${CALENDAR_URL}/"; do
  hdr="$(curl -sS -I --max-time 10 ${ALLOW_SELF_SIGNED:+-k} "${url}")"
  echo "${hdr}" | grep -qi "content-security-policy:.*script-src 'self'" || { echo "ERROR: missing strict script-src 'self' CSP on ${url}"; exit 1; }
done

echo "--> [5/5] Checking Hearth API health"
curl "${CURL_FLAGS[@]}" "${HEARTH_URL}/api/v1/health" >/dev/null || curl "${CURL_FLAGS[@]}" "${HEARTH_URL}/healthz" >/dev/null

echo "SUCCESS: Live stack smoke checks passed for *.${DOMAIN}!"
