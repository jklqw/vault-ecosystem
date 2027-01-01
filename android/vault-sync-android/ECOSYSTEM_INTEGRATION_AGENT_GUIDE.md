# VaultSync Android — Ecosystem Integration Guide (Drive, SyncBoard, MEMOIR & Hybrid PQC)

**Repository:** `vault-sync-android-main` (Android Application ID: `ir.jklqw.vaultsync`)
**Stack:** Kotlin, Jetpack Compose (BOM `2026.02.01`), `minSdk = 26`, `targetSdk = 35`, `compileSdk = 37`, Java 17.
**Build & Test Command:**
```bash
./gradlew assembleDebug testDebugUnitTest
```

---

## 1. System Architecture & Data Pipeline

All 9 modules follow a **Local-First, Zero-Knowledge** architecture:

1. **Module Repository (`modules/*`)** constructs a plaintext `JSONObject` record containing deterministic LWW metadata (`updatedAt`, `rev`, `deviceId`, `deletedAt`).
2. **Pluggable Crypto Engine (`core/crypto/VaultCryptoEngine.kt`)** encrypts the record into an `EncryptedEnvelope` using a domain-separated key derived from the user's vault master secret.
3. **Local Encrypted SQLite (`core/storage/EncryptedVaultDb.kt`)** stores **only ciphertext envelopes** (`envelopes(id, namespace, updated_at, envelope_json)`) and vault metadata (`vault_meta(meta_key, meta_value)`). No plaintext records ever hit SQLite.
4. **Sync Engine (`core/sync/DriveSyncEngine.kt`)** reconciles each `SyncModule` against the active `DriveTransport` (`LocalMockDriveTransport` in offline sandbox mode, or the remote transport from `EcosystemIntegrationRegistry` when connected).
5. **Orchestrator (`core/VaultManager.kt`)** instantiates `crypto` via `VaultCryptoRegistry.createEngine()` and `pinnedHttpsTransport` via `EcosystemIntegrationRegistry.createRemoteDriveTransport(...)`, wiring all repositories and `DriveSyncEngine`.

---

## 2. Cryptography Map & Swapping to Post-Quantum Cryptography (Hybrid PQC)

All cryptographic logic is decoupled behind `VaultCryptoEngine` so an integration agent can swap ciphers, KDFs, or adopt a shared ecosystem **Hybrid Post-Quantum Cryptography (PQC)** scheme (e.g., `ML-KEM-768/1024 + X25519 + AES-256-GCM` or `Argon2id + HKDF-SHA3/SHA256`) without refactoring module repositories or UI screens.

### 2.1 Exact Crypto File Locations

| File | Responsibility |
| :--- | :--- |
| `core/crypto/VaultCryptoEngine.kt` | **Pluggable interface & `VaultCryptoRegistry`.** Every repository (`NotesAndSyncBoardRepo`, `CalendarSyncCollector`, `ContactsSyncCollector`, `SmsVaultManager`, `CallVaultManager`, `BookmarkManager`, `GallerySyncCollector`, `AiChatVaultManager`), `DriveSyncEngine`, and `VaultBootstrapCodec` depends ONLY on `VaultCryptoEngine`. |
| `core/crypto/ZeroKnowledgeCrypto.kt` | **Default implementation** of `VaultCryptoEngine`: `PBKDF2WithHmacSHA256` (600,000 iters) -> RFC 5869 HKDF-SHA256 -> AES-256-GCM (`iv` = 12B, 128-bit tag, AAD = `"v<v>|<namespace>|<id>"`) + HMAC-SHA256 blinded blob IDs + `[ZK1:...]` SMS E2EE. Also hosts static utility helpers (`sha256`, `hmacSha256`, `toBase64`, `fromBase64`, `toHex`). |
| `core/model/VaultModels.kt` (L143–195) | `EncryptedEnvelope` wire/DB schema. Already carries forward-compatible optional PQC fields: `v: Int = 1`, `alg: String = "AES-256-GCM"`, `kemCiphertext: String = ""`, and `keyId: String = ""`. Omitted from JSON when at v1 defaults so v1 compatibility is preserved; serialized automatically when non-empty/non-default! |
| `core/storage/VaultBootstrapCodec.kt` | Exports/imports `.zkcal.json` encrypted vault bootstrap bundles. Uses `crypto.createNewInstance()` to verify imported bundles with whatever engine is active in `VaultCryptoRegistry`. |
| `core/crypto/ServerSignatureVerifier.kt` | Verifies optional/strict HTTP response signatures (`X-Server-Signature`, `X-Server-Timestamp`, `X-Server-Alg` = `ECDSA-P256` or `ED25519`; extend here if adopting `ML-DSA` / Dilithium server signatures). |
| `core/crypto/BiometricPasskeyStore.kt` | **Device-local only.** Wraps the user's passphrase in `AndroidKeyStore` for Fingerprint/Passkey auto-unlock. Never leaves the device and does not affect cross-app wire compatibility. |

