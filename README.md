# `vault-ecosystem`

Unified, **Zero-Knowledge, Hybrid Post-Quantum Cryptography (PQC)** monorepo combining the entire server ecosystem (`server/`), the hardened Android Launcher & encrypted client (`android/`), and shared cryptographic specifications, KAT vectors, and cross-language E2E verification (`shared/`).

---

## Architecture (2-Part Release)

```text
vault-ecosystem/
├── server/                         # PART 1: Backends, web apps, shared TS PQC & deploy stack
│   ├── drive/                      # Central ZK blob store, vault bootstrap, hybrid signer & web UI
│   ├── memoir/                     # Zero-Knowledge diary platform (@memoir/*)
│   ├── syncboard/                  # Real-time E2EE Yjs workspaces + Drive sbd/ bridge
│   ├── calendar-vault/             # Local-first Jalali/Gregorian ZK Calendar & Planner SPA
│   ├── hearth/                     # Cloud sandbox bridge (Fastify + Next.js + workers)
│   ├── strata/                     # Go 1.27.5 sandbox engine (PQ TLS 1.3 + STRB v3)
│   ├── pqc-vault/                  # Python Hybrid PQC reference & optional signing sidecar
│   ├── packages/ecosystem-pqc-ts/  # @jklqw/ecosystem-pqc (pure-TS, ZERO WASM)
│   └── deploy/                     # Unified Docker Compose, TLS 1.3 Nginx, keygen, migrations
├── android/                        # PART 2: Android Launcher & Zero-Knowledge Client
│   ├── vault-sync-android/         # Kotlin/Compose app (R8 minified, BouncyCastle 1.80.2)
│   └── scripts/                    # Release keystore generator & TLS SPKI pin extractor
├── shared/                         # Single source of truth across Python/TS/Kotlin/Go
│   ├── ECOSYSTEM_PQC_SPEC.md       # Normative byte-for-byte v2.0.0 specification
│   ├── pqc-kat-vectors.json        # Golden cross-language KAT oracle
│   └── scripts/                    # E2E verifier, release packager & artifact verifier
└── .github/workflows/
    └── ci-release.yml              # CI + signed dual-artifact release pipeline
```

---

## 1. Verify Everything Locally (4-Language KAT + Live E2E + Zero-WASM)

```bash
./shared/scripts/verify-ecosystem-e2e.sh
```

Verifies:
- **Part A:** Python (`pqc_vault`), TypeScript (`@jklqw/ecosystem-pqc`), Kotlin JVM (`PqcKatTest`), and Go (`strata` `STRB v3` + independent Python verifier) against `shared/pqc-kat-vectors.json`.
- **Part B:** Ephemeral live `server/drive/backend` (`alembic upgrade head` `0001→0005` + `uvicorn`), bootstrap upload/fetch + passphrase & 53-char recovery unlock, `mem/`/`cal/`/`sbd/` encrypted push/pull (`If-Match` `412`, `X-Ciphertext-SHA256` `422`, Android `launcher_layout` preserved/ignored), and independent Python verification of all `HYBRID-MLDSA87-ED25519` HTTP response signatures and decrypted payloads.
- **Part C:** Confirms `0` `.wasm` files across `server/calendar-vault/dist`, `server/memoir/apps/web/dist`, `server/syncboard/apps/web/dist`, and `server/drive/frontend/dist`.

---

## 2. Production Deployment — Part 1 (`server/`)

```bash
# 1. Generate strong secrets & HYBRID-MLDSA87-ED25519 server signing seeds (mode 0600)
#    Save the printed EXPECTED_SERVER_KID and PUBLIC_KEY_BUNDLE_JSON for Android pinning.
./server/deploy/scripts/init-production-secrets.sh server/deploy/.env your-domain.tld

# 2. Place TLS 1.3 cert/key in server/deploy/certs/{fullchain.pem,privkey.pem}
#    and replace `example.com` in server/deploy/nginx/default.conf with your domain.

# 3. Build and start the unified stack (add --profile pqc-sidecar if using optional pqc-vault)
docker compose --env-file server/deploy/.env -f server/deploy/docker-compose.yml up -d --build

# 4. Run all 4 database migrations in order (Drive Alembic, SyncBoard, MEMOIR, Hearth)
./server/deploy/scripts/run-migrations.sh --compose server/deploy/.env

# 5. Smoke-test public TLS 1.3 ingress, PQC signature headers, CORS & blocked internal routes
BASE_DOMAIN=your-domain.tld ./server/deploy/scripts/smoke-live-stack.sh
```

