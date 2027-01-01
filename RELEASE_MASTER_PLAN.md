# `vault-ecosystem` — Monorepo Assembly, Production Hardening & `v1.0.0` Release Plan (Phases 8–11)

> **AUTHORITATIVE PERSISTENT BLUEPRINT FOR RELEASE PHASES (8–11)**
> Read this file, `RELEASE_PROGRESS.md`, `ECOSYSTEM_MASTER_PLAN.md`, and `ECOSYSTEM_PQC_SPEC.md` before executing any phase.
> Goal: Consolidate all 9 verified repos from `/home/vbnm/Projects/SUPER` into a single two-part release Monorepo (`server/` + `android/` + `shared/`), complete all production deployment & live-infrastructure gates, harden the signed Android Release APK, and prepare the `v1.0.0` release.

---

## 1. Target Monorepo Structure (`/home/vbnm/Projects/vault-ecosystem`)

```text
vault-ecosystem/
├── server/                         # PART 1: All backends, web apps, shared TS PQC & deployment stack
│   ├── drive/                      # Drive FastAPI backend + React frontend
│   ├── memoir/                     # MEMOIR NestJS API + React web + @memoir/*
│   ├── syncboard/                  # SyncBoard NestJS + Yjs WS + React web + @syncboard/shared
│   ├── calendar-vault/             # Calendar web client
│   ├── hearth/                     # Cloud sandbox bridge (Fastify + Next.js + workers)
│   ├── strata/                     # Go 1.27.5 Linux sandbox engine (PQ TLS 1.3 + STRB v3)
│   ├── pqc-vault/                  # Python Hybrid PQC reference & optional signing sidecar
│   ├── packages/
│   │   └── ecosystem-pqc-ts/       # @jklqw/ecosystem-pqc (Pure-TS, Zero-WASM)
│   └── deploy/                     # Unified production deployment stack
│       ├── docker-compose.yml      # Full stack (Postgres 16, Redis 7, MinIO, all apps, Nginx)
│       ├── nginx/                  # Reverse proxy (TLS 1.3, 32M body, CORS, X-Requested-With, strict CSP)
│       ├── scripts/
│       │   ├── init-production-secrets.sh  # Generates strong secrets + HYBRID-MLDSA87-ED25519 keys
│       │   ├── run-migrations.sh           # Runs Alembic + Prisma migrations for all 4 DB services
│       │   └── smoke-live-stack.sh         # Live Postgres/Redis/Nginx CORS + 32M + PQC verification
│       └── .env.example
├── android/                        # PART 2: Android Launcher & Zero-Knowledge Client
│   ├── vault-sync-android/         # Kotlin/Compose app (signed R8 Release APK/AAB)
│   └── scripts/
│       ├── generate-release-keystore.sh    # Creates release.jks outside git
│       └── extract-spki-pin.sh             # Extracts primary + backup TLS SPKI SHA-256 pins
├── shared/                         # Shared contracts, KAT vectors & cross-language E2E verifier
│   ├── ECOSYSTEM_PQC_SPEC.md
│   ├── pqc-kat-vectors.json
│   └── scripts/
│       ├── verify-ecosystem-e2e.sh
│       ├── verify_live_e2e.mjs
│       └── verify_live_e2e_python.py
├── .github/workflows/
│   └── ci-release.yml              # 4-language KAT + E2E + Zero-WASM + Server & Android Release jobs
├── .gitignore                      # Blocks .env, *.jks, keystore.properties, local.properties, private keys
├── RELEASE_MASTER_PLAN.md
├── RELEASE_PROGRESS.md
└── README.md
```

---

## 2. Non-Negotiable Release Invariants

1. **Zero Secrets Committed:** Never commit `.env`, `*.jks`, `keystore.properties`, `local.properties`, `DRIVE_SERVER_SIGN_*` private seeds, or TLS private keys. Verify with `gitleaks` or secret scan before tagging.
2. **Zero WASM Regression:** All four web bundles (`server/calendar-vault/dist`, `server/memoir/apps/web/dist`, `server/syncboard/apps/web/dist`, `server/drive/frontend/dist`) MUST maintain `0` `.wasm` files and strict `script-src 'self'` CSP.
3. **4-Language KAT Parity Preserved:** After moving projects into `server/` and `android/`, Python, TypeScript, Kotlin JVM, and Go must all pass `shared/pqc-kat-vectors.json` via `shared/scripts/verify-ecosystem-e2e.sh`.
4. **No Source Repos Destroyed:** Build `/home/vbnm/Projects/vault-ecosystem` cleanly from `/home/vbnm/Projects/SUPER` without deleting the original `SUPER/` folders until the user confirms the new monorepo passes every gate.

---

## 3. Release Execution Phases (Phases 8–11)

### Phase 8 — Unified 2-Part Monorepo Assembly (`server/` + `android/` + `shared/`)
1. **Audit & clean staging copies (do not lose valid work):**
   - Inspect pre-existing dirty files in `SUPER/Drive` and `SUPER/hearth`; exclude temporary/junk files (`replay_pid1634663.log`, untracked `MEMOIR/package-lock.json`, `node_modules/`, `dist/`, `.venv/`, `build/`, `.gradle/`, `local.properties`).
