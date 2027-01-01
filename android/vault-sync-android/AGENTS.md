# AGENTS.md — VaultSync Android (`ir.jklqw.vaultsync`)

## Project Overview
- **Role in `SUPER/` Ecosystem:** Zero-Knowledge Android Home Launcher + encrypted client for **Drive**, **SyncBoard**, **MEMOIR**, **Calendar**, **Gallery**, **Contacts**, **SMS**, **Calls**, **Bookmarks**, and **AI Chat**.
- **Stack:** Kotlin, Jetpack Compose (BOM `2026.02.01`), `minSdk = 26`, `targetSdk = 35`, `compileSdk = 37`, Java 17, AndroidX WorkManager.
- **Zero Third-Party Crypto/HTTP Policy (currently):** Uses native Android JCA (`javax.crypto`, `java.security`), native `HttpsURLConnection` + `SSLSocketFactory` (with TLS SPKI pinning & optional server signature verification), and native `SQLiteOpenHelper`. (External PQC dependencies such as BouncyCastle/liboqs/Tink/JNI may be added deliberately when rolling out ecosystem-wide Hybrid Post-Quantum Cryptography.)
- **Build & Test Command:**
  ```bash
  ./gradlew assembleDebug testDebugUnitTest
  ```

## Fast Map of Integration Seams (Edit Here First)

| Concern | Single-Point Entry File | Notes |
| :--- | :--- | :--- |
| **Swap Cryptography / Add Hybrid PQC** | `core/crypto/VaultCryptoEngine.kt` (`VaultCryptoRegistry`) | All 10 repositories, `DriveSyncEngine`, and `VaultBootstrapCodec` depend ONLY on `VaultCryptoEngine`. Swap `VaultCryptoRegistry.engineFactory` or `VaultCryptoRegistry.kdfProvider` in one place. |
| **Current Default Crypto** | `core/crypto/ZeroKnowledgeCrypto.kt` | PBKDF2-HMAC-SHA256 (600k) -> RFC 5869 HKDF-SHA256 (`salt = "jklqw-zero-knowledge-ecosystem-v1"`) -> domain-separated AES-256-GCM + HMAC-SHA256 blinded Drive blob IDs. |
| **Wire Envelope Schema (PQC-Ready)** | `core/model/VaultModels.kt` (`EncryptedEnvelope`) | Already supports forward-compatible optional fields `v`, `alg` (default `"AES-256-GCM"`), `kemCiphertext`, and `keyId` with zero SQLite migration needed. |
| **Drive Transport / REST Contract** | `core/integration/EcosystemAdapters.kt` (`EcosystemIntegrationRegistry.remoteDriveTransportFactory`) & `core/network/PinnedDriveClient.kt` | Default expects `GET/PUT/DELETE /api/v1/blobs` with `X-Vault-Data-Type`, `X-Blob-Kind`, `X-Ciphertext-SHA256`, `ETag`/`If-Match`. Swap `remoteDriveTransportFactory` if your Drive API differs. |
| **Sync Engine & Conflict Resolution** | `core/sync/DriveSyncEngine.kt` | Manifest-based bidirectional sync (`<prefix>/manifest.enc` under `KeyDomain.DRIVE_SYNC`), deterministic LWW (`updatedAt -> rev -> deviceId`), tombstone deletes, chunked gallery uploads. |
| **MEMOIR & SyncBoard Payload Mapping** | `core/integration/EcosystemAdapters.kt` (`MemoirPayloadMapper`, `SyncBoardPayloadMapper`) & `modules/notes/NotesAndSyncBoardRepo.kt` | Swap `EcosystemIntegrationRegistry.memoirPayloadMapper` or `syncBoardPayloadMapper` to align JSON schemas with web `MEMOIR` / `SyncBoard` without touching UI or SQLite. |
| **Cross-Device Vault Bootstrap** | `core/storage/VaultBootstrapCodec.kt` | `.zkcal.json` encrypted bundle export/import (`vaultId`, `saltBase64`, `kdf`, `verifier`, `envelopes`). |
| **TLS Pinning & Server Config** | `core/network/AllowedServerConfig.kt` & `app/src/main/res/xml/network_security_config.xml` | **Replace placeholder SPKI pins** in `network_security_config.xml` before pointing to a live server. |
| **AI Gateway Client** | `modules/ai/PinnedAiGatewayClient.kt` | Uses the same 4 network security barriers as Drive. |

## Module Namespaces, Drive Prefixes & HKDF Domains (`SyncModule`)
- `GALLERY`: `namespace="gallery"`, `prefix="gal"`, `domain="ecosystem:gallery:data:v1"` (+ chunks in `gal/chunk_<id>.enc`)
- `CALENDAR`: `namespace="calendar"`, `prefix="cal"`, `domain="ecosystem:calendar:data:v1"`
- `MEMOIR`: `namespace="memoir"`, `prefix="mem"`, `domain="ecosystem:memoir:bridge:v1"`
- `SYNCBOARD`: `namespace="syncboard"`, `prefix="sbd"`, `domain="ecosystem:syncboard:data:v1"` (holds `syncboard_doc`, `drive_folder`, and `launcher_layout` records)
- `CONTACTS`: `namespace="contacts"`, `prefix="cnt"`, `domain="ecosystem:contacts:data:v1"`
- `SMS`: `namespace="sms"`, `prefix="sms"`, `domain="ecosystem:sms:data:v1"`
- `CALLS`: `namespace="calls"`, `prefix="call"`, `domain="ecosystem:calls:data:v1"`
- `BOOKMARKS`: `namespace="bookmarks"`, `prefix="bmk"`, `domain="ecosystem:bookmarks:data:v1"`
- `AI_CHAT`: `namespace="aichat"`, `prefix="ai"`, `domain="ecosystem:ai-chat:data:v1"`
- Manifests: `<prefix>/manifest.enc` encrypted under `domain="ecosystem:drive:sync:v1"`

## Guardrails for Integration Agents
1. **Plaintext Never Touches Disk or Network:** `EncryptedVaultDb` stores only `EncryptedEnvelope` JSON rows. Wipe temporary key byte arrays via `.fill(0)` on `lock()`.
2. **JVM Unit Tests:** `app/src/test/java/ir/jklqw/vaultsync/CoreCodecsTest.kt` runs on the host JVM (currently 31 unit tests). Do not call Android stub `org.json.JSONObject` or `android.util.Base64` inside pure-JVM unit tests (use `java.util.Base64` for pure-Kotlin testable codecs).
3. **Full Specification:** See `ECOSYSTEM_INTEGRATION_AGENT_GUIDE.md` in this repository root for complete byte-for-byte wire schemas, HTTP headers, PQC migration checklist, and troubleshooting.