### 2.2 Current Baseline Cryptographic Contract (v1)

- **KDF (`Pbkdf2Sha256KdfProvider`):** `PBKDF2WithHmacSHA256`, `600,000` iterations, 32-byte key, 32-byte random salt (`vault_meta["salt"]`).
- **HKDF-SHA256 Extract:** `prkRoot = HKDF-Extract(salt = UTF8("jklqw-zero-knowledge-ecosystem-v1"), ikm = masterKey32)`.
- **Domain Keys (`KeyDomain`):**
  - `VAULT_VERIFIER` -> `"ecosystem:vault:verifier:v1"`
  - `DRIVE_SYNC` -> `"ecosystem:drive:sync:v1"` (manifests)
  - `CALENDAR` -> `"ecosystem:calendar:data:v1"`
  - `MEMOIR_BRIDGE` -> `"ecosystem:memoir:bridge:v1"`
  - `SYNCBOARD` -> `"ecosystem:syncboard:data:v1"`
  - `GALLERY` -> `"ecosystem:gallery:data:v1"`
  - `CONTACTS` -> `"ecosystem:contacts:data:v1"`
  - `SMS` -> `"ecosystem:sms:data:v1"`
  - `CALLS` -> `"ecosystem:calls:data:v1"`
  - `BOOKMARKS` -> `"ecosystem:bookmarks:data:v1"`
  - `AI_CHAT` -> `"ecosystem:ai-chat:data:v1"`
- **Blinded Blob Path:** `blindIdKey = HKDF-Expand(prkRoot, "ecosystem:drive:blind-id:v1", 32)`, then:
  `"<prefix>/rec_" + hex(HMAC-SHA256(blindIdKey, "record:" + recordId)).take(32) + ".enc"`
- **AAD:** `UTF8("v<v>|<namespace>|<id>")` (e.g., `"v1|memoir|mem_..."`, `"v2|syncboard|sbd_..."`).
- **Verifier Payload:** Domain `VAULT_VERIFIER`, `namespace = "verifier"`, `id = "vault-verifier"`, plaintext JSON `{"magic": "ZK_CALENDAR_OK", "vaultId": "<vaultId>"}`.

### 2.3 How to Swap Cryptography (Including Ecosystem-Wide Hybrid PQC)

1. **Swap KDF only (e.g., PBKDF2 -> Argon2id):**
   - Implement `MasterKdfProvider` and assign `VaultCryptoRegistry.kdfProvider = YourArgon2idProvider` (in `VaultSyncApp.onCreate()` or directly in `VaultCryptoRegistry`).
2. **Swap the full Crypto Engine (e.g., Hybrid ML-KEM-768 + X25519 + AES-256-GCM / XChaCha20-Poly1305):**
   - Create a class implementing `VaultCryptoEngine` (e.g., `core/crypto/HybridPqCryptoEngine.kt`).
   - Populate `EncryptedEnvelope(v = 2, alg = "ML-KEM-768+X25519+AES-256-GCM", kemCiphertext = ..., keyId = ..., ...)` on encrypt.
   - Support dual-read (`v == 1` fallback to `ZeroKnowledgeCrypto`, `v == 2` via Hybrid PQC) inside `decryptBytesEnvelope` if seamless migration from existing v1 envelopes is required.
   - Register it in **one line**: `VaultCryptoRegistry.engineFactory = { HybridPqCryptoEngine(...) }`.
   - **Keep `ZeroKnowledgeCrypto.Companion` static utilities** (`toBase64`, `fromBase64`, `sha256`, `toHex`) intact because UI thumbnails and network SHA-256 checks call them directly.
   - No SQLite schema migration is needed because `EncryptedVaultDb` stores `EncryptedEnvelope.toJson().toString()` as JSON text.