2. **Assemble `/home/vbnm/Projects/vault-ecosystem` (`main` branch):**
   - Import all 9 repos into `server/` and `android/vault-sync-android/` preserving git history via `git subtree add` (from clean committed HEADs).
   - Copy `ECOSYSTEM_PQC_SPEC.md`, `shared/pqc-kat-vectors.json`, and `scripts/verify-ecosystem-e2e*` into `shared/`.
   - Copy `ECOSYSTEM_MASTER_PLAN.md`, `ECOSYSTEM_PROGRESS.md`, `RELEASE_MASTER_PLAN.md`, and `RELEASE_PROGRESS.md` into the monorepo root.
   - Add a comprehensive root `.gitignore` blocking `.env`, `*.jks`, `keystore.properties`, `local.properties`, private keys, build artifacts, and caches.
3. **Fix all relative paths after relocation:**
   - Update `@jklqw/ecosystem-pqc` `file:` references in `server/calendar-vault/package.json`, `server/drive/frontend/package.json`, `server/memoir/packages/crypto/package.json`, and `server/syncboard/packages/shared/package.json` to point to `server/packages/ecosystem-pqc-ts`.
   - Update relative paths to `shared/pqc-kat-vectors.json` in `server/pqc-vault/pqc_vault/tests/test_kat_vectors.py`, `server/packages/ecosystem-pqc-ts/tests/kat.test.ts`, `android/vault-sync-android/app/src/test/java/ir/jklqw/vaultsync/PqcKatTest.kt`, `server/strata/internal/crypto/strb_v3_test.go`, `server/strata/scripts/verify-crypto-vectors.py`, and `shared/scripts/verify-ecosystem-e2e.sh` + `.mjs` + `.py`.
4. **Gate 8:** Run `shared/scripts/verify-ecosystem-e2e.sh` inside `/home/vbnm/Projects/vault-ecosystem` and verify exit code `0` (all 4 languages pass KATs + live Drive E2E + `0` `.wasm` across all 4 web bundles).

### Phase 9 — Unified `server/deploy/` Stack, Keygen, DB Migrations & Live Postgres/Redis Gate
1. **Unified Reverse Proxy (`server/deploy/nginx/default.conf`):**
   - Route `/drive/` or dedicated subdomains for Drive, MEMOIR, SyncBoard, Calendar, Hearth; enforce TLS 1.3 (`ssl_protocols TLSv1.3`), `client_max_body_size 32M`, pass `X-Requested-With` header for SyncBoard CSRF, expose CORS headers (`ETag`, `X-Ciphertext-SHA256`, `X-Server-Alg`, `X-Server-Timestamp`, `X-Server-Signature`) across web origins, and maintain strict `script-src 'self'` CSP.
2. **Unified `server/deploy/docker-compose.yml` & `.env.example`:**
   - Shared infrastructure: PostgreSQL 16 (with init script creating separate databases `drive_db`, `memoir_db`, `syncboard_db`, `hearth_db`), Redis 7, MinIO, plus service definitions for `drive-backend`, `drive-frontend`, `memoir-api`, `memoir-web`, `syncboard-server`, `syncboard-web`, `calendar-vault`, `hearth-api`, `hearth-web`, optional `pqc-vault` sidecar (internal network only), and `nginx`.
3. **Production Key & Secret Bootstrapper (`server/deploy/scripts/init-production-secrets.sh`):**
   - Generates strong random secrets (`SECRET_KEY`, `JWT_SECRET`, `SESSION_SECRET`, `RUNNER_SHARED_SECRET`, `DRIVE_SANDBOX_SERVICE_TOKEN`, `PQC_VAULT_API_KEY`, DB/MinIO passwords).
   - Generates real production `HYBRID-MLDSA87-ED25519` server signing seeds (`DRIVE_SERVER_SIGN_ED25519_PRIV_B64U` and `DRIVE_SERVER_SIGN_MLDSA87_SEED_B64U`) using `pqc_vault.ecosystem.sign_keypair_from_seeds`, prints `EXPECTED_SERVER_KID` and the JSON public key bundle (ready to pin in Android), and writes `server/deploy/.env` with `chmod 600`.
4. **Unified Database Migration Runner (`server/deploy/scripts/run-migrations.sh`):**
   - Runs all 4 production migrations in order with clear exit checks:
     1. `server/drive/backend`: `alembic upgrade head` (through `0005_zk_vault_and_blobs`)
     2. `server/syncboard/apps/server`: `pnpm --filter server exec prisma migrate deploy` (including `20270101000000_pqc_e2ee_and_hashed_share_token`)
     3. `server/memoir/apps/api`: `prisma migrate deploy`
     4. `server/hearth`: `pnpm db:migrate`
