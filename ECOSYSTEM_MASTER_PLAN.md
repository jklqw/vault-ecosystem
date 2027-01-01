# `SUPER/` Ecosystem Unification & Hybrid Post-Quantum Cryptography (PQC) — Master Plan

> **AUTHORITATIVE PERSISTENT BLUEPRINT FOR ALL AGENTS**
> Always read this file AND `ECOSYSTEM_PROGRESS.md` before starting any phase.
> Never make a local shortcut in an earlier phase that breaks a contract required by a future phase.

---

## 1. Workspace Topology (`/home/vbnm/Projects/SUPER`)

| Repo | Role | Stack | Test / Verify Command |
| :--- | :--- | :--- | :--- |
| `pqc_vault_suite-v2/pqc_vault` | Reference Hybrid PQC library + KAT oracle + optional FastAPI signing/crypto sidecar | Python >=3.10, `cryptography`, `liboqs 0.12.0` | `pytest -v` |
| `packages/ecosystem-pqc-ts` *(new in Phase 1)* | Shared pure-TS PQC + Drive Sync SDK (`@jklqw/ecosystem-pqc`) for all web & Node apps | TypeScript, `@noble/post-quantum`, `@noble/curves`, `@noble/hashes` (ZERO WASM) | `pnpm typecheck && pnpm test` |
| `Drive` | Central Zero-Knowledge blob store, vault bootstrap authority, user/quota authority, hybrid response signer, web vault UI | Python 3.14 FastAPI + Postgres 16 + Redis 7 + Nginx; React 18 Vite frontend | Backend: `DATABASE_URL='sqlite+aiosqlite:///:memory:' STORAGE_ROOT=/tmp/sfmp_ci_vault ENVIRONMENT=test pytest -q`; Frontend: `npm run build` |
| `vault-sync-android-main` | Zero-Knowledge Android Launcher & 9-module encrypted client (`GALLERY`, `CALENDAR`, `CONTACTS`, `SMS`, `AI_CHAT`, `CALLS`, `BOOKMARKS`, `MEMOIR`, `SYNCBOARD`) | Kotlin, Jetpack Compose, `minSdk = 26`, `targetSdk = 35`, Java 17, BouncyCastle `bcprov-jdk18on` | `./gradlew assembleDebug testDebugUnitTest` |
| `calendar-vault` | Local-first ZK Calendar & Planner web app (Jalali/Gregorian) | TypeScript, React 18, Vite 5 | `npm run typecheck && npm run build && npm test` |
| `MEMOIR` | Zero-Knowledge personal diary platform (`@memoir/crypto`, `@memoir/shared`, NestJS API, React 19 web) | pnpm, Node 22, NestJS 11, Prisma, React 19 | `pnpm typecheck && pnpm build && pnpm test` |
| `syncboard` | Real-time collaborative workspace (`WHITEBOARD`, `CODE`, `MARKDOWN`) via Yjs CRDT + WS + MinIO/S3 | pnpm, Node 22, NestJS 11, Prisma, React 19, Yjs | `pnpm typecheck && pnpm build && pnpm test` |
| `hearth` | Cloud sandbox platform bridging users, Strata, and Drive | pnpm, Node 22, Fastify 5, Prisma, Next.js 15 | `pnpm typecheck && pnpm test` |
| `strata` | Linux sandbox engine with encrypted FastCDC checkpoints (`STRB v2` → `STRB v3`) | Go 1.27.5 (`crypto/mlkem`, `crypto/ecdh`, `crypto/sha3`) | `make test build verify-vectors` |

---

## 2. Global Non-Negotiable Invariants (Keep Future Phases Safe)

1. **True Zero-Knowledge:** No backend (`Drive`, `MEMOIR`, `syncboard`, `hearth`) may ever receive, log, or store user vault master passphrases, unwrapped `DEK_root`, private PQC keys, or plaintext user records.
2. **Zero WASM CSP Conflicts in Browsers:** `MEMOIR`, `syncboard`, and `Drive` enforce `script-src 'self'` without `'wasm-unsafe-eval'`. Therefore `@jklqw/ecosystem-pqc` MUST use pure-TS `@noble/*` implementations (no WASM).
3. **Android JVM Testability (`minSdk = 26`):**
   - Use BouncyCastle lightweight API (`org.bouncycastle:bcprov-jdk18on`) directly — do NOT rely on Android's stripped built-in `"BC"` JCA provider name or API 33+ `Ed25519`.
   - Use `java.util.Base64` (never `android.util.Base64`) and avoid `org.json.JSONObject` inside pure crypto classes so all KAT tests run directly under host JVM `./gradlew testDebugUnitTest`.
