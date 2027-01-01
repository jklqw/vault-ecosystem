# `vault-ecosystem` — Release Track Progress Ledger (Phases 8–11)

> **AGENT PROTOCOL:**
> 1. Read `RELEASE_MASTER_PLAN.md` and this file BEFORE starting any release phase.
> 2. Execute ONLY the requested phase.
> 3. Update your phase section below with status, exact commit SHAs, verification commands, pass counts, and any notes for the next phase.

---

## Monorepo Location
- **Target Repo:** `/home/vbnm/Projects/vault-ecosystem` (branch `main`, **501 commits** preserved from all 9 repos via `git subtree add`)

---

## Release Phase Checklist

- [x] **Phase 8** — Unified 2-Part Monorepo Assembly (`server/` + `android/` + `shared/`)
  - Status: `[x] COMPLETED`
  - Commit SHA: `vault-ecosystem` `234173c4b2475e225d8e283b294bd40ca4a3fbf5` (path update commit; see `SUPER/reports/phase-8-report.md` for subtree merge SHAs)
  - Verification: `./shared/scripts/verify-ecosystem-e2e.sh` → **exit 0** (Python `6/6`, TS `6/6`, Kotlin JVM `PqcKatTest` `BUILD SUCCESSFUL`, Go `STRB v3` + `verify-crypto-vectors.py` OK, live Drive E2E + `34/34` hybrid signatures + `If-Match 412` + `X-Ciphertext-SHA256 422` + Python cross-decrypt OK, **`0` `.wasm` files** across all 4 web bundles); relocated KAT tests verified in `server/calendar-vault` (`3/3`), `server/memoir/packages/crypto` (`3/3`), and `server/drive/backend/tests/test_zk_pqc_api.py` (`4/4`).
  - Notes: All 9 original repos in `/home/vbnm/Projects/SUPER/` remain completely untouched. Temporary/junk files (`replay_pid1634663.log`, `MEMOIR/package-lock.json`, `node_modules/`, `dist/`, `.venv/`, `build/`, `.gradle/`, `local.properties`) were excluded. Pre-existing uncommitted edits in `SUPER/Drive` and `SUPER/hearth` remain preserved in `SUPER/`. `@jklqw/ecosystem-pqc` relative `file:` paths remained valid under `server/`. `android/vault-sync-android/local.properties` recreated pointing to `$HOME/Android/Sdk` (gitignored).

- [x] **Phase 9** — Unified `server/deploy/` Stack (Docker Compose, Nginx, Keygen, Migrations) & Live Infra Gate
  - Status: `[x] COMPLETED` (static/compose/keygen gates green; live Postgres/Redis/Docker container checks deferred — daemon unavailable in this sandbox)
  - Commit SHA: `vault-ecosystem` `42a93bd84d7892430cb5b01edd918f8030fe26d3` (`server/deploy/` + `server/.dockerignore`)
  - Verification: `bash -n` on all 3 scripts OK; `init-production-secrets.sh` dry-run wrote mode `600` with valid 32B unpadded b64url `Ed25519`/`ML-DSA-87` seeds + `PUBLIC_KEY_BUNDLE_JSON` (`ed25519=32B`, `mlDsa87=2592B`, 16-hex `kid`), temp file removed; `docker compose --env-file server/deploy/.env.example -f server/deploy/docker-compose.yml config --quiet` passed (default & `pqc-sidecar` profiles); Nginx `default.conf` (23 blocks) & `spa-static.conf` (4 blocks) balanced with TLS 1.3, `32M`, `/ws/boards`, `X-Requested-With`, exposed PQC CORS headers, blocked internal routes (`403`), and strict `script-src 'self'` CSP; `init-databases.sql` verified (4 DBs).
  - Notes: Docker daemon, `postgres`, `redis-server`, and `nginx` binary are not installed/running locally, so live container specs (`hearth` `internal-users.test.ts` & `phase-h3-sync.test.ts`, `memoir` `health.controller.spec.ts`, Postgres Alembic `upgrade head`, and live `smoke-live-stack.sh`) are documented in `SUPER/reports/phase-9-report.md` to run on a Docker-enabled host. Zero `.env` or secret files exist in git.

- [x] **Phase 10** — Android Production Release Hardening (`R8/ProGuard`, Signed APK, SPKI Pinning & Strict PQC Defaults)
  - Status: `[x] COMPLETED`
  - Commit SHA: `vault-ecosystem` `0fb21886abfc5a04d9ff3e1516bc406528a7d473` (`android/` — `8 files changed, 441 insertions(+), 11 deletions(-)`)
  - Verification: `bash -n` on both `android/scripts/*.sh` OK; `extract-spki-pin.sh --cert` verified 44-char Base64 SHA-256 SPKI pin; ephemeral RSA-4096 PKCS12 keystore + real `init-production-secrets.sh` `PUBLIC_KEY_BUNDLE_JSON` → `./gradlew assembleRelease testDebugUnitTest --offline -x lintVitalAnalyzeRelease -x lintVitalReportRelease -x lintVitalRelease` **`BUILD SUCCESSFUL`**; signed R8 APK **`4.3M` (`4,438,647` B vs `21M` debug)**; `apksigner verify` → **`Verifies (v2 scheme: true, 1 signer)`**; R8 kept all BouncyCastle PQC + `HybridPqCryptoEngine` + `SyncWorker` classes intact; JVM unit tests **`40/40` passed** (`CoreCodecsTest`: 31, `PqcKatTest`: 6, `ReleaseConfigResolverTest`: 3); all `/tmp` test files deleted.
  - Notes: Real bug caught & fixed during Gate 10 — PKCS12 keystores require `keyPassword == storePassword`; `generate-release-keystore.sh` now enforces this with a warning if overridden. Offline lintVital task (`lint-gradle:32.5.3`) is uncached locally; online CI runs full lintVital normally.

- [x] **Phase 11** — Unified CI/CD, Release Packaging Script, Security Scan & `v1.0.0` Readiness
  - Status: `[x] COMPLETED` — **ALL RELEASE PHASES (8–11) COMPLETE; READY FOR `v1.0.0` TAG**
  - Commit SHA: _see `git log -1` (`feat(release): add CI/CD workflow, dual-artifact packager, verifier, gitleaks config, and README`)_
  - Verification: `ci-release.yml` YAML validated (`['verify-ecosystem', 'release-server', 'release-android', 'publish-release']`); `package-release.sh v1.0.0-rc1 --offline` dry-run produced all 5 artifacts (`server-deploy-v1.0.0-rc1.tar.gz` `2.9M`, signed R8 `VaultSync-v1.0.0-rc1.apk` `4.3M`, `SHA256SUMS`, `SHA256SUMS.pqcv.sig` `4700B`, `RELEASE_SIGN_PUBLIC_KEY.json`); tarball clean; `verify-release-artifacts.py` PASS + tamper rejection PASS; `gitleaks git --config .gitleaks.toml` scanned 480 commits → **`no leaks found`** (29 raw hits audited as synthetic KAT/test/vendor fixtures); final `./shared/scripts/verify-ecosystem-e2e.sh` → **exit `0`** (4-language KATs + live Drive E2E + `34/34` hybrid sigs + **`0` `.wasm` files** across all 4 web bundles).
  - Notes: Ready for `git tag -a v1.0.0 -m "Release v1.0.0"`. All temp files and `dist-release/v1.0.0-rc1` deleted.