---

## 3. Connecting to `Drive`

### 3.1 Integration Seam
- **Default HTTP Transport:** `core/network/PinnedDriveClient.kt` (`PinnedHttpsDriveTransport`).
- **Pluggable Swap Point:** `EcosystemIntegrationRegistry.remoteDriveTransportFactory` in `core/integration/EcosystemAdapters.kt`.
  - If your Drive backend uses a different REST/GraphQL/auth protocol, implement `DriveTransport` (`listBlobs`, `getBlob`, `putBlob`, `deleteBlob`) and assign `EcosystemIntegrationRegistry.remoteDriveTransportFactory = { cfgProvider -> YourDriveTransport(cfgProvider) }`. Neither `DriveSyncEngine` nor any UI screen needs modification.

### 3.2 Default REST API Contract (`PinnedHttpsDriveTransport`)
All blob bodies are raw UTF-8 JSON bytes of `EncryptedEnvelope` (`Content-Type: application/octet-stream`), with URL-encoded `blobId`:

- `GET /api/v1/blobs?prefix=<prefix>[&dataType=<namespace>]` -> `200 OK` JSON array of `{blobId, dataType, blobKind, ciphertextSha256, etag, updatedAt, sizeBytes}`.
- `GET /api/v1/blobs/<urlEncBlobId>` -> `200 OK` raw bytes + headers `ETag`, `X-Vault-Data-Type`, `X-Ciphertext-SHA256` (`404` if missing).
- `PUT /api/v1/blobs/<urlEncBlobId>` -> request headers `Authorization: Bearer <token>`, `If-Match: <etag>` (return `412` on mismatch), `X-Vault-Data-Type`, `X-Blob-Kind` (`record|manifest|chunk`), `X-Ciphertext-SHA256` (return `400`/`422` on mismatch), optional `X-Chunk-Index`/`X-Chunk-Total`. Returns `200`/`201` + `ETag`.
- `DELETE /api/v1/blobs/<urlEncBlobId>` -> optional `If-Match`.

### 3.3 Mandatory Network Security Configuration Before Production
1. **`app/src/main/res/xml/network_security_config.xml`:** Currently pins `drive.jklqw.local` with placeholder SPKI pins (`AAAA...` / `BBBB...`). **Replace with your real domain and real SPKI SHA-256 pins** (or remove the placeholder `<domain-config>` if using system CAs + runtime dynamic pinning).
2. **`core/network/AllowedServerConfig.kt`:** Controls `useLocalMockDrive`, `driveBaseUrl`, `allowedHosts`, `allowedIps` (empty disables IP check), `spkiSha256Pins`, `serverPublicKeyBase64`, `strictSignatureCheck`, and `authToken`. Editable at runtime via Initial Setup Step 4 and Settings -> Sync & Server.

### 3.4 Manifest & Conflict Protocol (`core/sync/DriveSyncEngine.kt`)
- Each `SyncModule` maintains `<drivePrefix>/manifest.enc` encrypted under `KeyDomain.DRIVE_SYNC` (`namespace = "manifest"`, `id = "manifest"`).
- Deterministic LWW conflict resolution: `updatedAt` (ISO-8601) -> `rev` (int) -> `deviceId` (string). Deletes use tombstones (`deletedAt != null`).
- Gallery chunks (`namespace = "gallery_chunk"`) upload to `gal/chunk_<id>.enc` before the gallery manifest pass.

---

## 4. Connecting to `SyncBoard`

### 4.1 Integration Seam
- **Repository:** `modules/notes/NotesAndSyncBoardRepo.kt`
- **Pluggable Schema Mapper:** `EcosystemIntegrationRegistry.syncBoardPayloadMapper` (`SyncBoardPayloadMapper` in `core/integration/EcosystemAdapters.kt`).
- **Namespace / Prefix / Domain:** `namespace = "syncboard"`, `drivePrefix = "sbd"`, `domain = KeyDomain.SYNCBOARD` (`"ecosystem:syncboard:data:v1"`).

### 4.2 Default Decrypted JSON Schemas (`sbd/rec_<hmac>.enc`)