4. **Drive CI Portability:** All new Alembic migrations and SQLAlchemy queries in `Drive/backend` must work on both PostgreSQL 16 (prod) and SQLite in-memory (`sqlite+aiosqlite:///:memory:` in CI).
5. **Dual-Read Backward Compatibility:** Clients write `v=2` Hybrid PQC envelopes and retain read compatibility for legacy `v=1` envelopes (`calendar-vault`/Android `AES-256-GCM`, `MEMOIR` v1 envelopes, `strata` `STRB v2`).
6. **Clean Git Discipline:** Commit inside each modified git repository at the end of every phase using conventional commits. Never leave broken builds or failing tests.

---

## 3. Canonical Hybrid Post-Quantum Cryptography Specification (Single Source of Truth)

### 3.1 Cryptographic Primitives (Anchored on `pqc_vault_suite-v2`)
- **Master KDF (v2):** `Argon2id` — `memorySize = 65536 KiB` (64 MiB), `iterations = 3`, `parallelism = 1`, `hashLength = 32 bytes`, `salt = 32 bytes` random (`base64url`, no padding).
  - Legacy `PBKDF2-SHA256` (`600,000` iters) kept ONLY for importing old `v1` `.zkcal.json` backups.
- **Hybrid KEM:** `ML-KEM-1024` (FIPS 203) + `X25519` (RFC 7748).
- **KEM Combiner (`HKDF-SHA3-256`, byte-for-byte identical to `pqc_vault/core.py`):**
  - `ikm = ss_mlkem1024(32) || ss_x25519(32)`
  - `salt = random(32)`
  - `info = b"PQC-VAULT-v1-HYBRID-KEM" || eph_x25519_pk(32) || recipient_x25519_pk(32) || SHA3-256(ml_kem_ct) || SHA3-256(recipient_ml_kem_pk)`
- **Hybrid Digital Signatures:** `ML-DSA-87` (FIPS 204) + `Ed25519` (RFC 8032), `DOMAIN_SIG = b"PQC-VAULT-v1-HYBRID-SIG"`.
  - Wire format: `b"PQCV"(4) || 0x01(1) || len_ed(2, BE) || len_pq(2, BE) || sig_ed25519(64) || sig_ml_dsa_87`.
- **Symmetric AEAD:** `AES-256-GCM` (12-byte random nonce, 16-byte auth tag appended).
- **Key ID (`kid`):** `SHA3-256(prefix || len(pk1):4B_be || pk1 || len(pk2):4B_be || pk2).hex[:16]` (matches `pqc_vault/keys.py`).
- **Base64 Encoding for `v=2` Envelopes:** Strictly **Base64URL without padding (`=`)** across all languages (Python, TypeScript, Kotlin, Go).

### 3.2 Unified Vault Key Hierarchy & Cross-Device Bootstrap
1. Client generates:
   - Random 32-byte `DEK_root`
   - Random 32-byte `RecoveryKey` (53-char Crockford Base32 + Mod-37 checksum, matching MEMOIR)
   - User Hybrid Encryption Keypair (`ML-KEM-1024 + X25519`, `encKid`)
   - User Hybrid Signing Keypair (`ML-DSA-87 + Ed25519`, `signKid`)
2. Derive:
   - `PassphraseKEK = HKDF-SHA3-256(ikm = argon2id(passphrase, kdfSalt), salt = kdfSalt, info = b"jklqw:zk:v2:passphrase-kek")`
   - `RecoveryKEK = HKDF-SHA3-256(ikm = recoveryRaw, salt = recoverySalt, info = b"jklqw:zk:v2:recovery-kek")`
3. Wrap `DEK_root` independently via `AES-256-GCM`:
   - `wrappedDek` (AAD = `"jklqw:zk:v2|dek-wrap|<vaultId>"`)
   - `recoveryWrappedDek` (AAD = `"jklqw:zk:v2|recovery-wrap|<vaultId>"`)