> **Live Infrastructure Integration Specs:** On a host with PostgreSQL 16 and Redis 7 running, execute `hearth`'s `internal-users.test.ts` and `phase-h3-sync.test.ts`, `memoir`'s API integration specs (`health.controller.spec.ts`), and `drive/backend`'s Alembic + `pytest -q tests/test_zk_pqc_api.py`.

---

## 3. Hardened Release Build — Part 2 (`android/`)

```bash
# 1. Generate an RSA-4096 PKCS12 release keystore OUTSIDE git (mode 0600)
./android/scripts/generate-release-keystore.sh /secure/path/vaultsync-release.jks vaultsync-release

# 2. Extract primary + backup TLS SPKI SHA-256 pins from your Nginx certificate chain
./android/scripts/extract-spki-pin.sh --cert server/deploy/certs/fullchain.pem
#    (or live: ./android/scripts/extract-spki-pin.sh drive.your-domain.tld:443)

# 3. Populate untracked config files (from *.example templates):
#    - android/vault-sync-android/keystore.properties   (note: PKCS12 requires keyPassword == storePassword)
#    - android/vault-sync-android/release.properties    (VAULT_PROD_DRIVE_URL, SPKI pins, Base64URL PUBLIC_KEY_BUNDLE_JSON)

# 4. Build the signed, R8-minified APK and verify it
cd android/vault-sync-android
./gradlew assembleRelease testDebugUnitTest
$ANDROID_HOME/build-tools/*/apksigner verify --verbose app/build/outputs/apk/release/app-release.apk
```

---

## 4. Packaging & Verifying a Signed `v1.0.0` Release

```bash
# Package server-deploy-v1.0.0.tar.gz + VaultSync-v1.0.0.apk + SHA256SUMS + PQCV v1 hybrid signature
./shared/scripts/package-release.sh v1.0.0 --sign-seeds-env /secure/path/release-sign.env

# Independently verify checksums and HYBRID-MLDSA87-ED25519 signature
python3 ./shared/scripts/verify-release-artifacts.py dist-release/v1.0.0

# Tag and push to trigger GitHub Actions publish-release job
git tag -a v1.0.0 -m "Release v1.0.0"
git push origin main --tags
```

---

## 5. Security Model Summary

- **Key Encapsulation:** Hybrid `ML-KEM-1024` (FIPS 203) + `X25519` (RFC 7748) combined via transcript-bound `HKDF-SHA3-256` (`DOMAIN_KEM = "PQC-VAULT-v1-HYBRID-KEM"`).
- **Digital Signatures:** Hybrid `ML-DSA-87` (FIPS 204) + `Ed25519` (RFC 8032), `PQCV v1` `4700`-byte wire format, used for both HTTP server response signatures (`HYBRID-MLDSA87-ED25519`) and release checksum signing.
- **Master KDF & Recovery Key:** `Argon2id` (`65536 KiB`, `t=3`, `p=1`, `32B` salt) + 53-character Crockford Base32 recovery key with Mod-37 checksum. Back up the recovery key offline — losing both passphrase and recovery key permanently prevents decryption.
- **Zero-WASM Browser CSP:** All web crypto uses pure-TS `@noble/*` packages (`0` `.wasm` files), preserving strict `script-src 'self'` CSPs.
- **Key Rotation:** Rotate server signing keys by updating `DRIVE_SERVER_SIGN_*` seeds, restarting `drive-backend`, fetching the new `GET /api/v1/vault/server-public-key`, and distributing the updated pin/bundle to Android release configs.
- **Never Commit Secrets:** `.gitignore` blocks `.env`, `.env.*`, `*.key`, `*.pem`, `*.jks`, `*.keystore`, `keystore.properties`, `release.properties`, `local.properties`, and `dist-release/`.