**Document / File (`kind = "syncboard_doc"`):**
```json
{
  "id": "sbd_<uuid>",
  "kind": "syncboard_doc",
  "title": "Notes.md",
  "docType": "MARKDOWN",
  "content": "# UTF-8 text OR base64:<rawBytes>",
  "mimeType": "text/markdown",
  "sourceAppHint": "VaultSync",
  "folderPath": "/Work/Specs",
  "sizeBytes": 1024,
  "createdAt": "2026-12-31T12:00:00Z",
  "updatedAt": "2026-12-31T12:00:00Z",
  "deletedAt": null,
  "rev": 1,
  "deviceId": "android_1234abcd"
}
```

**Virtual Drive Folder (`kind = "drive_folder"`):**
```json
{
  "id": "fld_<uuid>",
  "kind": "drive_folder",
  "name": "Specs",
  "parentPath": "/Work",
  "createdAt": "2026-12-31T12:00:00Z",
  "updatedAt": "2026-12-31T12:00:00Z",
  "deletedAt": null,
  "rev": 1,
  "deviceId": "android_1234abcd"
}
```
- **Important:** `VaultManager.kt` also backs up Home Launcher layouts into `namespace = "syncboard"` with `"kind": "launcher_layout"`. `DefaultSyncBoardPayloadMapper` ignores `drive_folder` and `launcher_layout` when listing docs; ensure web SyncBoard similarly ignores unknown `kind` values.
- **Schema Mismatch?** Replace `EcosystemIntegrationRegistry.syncBoardPayloadMapper` to translate between your web SyncBoard JSON structure (e.g., BlockNote/ProseMirror/Canvas nodes) and Android's `SyncBoardDocument`/`VaultDriveFolder`, keeping `id`, `updatedAt`, `deletedAt`, `rev`, and `deviceId` intact for LWW sync.

---

## 5. Connecting to `MEMOIR`

### 5.1 Integration Seam
- **Repository:** `modules/notes/NotesAndSyncBoardRepo.kt` (`saveMemoirEntry`, `listMemoirEntries`)
- **Pluggable Schema Mapper:** `EcosystemIntegrationRegistry.memoirPayloadMapper` (`MemoirPayloadMapper` in `core/integration/EcosystemAdapters.kt`).
- **Namespace / Prefix / Domain:** `namespace = "memoir"`, `drivePrefix = "mem"`, `domain = KeyDomain.MEMOIR_BRIDGE` (`"ecosystem:memoir:bridge:v1"`).

### 5.2 Default Decrypted JSON Schema (`mem/rec_<hmac>.enc`)
```json
{
  "id": "mem_<uuid>",
  "entryId": "mem_<uuid>",
  "dayKey": "2026-12-31",
  "titlePreview": "Daily reflection",
  "excerpt": "First 160 chars...",
  "body": "Full diary text",
  "mood": "آرام",
  "createdAt": "2026-12-31T18:00:00Z",
  "updatedAt": "2026-12-31T18:00:00Z",
  "deletedAt": null,
  "rev": 1,
  "deviceId": "android_1234abcd"
}
```
- `DefaultMemoirPayloadMapper.fromPayloadJson` already gracefully falls back to `date` (for `dayKey`), `title` (for `titlePreview`), and `content` (for `body`). Replace `EcosystemIntegrationRegistry.memoirPayloadMapper` if web MEMOIR requires additional fields (tags, encrypted attachments, markdown blocks).
- **Cross-Device Parity:** Android and Web MUST share the same `saltBase64` and `vaultId` (via `.zkcal.json` bootstrap in `VaultBootstrapCodec.kt`, or fetched from Drive on login) and the same KDF + HKDF domain string.

---

## 6. Agent Verification Checklist

1. **JVM Unit Test Safety:** `app/src/test/java/ir/jklqw/vaultsync/CoreCodecsTest.kt` runs on the host JVM (Android's `org.json.JSONObject` and `android.util.Base64` are unmocked stubs there). Use `java.util.Base64` and pure Kotlin in unit-testable crypto/codec helpers.
2. **Exhaustive `when` Expressions:** Check `SyncModule`, `KeyDomain`, `SyncBoardDocType`, and `D2IconGlyph` whenever adding new enum variants.
3. **Run Build & Tests:**
   ```bash
   ./gradlew assembleDebug testDebugUnitTest
   ```