4. Wrap private PQC key bundle (`{ encPriv: {x25519, mlKem1024}, signPriv: {ed25519, mlDsa87} }`) using `DEK_root` → `wrappedKeyBundle` (AAD = `"jklqw:zk:v2|keybundle|<vaultId>"`).
5. Sync bootstrap object via `GET/PUT /api/v1/vault/bootstrap` on `Drive`.

### 3.3 Unified `EncryptedEnvelope v2` (Two Interoperable Modes)
- **Mode A — Per-Envelope Hybrid KEM (`alg = "ML-KEM-1024+X25519+AES-256-GCM"`):**
  - Fresh ephemeral `ML-KEM-1024 + X25519` encapsulation per envelope.
  - `kemCiphertext` = base64url(`salt(32) || eph_x25519_pk(32) || ml_kem_ct(1568)`), `keyId = recipientEncKid`.
  - Used for: module `EpochKey` wraps inside manifests, SyncBoard per-member `BoardKey` wraps, attachment `FileKey` wraps, cross-user sealed items, and standalone sensitive records.
- **Mode B — Hybrid-Epoch / Board Domain Key (`alg = "PQC-EPOCH-AES-256-GCM"`):**
  - Each module/board/epoch creates a random 32-byte `EpochKey` wrapped with **Mode A** inside `<prefix>/manifest.enc` or `BoardMember.wrappedBoardKey`, referenced by `keyId = "<epochId>"`.
  - Records derive `recordKey = HKDF-SHA3-256(EpochKey || DEK_root, b"jklqw-zero-knowledge-ecosystem-v2", domainInfo)` and encrypt with `AES-256-GCM`, AAD = `"v2|<namespace>|<id>|<alg>|<keyId>"`.
  - Gives full ML-KEM-1024 + X25519 quantum resistance without 1.6 KB overhead on every Yjs frame or SMS!
- **Blinded Drive Blob IDs:**
  - `K_blind = HKDF-SHA3-256(DEK_root, b"jklqw-zero-knowledge-ecosystem-v2", b"ecosystem:drive:blind-id:v2")`
  - `blobId = "<prefix>/rec_" + hex(HMAC-SHA3-256(K_blind, "record:" + recordId)).take(32) + ".enc"`
- **Strict Hash Semantics (Fixes Existing Android Discrepancy):**
  - `X-Ciphertext-SHA256` HTTP header & `ManifestEntry.wireSha256` = lowercase hex `SHA-256` of the **exact raw HTTP request/response body bytes**.
  - `EncryptedEnvelope.ciphertextSha256` = lowercase hex `SHA-256` of the **raw AEAD `ciphertext||tag` bytes**.
- **Hybrid Server Response Signature:**
  - `X-Server-Alg: HYBRID-MLDSA87-ED25519`, `X-Server-Timestamp`, `X-Server-Signature` (base64url of `PQCV` signature wire format) over `"<METHOD>|<PATH>|<TIMESTAMP>|<SHA256_HEX(BODY)>"`.

### 3.4 Canonical Cross-App Plaintext Schemas (Inside Ciphertext)
All synced records include deterministic LWW metadata: `id`, `createdAt`, `updatedAt` (ISO-8601 UTC), `deletedAt` (`null` or ISO-8601), `rev` (int >= 1), `deviceId`.
- **MEMOIR (`namespace="memoir"`, `prefix="mem"`):**
  `{ id, dayKey ("YYYY-MM-DD"), entryDate (ISO), title, bodyMarkdown, mood ("peaceful"|"reflective"|"grateful"|"melancholy"|"turbulent"|"focused"), tags[], isPinned, isTimeCapsule, unlockAt?, attachmentIds[], schemaVersion: 2, createdAt, updatedAt, deletedAt, rev, deviceId }`
- **Calendar (`namespace="calendar"`, `prefix="cal"`):**
  `event` & `task` records (`id, kind ("event"|"task"), title, description/notes, dayKey, startTime, endTime, allDay, color, tags[], completed?, priority?, recurrence?, memoirLinks[], createdAt, updatedAt, deletedAt, rev, deviceId`).