5. **Live Infrastructure Integration Gate (`Gate 9`):**
   - Validate `docker compose config` (syntax & env completeness).
   - If Docker/PostgreSQL/Redis are available locally, start ephemeral Postgres 16 + Redis 7 and execute the remaining Phase 7 live-infra specs:
     - `server/hearth`: `pnpm --filter @ide/api exec vitest run src/routes/internal-users.test.ts` and `pnpm --filter @hearth/sync-worker exec vitest run src/phase-h3-sync.test.ts`
     - `server/memoir`: `apps/api` integration specs including `health.controller.spec.ts`
     - `server/drive/backend`: Alembic `upgrade head` against real PostgreSQL + live `GET /api/v1/vault/server-public-key` + Nginx CORS/`32M` config validation.
   - If Docker daemon is unavailable in the sandbox, run static/syntax validation (`docker compose config`, Nginx config lint, dry-run keygen script verification) and explicitly document any deferred live-container checks in `reports/phase-9-report.md`.

### Phase 10 — Android Production Release Hardening (`android/vault-sync-android`)
1. **R8 / ProGuard Minification & BouncyCastle Rules:**
   - Enable `isMinifyEnabled = true` and `isShrinkResources = true` in `release` build type (`app/build.gradle.kts`).
   - Write comprehensive `app/proguard-rules.pro` preserving BouncyCastle lightweight PQC primitives (`org.bouncycastle.pqc.**`, `org.bouncycastle.crypto.**`), Compose/WorkManager workers (`SyncWorker`, `VaultInCallService`, `VaultCallScreeningService`, `VaultFirewallVpnService`, `VaultNotificationListenerService`), and JSON/codec classes.
2. **Release BuildConfig Injection (Zero Hardcoded Secrets in Git):**
   - Support optional `release.properties` / Gradle properties / env vars (`VAULT_PROD_DRIVE_URL`, `VAULT_PROD_ALLOWED_HOSTS`, `VAULT_PROD_SPKI_PINS`, `VAULT_PROD_SERVER_PUBKEY_B64U`, `VAULT_PROD_STRICT_SIG=true`, `VAULT_PROD_AUTH_BOUND_BIO=true`) exposed via `BuildConfig` so release builds default cleanly to `useLocalMockDrive = false`, `strictSignatureCheck = true`, and `authBoundBiometric = true` when configured, while debug builds remain sandbox-friendly.
3. **Release Signing & Pinning Helper Scripts:**
   - Wire `signingConfigs.create("release")` in `app/build.gradle.kts` reading from untracked `keystore.properties` or env vars (`VAULT_KEYSTORE_PATH`, `VAULT_KEYSTORE_PASSWORD`, `VAULT_KEY_ALIAS`, `VAULT_KEY_PASSWORD`) with graceful fallback if unset during unsigned CI checks.
   - Add `android/scripts/generate-release-keystore.sh` (creates PKCS12/JKS keystore outside git) and `android/scripts/extract-spki-pin.sh` (extracts primary + backup Base64 TLS SPKI SHA-256 pins via `openssl`).
4. **Gate 10:** Generate a temporary ephemeral test keystore in `/tmp`, run `./gradlew assembleRelease testDebugUnitTest --offline` (confirming R8 minification does NOT break BouncyCastle ML-KEM-1024 / ML-DSA-87 / Argon2id or any services), verify signed APK integrity with `apksigner verify` (if installed), remove `/tmp` test keystore, and commit cleanly.

### Phase 11 — Unified CI/CD, Security Audit & `v1.0.0` Dual-Artifact Release Packaging
1. **GitHub Actions CI/CD (`.github/workflows/ci-release.yml`):**
   - `verify-ecosystem`: runs 4-language KAT oracle + live Drive E2E + Zero-WASM check + secret scan (`gitleaks`).
   - `release-server`: builds/validates server Docker images & packages `server-deploy-${TAG}.tar.gz` + `SHA256SUMS`.
   - `release-android`: builds signed `VaultSync-${TAG}.apk` from GitHub Secrets (`VAULT_KEYSTORE_B64`, `VAULT_KEYSTORE_PASSWORD`, `VAULT_KEY_ALIAS`, `VAULT_KEY_PASSWORD`), generates `SHA256SUMS`, and signs release checksums with `HYBRID-MLDSA87-ED25519` (`pqc_vault`).
2. **Release Packaging Script (`shared/scripts/package-release.sh`):**
   - Produces clean local release artifacts in `dist-release/` (gitignored): `server-deploy-v1.0.0.tar.gz`, `VaultSync-v1.0.0.apk`, `SHA256SUMS`, and `SHA256SUMS.pqcv.sig`.
3. **Final Root `README.md` & Security Audit:**
   - Document the 2-part architecture (**Server** + **Android**), exact deployment commands, key rotation, recovery key handling, and APK verification instructions.
   - Run final secret scan + full `shared/scripts/verify-ecosystem-e2e.sh` + verify clean `git status` across the monorepo, ready for `git tag -a v1.0.0 -m "Release v1.0.0"`.
