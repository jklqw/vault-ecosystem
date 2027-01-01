#!/usr/bin/env bash
# Generates an RSA-4096 PKCS12 Android release keystore outside git (mode 0600)
# and prints the matching keystore.properties snippet.
#
# Usage:
#   ./android/scripts/generate-release-keystore.sh /secure/path/vaultsync-release.jks [alias]
#
# Optional env vars:
#   VAULT_KEYSTORE_PASSWORD  (generated randomly if omitted)
#   VAULT_KEY_PASSWORD       (defaults to VAULT_KEYSTORE_PASSWORD)
#   VAULT_KEY_DNAME          (default: CN=VaultSync, O=VaultEcosystem, C=US)
set -euo pipefail

KEYSTORE_PATH="${1:-}"
KEY_ALIAS="${2:-vaultsync-release}"
if [[ -z "${KEYSTORE_PATH}" ]]; then
  echo "Usage: $0 <OUTPUT_KEYSTORE_PATH> [KEY_ALIAS]" >&2
  exit 2
fi
if [[ -e "${KEYSTORE_PATH}" ]]; then
  echo "ERROR: ${KEYSTORE_PATH} already exists; refusing to overwrite." >&2
  exit 1
fi

STORE_PASS="${VAULT_KEYSTORE_PASSWORD:-$(openssl rand -base64 24 | tr -d '=+/\n' | cut -c1-28)}"
if [[ -n "${VAULT_KEY_PASSWORD:-}" && "${VAULT_KEY_PASSWORD}" != "${STORE_PASS}" ]]; then
  echo "WARNING: PKCS12 keystores require keyPassword == storePassword; using storePassword." >&2
fi
KEY_PASS="${STORE_PASS}"
DNAME="${VAULT_KEY_DNAME:-CN=VaultSync, O=VaultEcosystem, C=US}"

umask 077
mkdir -p "$(dirname "${KEYSTORE_PATH}")"

keytool -genkeypair \
  -v \
  -keystore "${KEYSTORE_PATH}" \
  -storetype PKCS12 \
  -alias "${KEY_ALIAS}" \
  -keyalg RSA \
  -keysize 4096 \
  -validity 10000 \
  -storepass "${STORE_PASS}" \
  -keypass "${KEY_PASS}" \
  -dname "${DNAME}" >/dev/null 2>&1

chmod 600 "${KEYSTORE_PATH}"

cat << EOF
Generated release keystore: ${KEYSTORE_PATH} (mode 0600, RSA-4096, PKCS12)

Add the following to android/vault-sync-android/keystore.properties (gitignored):
storeFile=${KEYSTORE_PATH}
storePassword=${STORE_PASS}
keyAlias=${KEY_ALIAS}
keyPassword=${KEY_PASS}
EOF