- **SyncBoard (`namespace="syncboard"`, `prefix="sbd"`):**
  - `kind="syncboard_doc"`: `{ id, kind, title, docType ("MARKDOWN"|"CODE"|"WHITEBOARD"|"DOC"|"SHEET"|"IMPORTED_FILE"), content (UTF-8 or "base64:..."), yjsSnapshotBase64?, mimeType, language?, folderPath, sizeBytes, sourceAppHint, createdAt, updatedAt, deletedAt, rev, deviceId }`
  - `kind="drive_folder"`: `{ id, kind, name, parentPath, createdAt, updatedAt, deletedAt, rev, deviceId }`
  - `kind="launcher_layout"` (Android-only backup; all web SyncBoard clients MUST ignore unknown `kind` values).

---

## 4. 8-Phase Execution Roadmap

### Phase 0 — Canonical Spec & Cross-Language KAT Oracle (`pqc_vault_suite-v2`)
- Write `/home/vbnm/Projects/SUPER/ECOSYSTEM_PQC_SPEC.md` (exact byte layouts, AADs, schemas, error codes).
- Add KAT generator in `pqc_vault_suite-v2/pqc_vault` emitting `/home/vbnm/Projects/SUPER/shared/pqc-kat-vectors.json` covering Argon2id, HKDF-SHA3-256, blinded blob IDs, ML-KEM-1024+X25519 (`PQCV v1` + `EncryptedEnvelope v2` Mode A & Mode B), and ML-DSA-87+Ed25519 (including HTTP server signature).
- **Gate 0:** `pytest -v` passes 100% in `pqc_vault_suite-v2/pqc_vault`.

### Phase 1 — Shared Pure-TS PQC & Drive Sync SDK (`SUPER/packages/ecosystem-pqc-ts`)
- Create `@jklqw/ecosystem-pqc` using `@noble/post-quantum`, `@noble/curves`, `@noble/hashes` (ZERO WASM).
- Implement Argon2id + legacy PBKDF2, ML-KEM-1024+X25519, ML-DSA-87+Ed25519, `VaultCryptoV2` (Mode A & Mode B + v1 dual-read), blinded IDs, `ServerSignatureVerifier`, and `DriveBlobSyncClient`.
- **Gate 1:** Vitest verifies every golden vector in `SUPER/shared/pqc-kat-vectors.json` + round-trip tests; `tsc --noEmit` passes.

### Phase 2 — `Drive` Backend: ZK Blob API, Vault Bootstrap, Hybrid Signatures & Bug Fixes
- Alembic migration + models: `user_vault_bootstraps` and `user_zk_blobs` (SQLite + Postgres portable).
- Public JWT-authenticated routes: `GET/PUT /api/v1/vault/bootstrap`, `GET /api/v1/vault/server-public-key`, `GET /api/v1/blobs`, `GET/PUT/DELETE /api/v1/blobs/{blob_id:path}` (`ETag`/`If-Match` 412, `X-Ciphertext-SHA256` 400/422, quota lock, strict path regex).
- Hybrid `HYBRID-MLDSA87-ED25519` response signing middleware + updated CORS headers.
- Fix Drive audit bugs: add `httpx` to `requirements.txt`, fix `TokenRevocationStore` Redis recovery, fix folder move-cycle/lock checks & file rename extension allowlist, fix `PUT /v1/blobs/{id}` SHA-256 & quota lock, exclude `/v1/*` and `/api/v1/blobs*` from SPA CSP, bump Nginx to `32M`, remove plaintext password forwarding in `hearth_account_sync.py`.
- **Gate 2:** `Drive/backend` `pytest -q` passes 100% including new ZK blob/bootstrap/signature tests.

### Phase 3 — `vault-sync-android-main`: Hybrid PQC Engine, Drive Bootstrap & Security Hardening
- Add `org.bouncycastle:bcprov-jdk18on` to `app/build.gradle.kts`.
- Implement `HybridPqCryptoEngine : VaultCryptoEngine` (lightweight BC API + `java.util.Base64`) and register in `VaultCryptoRegistry`.
- Upgrade `ServerSignatureVerifier` for `HYBRID-MLDSA87-ED25519` (works on API 26+).
- Add `/api/v1/vault/bootstrap` client & UI flow, fix `wireSha256` vs `ciphertextSha256`, add Gallery chunk pull/reassembly, align `MemoirPayloadMapper`/`SyncBoardPayloadMapper`/`CalendarSyncCollector` to canonical v2 schemas.
- Fix Android audit bugs: encrypt `authToken` in AndroidKeyStore, add auth-bound biometric option, upgrade SMS `[ZK1]`→`[ZK2]` (with `[ZK1]` decrypt fallback), strip local `attachmentPath` before sync, clean up `network_security_config.xml`.
- **Gate 3:** `PqcKatTest.kt` passes all vectors from `SUPER/shared/pqc-kat-vectors.json` + `./gradlew assembleDebug testDebugUnitTest` passes 100%.

### Phase 4 — `calendar-vault` & `MEMOIR`: Unified PQC + Drive Bidirectional Sync
- **`calendar-vault`:** Wire `@jklqw/ecosystem-pqc`, connect `HttpDriveAdapter` to real Drive `/api/v1/vault/bootstrap` & `/api/v1/blobs/*`, fix `HttpMemoirAdapter` (remove nonexistent `/api/v1/memories/envelopes`), add Vitest KAT + sync tests.
- **`MEMOIR`:** Upgrade `@memoir/crypto` via `@jklqw/ecosystem-pqc` (v2 Hybrid PQC + v1 dual-read, zero WASM CSP conflicts), add Drive `mem/` sync bridge + `dayKey`/`rev`/`deviceId` LWW metadata.
- Fix MEMOIR audit bugs: `express.json({ limit: '16mb' })` in `apps/api/src/main.ts`, Redis revocation check in `AuthGuard`, include attachment blobs in `BackupsService`, fix Dockerfile `tsconfig.json` copy paths.
- **Gate 4:** `calendar-vault` and `MEMOIR` typecheck, build, and tests pass 100%.

### Phase 5 — `syncboard`: Hybrid PQC E2EE Workspaces, Drive `sbd/` Bridge & Bug Fixes
- Integrate `@jklqw/ecosystem-pqc`: per-board `BoardKey` wrapped per member with `ML-KEM-1024 + X25519` (`BoardMember.wrappedBoardKey` migration), client-side AES-256-GCM encryption of Yjs WS sync frames & S3 media assets.
- Add Drive `sbd/` sync bridge for `MARKDOWN`/`CODE`/`WHITEBOARD` snapshots compatible with `vault-sync-android-main`.
- Fix SyncBoard audit bugs: share `@syncboard/shared` with `apps/server`, add `X-Requested-With: XMLHttpRequest` to `apiFetch` (fixes logout 403), fix `templates.ts` invalid elements, hash `Board.shareToken` (`SHA-256`).
- **Gate 5:** `syncboard` `pnpm typecheck && pnpm build && pnpm test` pass 100%.

### Phase 6 — `Drive/sfmp-frontend`, `hearth`, & `strata`: Complete Ecosystem PQC Coverage
- **`Drive/sfmp-frontend`:** Integrate `@jklqw/ecosystem-pqc` + add client-side Encrypted Vault browser (`sbd/`, `mem/`, `cal/`, `gal/`).
- **`strata` (Go 1.27.5):** Enforce TLS 1.3 + `X25519MLKEM768`, add `STRB v3` Hybrid PQC (`crypto/mlkem` + `X25519` + `HKDF-SHA3-256`, keeping `STRB v2` read compatibility), update `scripts/verify-crypto-vectors.py` against `pqc-kat-vectors.json`, wire mTLS client cert loading & align `OwnerNamespace()` docs.
- **`hearth`:** Remove plaintext password forwarding in `drive-account-sync.ts`, wire `strata-hooks` (replace `noopHandler`), include `driveBlobsBytes` in `usage-aggregator.ts`, fix `seed.ts` demo password hash.
- **Gate 6:** `Drive/sfmp-frontend` build, `strata` `make test build verify-vectors`, and `hearth` `pnpm typecheck && pnpm test` pass 100%.

### Phase 7 — Cross-Platform E2E Interop Verification & Final Hardening Report
- Run automated cross-language interop suite: Python (`pqc_vault`) ↔ TS (`@jklqw/ecosystem-pqc`) ↔ Kotlin (`vault-sync-android-main`) ↔ Go (`strata`) on `pqc-kat-vectors.json`.
- Verify live round-trip sync (MEMOIR entry + Calendar event + SyncBoard Markdown doc) between Android, Drive `/api/v1/blobs`, and Web clients with `ETag`, `X-Ciphertext-SHA256`, and `HYBRID-MLDSA87-ED25519` signature verification.
- Finalize `ECOSYSTEM_PROGRESS.md` with deployment checklist (env vars, TLS SPKI pins, PQC sidecar config).
