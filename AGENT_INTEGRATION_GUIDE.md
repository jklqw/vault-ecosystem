# MASTER ECOSYSTEM INTEGRATION SPECIFICATION (For AI Agents & Developers)

> **Purpose of this document:** This is the single source of truth for an autonomous coding agent (e.g., Claude, Gemini, Antigravity CLI) or engineer integrating all repositories of the `jklqw` Zero-Knowledge Personal Ecosystem:
> 1. **`VaultSync Android`** (`ir.jklqw.vaultsync` — this repository)
> 2. **`calendar-vault`** (Web Calendar & Planner — Vite + React + TypeScript)
> 3. **`jklqw/MEMOIR`** (Zero-Knowledge Personal Diary — React + TypeScript + NestJS/Postgres)
> 4. **`SyncBoard`** (Unified Docs / Sheets / Markdown Workspace)
> 5. **`jklqw/Drive`** (Zero-Knowledge Encrypted Blob Store Backend)
> 6. **`Website AI Gateway`** (Private Website AI Chat Endpoint consumed by Messenger AI threads)
>
> **Golden Rule:** Every single byte of user data (Calendar, Memoir, SyncBoard, Gallery, Contacts, SMS, Call Logs, Bookmarks, AI Chat Threads) MUST be encrypted client-side before touching `Drive`. `Drive` is strictly a **blind, untrusted blob store** — it never receives master keys, subkeys, plaintext metadata, or raw record UUIDs.

---

## 1. System Topology & Data Flow

```text
┌────────────────────────────────────────────────────────────────────────────┐
│                           CLIENT DEVICES (TRUSTED)                         │
│                                                                            │
│  ┌──────────────────────┐  ┌───────────────────┐  ┌─────────────────────┐ │
│  │  VaultSync Android   │  │  calendar-vault   │  │  MEMOIR & SyncBoard │ │
│  │  (Kotlin / Compose)  │  │  (Web React/TS)   │  │  (Web React/TS)     │ │
│  │  - Phone & Contacts  │  │  - Jalali/Greg    │  │  - Daily Diary      │ │
│  │  - Messenger (SMS+AI)│  │  - Events/Tasks   │  │  - Docs/Sheets/MD   │ │
│  │  - Notes & Gallery   │  │  - Memoir Bridge  │  └──────────┬──────────┘ │
│  │  - VPN Firewall      │  └─────────┬─────────┘             │            │
│  └──────────┬───────────┘            │                       │            │
│             └──────────────┬─────────┴───────────────────────┘            │
│                            │  ALL clients share:                          │
│                            │  1. Same Master Passphrase + Vault Salt      │
│                            │  2. Same HKDF-SHA256 Domain Separation       │
│                            │  3. Same AES-256-GCM Envelope + AAD Format   │
│                            │  4. Same HMAC-SHA256 Blinded Drive Filenames │
└────────────────────────────┼───────────────────────────────┬──────────────┘
                             │ HTTPS + TLS SPKI Pin          │ HTTPS + TLS SPKI Pin
                             │ + IP Allowlist + Sig Check    │ + IP Allowlist + Sig Check
                             ▼                               ▼
              ┌─────────────────────────────┐  ┌─────────────────────────────┐
              │       jklqw/Drive API       │  │     Website AI Gateway      │
              │  (Zero-Knowledge Blob Store)│  │   POST /api/v1/ai/chat      │
              │  GET/PUT/DELETE /api/v1/    │  │   - Authenticated Bearer    │
              │       blobs/:blobId         │  │   - Optional X-Server-Sig   │
              │  - Blind filenames only     │  │   - Stateless or threadId   │
              │  - ETag / If-Match locking  │  └─────────────────────────────┘
              │  - X-Server-Signature       │
              └─────────────────────────────┘
```

---

## 2. Exact Byte-for-Byte Cryptographic Contract

All clients (Web Crypto API in TypeScript AND Android JCA in Kotlin) MUST match these parameters **byte-for-byte**. Any deviation will cause AES-GCM authentication tag failure across devices.

### 2.1 Master Key Derivation (KDF)

| Parameter | Default (Web + Android Built-in) | Optional Upgrade (MEMOIR Argon2id) |
|---|---|---|
| Algorithm | `PBKDF2-HMAC-SHA256` | `Argon2id` (RFC 9106) |
| Iterations / Cost | `600,000` iterations | e.g., `m=65536 KiB, t=3, p=1` |
| Salt | `32 bytes` random (`vault_salt_b64`) | `32 bytes` random (`vault_salt_b64`) |
| Output Length | `32 bytes` (256-bit raw Master Key) | `32 bytes` (256-bit raw Master Key) |

**Agent Instruction for Argon2id Alignment:**
* On Web (`calendar-vault/src/core/crypto/engine.ts`): implement `MasterKdfProvider` and pass it into `new VaultCryptoEngine(argon2Provider)`.
* On Android (`app/src/main/java/ir/jklqw/vaultsync/core/crypto/ZeroKnowledgeCrypto.kt`): implement `MasterKdfProvider` and pass it into `ZeroKnowledgeCrypto(argon2Provider)`.
* **CRITICAL:** All clients syncing to the same `vaultId` MUST use the exact same KDF algorithm, parameters, and `vault_salt_b64`! Store the active KDF descriptor in `vault/bootstrap.json` (unencrypted metadata containing only `vaultId`, `saltBase64`, `kdf`, and `verifier` envelope) so a new device can unlock the existing Drive vault using only the user's Master Passphrase.

### 2.2 HKDF-SHA256 Domain Separation (RFC 5869)

* **Hash:** `SHA-256`
* **HKDF Salt (UTF-8 literal):** `jklqw-zero-knowledge-ecosystem-v1`
* **PRK:** `HMAC-SHA256(key = UTF8("jklqw-zero-knowledge-ecosystem-v1"), data = masterKey32Bytes)`
* **Derived Key Length:** `32 bytes` (256-bit)

| Subsystem / Module | HKDF `info` String (exact UTF-8) | Key Usage | Namespace | Drive Prefix |
|---|---|---|---|---|
| Vault Verifier | `ecosystem:vault:verifier:v1` | AES-256-GCM | `verifier` | *(local/bootstrap)* |
| Drive Sync Manifest | `ecosystem:drive:sync:v1` | AES-256-GCM | `manifest` | `<prefix>/manifest.enc` |
| Blind Blob Filenames | `ecosystem:drive:blind-id:v1` | HMAC-SHA256 | *(internal)* | `<prefix>/rec_<hex32>.enc` |
| Calendar & Planner | `ecosystem:calendar:data:v1` | AES-256-GCM | `calendar` | `cal` |
| MEMOIR Bridge / Diary | `ecosystem:memoir:bridge:v1` | AES-256-GCM | `memoir` | `mem` |
| SyncBoard (Docs/Sheets/MD) | `ecosystem:syncboard:data:v1` | AES-256-GCM | `syncboard` | `sbd` |
| AI Chat Threads | `ecosystem:ai-chat:data:v1` | AES-256-GCM | `aichat` | `ai` |
| Gallery (Photos/Videos) | `ecosystem:gallery:data:v1` | AES-256-GCM | `gallery` | `gal` |
| Contacts | `ecosystem:contacts:data:v1` | AES-256-GCM | `contacts` | `cnt` |
| SMS Messages | `ecosystem:sms:data:v1` | AES-256-GCM | `sms` | `sms` |
| Call Logs & Notes | `ecosystem:calls:data:v1` | AES-256-GCM | `calls` | `call` |
| Bookmarks | `ecosystem:bookmarks:data:v1` | AES-256-GCM | `bookmarks` | `bmk` |

### 2.3 Blinded Drive Blob ID Formula

Drive servers MUST NEVER see raw record UUIDs. Compute the Drive path deterministically as:

```text
macBytes = HMAC-SHA256(key = K_blind_id, message = UTF8("record:" + recordId))
blobId   = "<drivePrefix>/rec_" + lowercaseHex(macBytes).slice(0, 32) + ".enc"
```

Example for Calendar (`drivePrefix = "cal"`): `cal/rec_9f4b2a...12cd.enc`.
Manifest path for each module: `<drivePrefix>/manifest.enc` (e.g., `cal/manifest.enc`, `mem/manifest.enc`, `ai/manifest.enc`).

### 2.4 Encrypted Envelope & AAD Format

Every record in local storage (`IndexedDB` / `SQLite`) AND every blob uploaded to `Drive` is UTF-8 JSON matching:

```json
{
  "v": 1,
  "id": "<recordId or 'manifest' or 'vault-verifier'>",
  "namespace": "<calendar | memoir | syncboard | aichat | gallery | contacts | sms | calls | bookmarks | manifest | verifier>",
  "iv": "<Base64 without line wraps, 12 random bytes>",
  "dataType": "<gallery | calendar | contacts | sms | aichat | calls | bookmarks | memoir | syncboard | manifest | verifier>",
  "ciphertext": "<Base64 without line wraps, AES-256-GCM ciphertext || 16-byte auth tag>",
  "ciphertextSha256": "<64-hex SHA-256 of raw decoded ciphertext bytes>",
  "updatedAt": "<ISO-8601 UTC timestamp, e.g. 2026-12-20T16:54:00.000Z>"
}
```

* **Cipher:** `AES-256-GCM`, 12-byte random IV per encryption (NEVER reuse an IV), 128-bit (16-byte) authentication tag appended at the end of `ciphertext` (native behavior of both Web Crypto API and Android JCA `AES/GCM/NoPadding`).
* **AAD (Additional Authenticated Data, UTF-8):**
  ```text
  v<v>|<namespace>|<id>
  ```
  Example: `v1|calendar|android_cal_42` or `v1|manifest|manifest`.

### 2.5 End-to-End Encrypted SMS Wire Protocol (`[ZK1:...]`)

When two users exchange encrypted SMS directly over cellular networks:
```text
key      = SHA-256(UTF8("zk-sms-v1:" + peerSharedSecret))
iv       = 12 random bytes
aad      = UTF8("ZK1_SMS")
ct       = AES-256-GCM-Encrypt(key, iv, aad, UTF8(plaintext))
wireBody = "[ZK1:" + Base64NoWrap(iv || ct) + "]"
```

---

## 3. Canonical Plaintext Record Schemas (Inside `ciphertext`)

Every syncable record MUST include these common synchronization fields:

```json
{
  "id": "string (globally unique UUID or deterministic prefixed ID)",
  "createdAt": "ISO-8601 UTC string",
  "updatedAt": "ISO-8601 UTC string",
  "deletedAt": "ISO-8601 UTC string | null (Tombstone for delete propagation)",
  "rev": 1,
  "deviceId": "string (e.g., android_a1b2c3d4 or dev_e5f6g7h8)"
}
```

### 3.1 Conflict Resolution (Deterministic LWW)

When local and remote versions of `recordId` differ during sync:
1. Higher `updatedAt` (lexicographical ISO-8601 UTC comparison) wins.
2. Tie-breaker 1: higher integer `rev` wins.
3. Tie-breaker 2: lexicographically larger `deviceId` wins.
4. Deleted records MUST NOT be hard-deleted immediately; set `deletedAt = now()` and increment `rev` so offline devices learn of deletions.

### 3.2 Module Payload Schemas

#### A. Calendar (`namespace: "calendar"`, `prefix: "cal"`) — Shared by `calendar-vault` & Android
```json
{
  "id": "uuid-or-android_cal_123",
  "kind": "event",
  "title": "Meeting title",
  "description": "Optional notes",
  "dayKey": "2026-12-20",
  "allDay": false,
  "startTime": "16:00",
  "endTime": "17:30",
  "color": "#6366f1",
  "tags": ["work"],
  "recurrence": { "freq": "WEEKLY", "interval": 1, "until": "2027-03-01" },
  "memoirLinks": [{ "memoirEntryId": "mem_...", "dayKey": "2026-12-20", "relation": "REFLECTION" }],
  "createdAt": "...", "updatedAt": "...", "deletedAt": null, "rev": 1, "deviceId": "..."
}
```
*(Planner tasks use `"kind": "task"`, `"notes"`, `"dayKey": "YYYY-MM-DD" | null`, `"completed": boolean`, `"priority": 1 | 2 | 3`.)*

#### B. MEMOIR (`namespace: "memoir"`, `prefix: "mem"`) — Shared by `jklqw/MEMOIR`, `calendar-vault`, & Android
```json
{
  "id": "mem_<uuid>",
  "entryId": "mem_<uuid>",
  "dayKey": "2026-12-20",
  "titlePreview": "Title",
  "excerpt": "First 160 chars...",
  "body": "Full diary entry text / markdown",
  "mood": "آرام",
  "createdAt": "...", "updatedAt": "...", "deletedAt": null, "rev": 1, "deviceId": "..."
}
```
**Cross-App Join Key:** `dayKey` (`YYYY-MM-DD`, always Gregorian ISO regardless of Jalali UI rendering) links Calendar days and MEMOIR diary entries across all clients.

#### C. SyncBoard (`namespace: "syncboard"`, `prefix: "sbd"`) — Docs / Sheets / Markdown
```json
{
  "id": "sbd_<uuid>",
  "kind": "syncboard_doc",
  "title": "Budget.csv",
  "docType": "DOC | SHEET | MARKDOWN | IMPORTED_FILE",
  "content": "UTF-8 text/CSV/Markdown OR 'base64:<encodedBytes>' for binary files",
  "mimeType": "text/markdown | text/csv | text/plain | application/octet-stream",
  "sourceAppHint": "VaultSync | Android SAF Import | SyncBoard Web",
  "createdAt": "...", "updatedAt": "...", "deletedAt": null, "rev": 1, "deviceId": "..."
}
```

#### D. AI Chat Threads (`namespace: "aichat"`, `prefix: "ai"`) — Messenger Isolated AI Chats
```json
{
  "id": "ai_<uuid>",
  "kind": "ai_chat_thread",
  "title": "Thread title",
  "model": "ecosystem-default",
  "systemPrompt": "Optional system prompt",
  "messages": [
    { "id": "msg_<uuid>", "role": "user", "content": "...", "timestampMs": 1797785623000 },
    { "id": "msg_<uuid>", "role": "assistant", "content": "...", "timestampMs": 1797785625000 }
  ],
  "lastMessageAtMs": 1797785625000,
  "createdAt": "...", "updatedAt": "...", "deletedAt": null, "rev": 3, "deviceId": "..."
}
```

#### E. SMS (`namespace: "sms"`, `prefix: "sms"`)
```json
{
  "id": "sms_<id>",
  "kind": "sms",
  "address": "+98912...",
  "body": "Decrypted message text",
  "isOutgoing": true,
  "isWireEncrypted": true,
  "timestampMs": 1797785623000,
  "createdAt": "...", "updatedAt": "...", "deletedAt": null, "rev": 1, "deviceId": "..."
}
```

#### F. Calls (`namespace: "calls"`, `prefix: "call"`)
```json
{
  "id": "call_<id>",
  "kind": "call_log",
  "number": "+98912...",
  "displayName": "Contact Name",
  "callType": "INCOMING | OUTGOING | MISSED | REJECTED | MANAGED_CALL",
  "durationSec": 142,
  "encryptedNote": "Private call note",
  "timestampMs": 1797785623000,
  "createdAt": "...", "updatedAt": "...", "deletedAt": null, "rev": 1, "deviceId": "..."
}
```

#### G. Contacts (`namespace: "contacts"`, `prefix: "cnt"`), Gallery (`gallery`/`gal`), Bookmarks (`bookmarks`/`bmk`)
* **Contacts:** `{ id, kind: "contact", displayName, phones: string[], emails: string[], ...syncFields }`
* **Gallery:** `{ id: "media_<sha256_24>", kind: "gallery_asset", displayName, mimeType, sizeBytes, sha256, capturedAt, inlinePayloadBase64: string | null, ...syncFields }` *(Note for Agent: for large videos > 1.5 MB, extend `GallerySyncCollector` to upload chunked encrypted blobs `gal/chunk_<sha256>_<idx>.enc` referenced by `chunkBlobIds: string[]`.)*
* **Bookmarks:** `{ id: "bmk_<uuid>", kind: "bookmark", title, url, tags: string[], ...syncFields }`

#### H. Module Sync Manifest (`<prefix>/manifest.enc`, encrypted under `ecosystem:drive:sync:v1`)
```json
{
  "schemaVersion": 1,
  "vaultId": "vault_<uuid>",
  "module": "calendar",
  "updatedAt": "2026-12-20T16:54:00.000Z",
  "records": {
    "recordId_1": {
      "recordId": "recordId_1",
      "blobId": "cal/rec_a1b2c3...enc",
      "updatedAt": "2026-12-20T16:50:00.000Z",
      "rev": 2,
      "deleted": false
    }
  }
}
```

---

## 4. Exact Backend REST API Contracts to Implement

### 4.1 `jklqw/Drive` Blob API (With Explicit `X-Vault-Data-Type` & `X-Ciphertext-SHA256` Integrity Check)

All routes require `Authorization: Bearer <token>` and HTTPS.
Every encrypted upload explicitly declares its **data type** (so Drive can track quotas/categories without reading content) and its **ciphertext SHA-256 hash** (so Drive verifies zero corruption/truncation on ingest AND clients verify zero corruption on download).

| Method | Path | Headers | Request / Response |
|---|---|---|---|
| `GET` | `/api/v1/blobs?prefix=<prefix>&dataType=<optional>` | `Authorization` | `200 OK` JSON array: `[{ "blobId": "cal/manifest.enc", "dataType": "calendar", "blobKind": "manifest", "ciphertextSha256": "<64-hex>", "etag": "...", "updatedAt": "...", "sizeBytes": 1234 }]` |
| `GET` | `/api/v1/blobs/:blobId` *(URL-encoded)* | `Authorization` | `200 OK` raw bytes + `ETag`, `X-Vault-Data-Type`, `X-Ciphertext-SHA256`, `X-Server-Signature` headers, OR `404 Not Found` |
| `PUT` | `/api/v1/blobs/:blobId` *(URL-encoded)* | `Authorization`, `Content-Type: application/octet-stream`, **`X-Vault-Data-Type`**, **`X-Blob-Kind`** (`record\|manifest\|chunk`), **`X-Ciphertext-SHA256`**, optional `X-Chunk-Index`, `X-Chunk-Total`, optional `If-Match: <etag>` | Server **MUST** verify `SHA256(rawBody) == X-Ciphertext-SHA256` (return `422 Unprocessable Entity` on mismatch!). Returns `200 OK` + new `ETag`; returns `412` on `If-Match` conflict. |
| `DELETE` | `/api/v1/blobs/:blobId` *(URL-encoded)* | `Authorization`, optional `If-Match: <etag>` | `204 No Content` (or `404`), `412` on ETag mismatch |

**Allowed `X-Vault-Data-Type` Values:**
`gallery`, `calendar`, `contacts`, `sms`, `aichat`, `calls`, `bookmarks`, `memoir`, `syncboard`.

**Gallery Quality & Chunked Encrypted Media Protocol:**
- Photos are resized client-side before encryption according to `GalleryQualityPreset` (`ORIGINAL`, `HIGH=2560px/88%`, `BALANCED=1600px/76%`, `DATA_SAVER=1080px/60%`) with optional EXIF/GPS stripping and a 240px encrypted thumbnail (`thumbnailBase64`).
- Media <= 1 MB is stored inline in the encrypted `gallery` record; media > 1 MB is split into 1 MB chunks encrypted individually (`AAD = v1|gallery_chunk|<sha256_24>_<idx>`) and uploaded to `gal/chunk_<sha256_24>_<idx>.enc` with `X-Vault-Data-Type: gallery`, `X-Blob-Kind: chunk`, `X-Chunk-Index`, and per-chunk `X-Ciphertext-SHA256`.

**Path Traversal Protection on `jklqw/Drive`:**
Validate `blobId` against strict regex: `^[a-z]{2,8}/(manifest|rec_[0-9a-f]{32}|chunk_[0-9a-f]{24}_[0-9]{1,5})\.enc$`. Reject any `..`, null bytes, or arbitrary paths.

### 4.2 Website AI Gateway API (Required by Android Messenger AI Chat)

| Method | Path | Request Body (JSON) | Response Body (JSON) |
|---|---|---|---|
| `POST` | `/api/v1/ai/chat` *(configurable in Drive screen)* | `{ "threadId": "ai_...", "model": "ecosystem-default", "messages": [{ "role": "system" \| "user" \| "assistant", "content": "..." }] }` | `{ "reply": "assistant text", "model": "model-name" }` *(OpenAI format `{ "choices": [{ "message": { "content": "..." } }] }` is also natively parsed!)* |

### 4.3 Cryptographic Server Response Signature Contract

Both `jklqw/Drive` and `Website AI Gateway` should attach these three headers to every HTTP response:

```http
X-Server-Alg: ECDSA-P256
X-Server-Timestamp: 2026-12-20T16:54:00.000Z
X-Server-Signature: <Base64(signature)>
```

Canonical bytes signed by the server's private key:
```text
canonical = UTF8( METHOD + "|" + PATH_WITH_QUERY + "|" + X_SERVER_TIMESTAMP + "|" + lowercaseHex(SHA256(responseBodyBytes)) )
```

**Reference Node.js / NestJS Middleware (ECDSA-P256):**
```ts
import crypto from 'node:crypto';

// Generate keypair once:
// openssl ecparam -name prime256v1 -genkey -noout -out server_priv.pem
// openssl ec -in server_priv.pem -pubout -outform DER | base64 -w0   <-- paste into Android app!

export function signResponse(privateKeyPem: string, method: string, path: string, body: Buffer) {
  const ts = new Date().toISOString();
  const bodyHash = crypto.createHash('sha256').update(body).digest('hex');
  const canonical = Buffer.from(`${method.toUpperCase()}|${path}|${ts}|${bodyHash}`, 'utf8');
  const sig = crypto.sign('sha256', canonical, privateKeyPem).toString('base64');
  return {
    'X-Server-Alg': 'ECDSA-P256',
    'X-Server-Timestamp': ts,
    'X-Server-Signature': sig,
  };
}
```

### 4.4 Generating TLS SPKI SHA-256 Pin for Android

Run against your production HTTPS certificate:
```bash
openssl x509 -in fullchain.pem -pubkey -noout   | openssl pkey -pubin -outform der   | openssl dgst -sha256 -binary   | openssl enc -base64
```
Put the resulting Base64 string in **two places**:
1. `app/src/main/res/xml/network_security_config.xml` (`<pin digest="SHA-256">...</pin>`)
2. Inside the app's **Drive** tab -> `spkiSha256Pins` (and update `allowedHosts` + `allowedIps`).

---

## 5. Exact Code Map of `vault-sync-android` (Where Agents Should Edit)

| File Path | Responsibility | What an Agent Edits Here |
|---|---|---|
| `core/crypto/ZeroKnowledgeCrypto.kt` | PBKDF2/Argon2id KDF, HKDF-SHA256, AES-256-GCM, Blind IDs, `[ZK1]` SMS | Swap `Pbkdf2Sha256KdfProvider` if `MEMOIR` uses Argon2id |
| `core/crypto/ServerSignatureVerifier.kt` | Verifies `X-Server-Signature` (ECDSA-P256 / Ed25519) | Adjust canonical format only if server changes headers |
| `core/model/VaultModels.kt` | All 9 `SyncModule` enums, `EncryptedEnvelope`, `SyncManifest`, `AiChatThread`, `MessengerThreadItem` | Add new modules or fields |
| `core/storage/EncryptedVaultDb.kt` | SQLite ciphertext-only store (`envelopes` + `vault_meta`) | Add migrations if DB schema changes |
| `core/network/AllowedServerConfig.kt` | Persistent policy for Drive URL, AI URL, Allowed Hosts/IPs, SPKI pins, PubKey | Set production defaults before release build |
| `core/network/PinnedDriveClient.kt` | 4-barrier pinned HTTPS Drive client + offline `LocalMockDriveTransport` | Adjust `/api/v1/blobs` paths if `jklqw/Drive` differs |
| `modules/ai/PinnedAiGatewayClient.kt` | 4-barrier pinned HTTPS AI chat client + offline `LocalMockAiGatewayClient` | Adjust JSON request/response if website AI API differs |
| `modules/ai/AiChatVaultManager.kt` | Independent AI chat threads encrypted in `aichat` namespace | Add streaming SSE or context injection (e.g., Calendar/Memoir RAG) |
| `firewall/VaultFirewallVpnService.kt` | Kernel-level `VpnService` TUN sink + `protectIfAllowed()` | Keep strict IP allowlist; do NOT bypass for third-party hosts |
| `core/sync/DriveSyncEngine.kt` | Multi-module LWW + ETag + Blind-ID sync loop | Keep wire-identical to `calendar-vault/src/core/sync/syncEngine.ts` |
| `modules/calendar/CalendarSyncCollector.kt` | Android `CalendarContract` -> `calendar-vault` JSON schema | Add bidirectional write-back to Android Calendar if desired |
| `modules/gallery/GallerySyncCollector.kt` | `MediaStore` hashing + encryption | Add chunked upload for >1.5 MB videos |
| `modules/sms/*` & `modules/calls/*` | `ROLE_SMS` + `ROLE_DIALER` default handlers | Extend MMS attachments or call recording encryption |
| `modules/notes/NotesAndSyncBoardRepo.kt` | `MEMOIR` + `SyncBoard` (Docs/Sheets/MD) + Android SAF import | Match `SyncBoard` web schema if custom fields exist |
| `ui/navigation/VaultNavigation.kt` | 3-level nav state (`Overview` -> `PrimarySection` -> `SubTab`), pure Kotlin | Add new sub-tabs or deep-link helpers |
| `ui/components/FloatingIslandBar.kt` | Bottom Morphing Island (vertical spring transition, Home button, swipe-down to Overview, IME auto-hide) | Customize island icons/sub-tabs |
| `ui/components/TopAccountBar.kt` | Google-style top-right circular Account Avatar with live security ring | Adjust status indicators |
| `ui/components/AccountMenuDialog.kt` | Google-style Account Switcher & Vault Control Modal (multi-server profiles, quick Sync/Firewall/Lock) | Extend multi-vault management |
| `core/network/AccountProfileStore.kt` | Multi-vault server profile persistence & `AccountProfileLogic` helpers | Wire separate SQLite DB per vault profile if needed |
| `core/model/OverviewGadgetModels.kt` | 10 Overview gadgets (`1×1`, `2×1`, `2×2`), Bento 2-column row packer & JSON codec | Add new gadget types |
| `core/storage/DashboardPrefsStore.kt` | Persistent storage for Overview gadget layout & Privacy Blur mask | Sync dashboard layout via encrypted Drive if desired |
| `core/sensors/SystemTelemetryCollector.kt` & `DeviceSensorHub.kt` | Non-root CPU/GPU/FPS/RAM/Battery/Network telemetry + lifecycle-aware Compass, Gyroscope & Environment sensors | Add additional sensor types if needed |
| `ui/screens/overview/DraggableBentoGrid.kt` & `OverviewGadgetCards.kt` | Touch Drag-to-Reorder & Direct Corner Drag-to-Resize Bento grid (`1×1`, `2×1`, `1×2`, `2×2`) + 17 live gadget cards | Customize gadget visuals or add new cards |
| `ui/screens/OverviewScreen.kt` | Editable Overview Dashboard hosting live telemetry, hardware sensors, Bento grid & categorized Widget Catalog | Connect new widgets |
| `ui/screens/SettingsScreen.kt` | Dedicated Settings Hub (Security/Auto-Lock, VPN Firewall & DNS Log, Server/AI Policy, Gallery Privacy, Roles) | Add new app preferences |
| `core/model/DriveFileModels.kt` | Pure Kotlin Drive File Manager logic (path normalization, breadcrumbs, sorting, filtering) | Extend virtual filters or MIME icon mapping |
| `ui/screens/drive/DriveFileManagerView.kt` & `DriveGalleryView.kt` | Full Encrypted File Manager (folders, breadcrumbs, Grid/List, multi-select Move/Rename/Export/Delete, inline preview) + 3-column Gallery lightbox | Extend streaming video preview |
| `ui/screens/DriveScreen.kt` | Coordinator for `Files | Gallery | Sync (Transfers) | Storage` | Add Trash/Recovery tab if desired |
| `core/model/MessagesMetaModels.kt` & `core/storage/MessagesMetaStore.kt` | Fossify Messages logic (English/Persian OTP extractor, Pin/Archive/Unread, Scheduled SMS queue) | Wire WorkManager auto-dispatcher for scheduled SMS |
| `ui/screens/messages/*` (`MessagesThreadList`, `MessagesConversationView`, `MessagesNewChatScreen`, `MessagesIcons`) | Unified FossifyOrg/Messages-inspired UI (`All | Unread | Archive` — no separate AI tab/section/badges): swipe Pin/Archive, one-tap OTP Copy, Dual-SIM selector, Schedule SMS, in-thread search | Extend MMS binary parsing |
| `core/model/PhoneFossifyModels.kt` & `core/storage/PhonePrefsStore.kt` | Fossify Phone logic (smart consecutive call collapsing, call filters, alphabetical contacts, Favorites) | Add speed-dial slot numbers |
| `ui/screens/phone/*` (`PhoneKeypadOneUi`, `PhoneRecentsOneUi`, `PhoneContactsOneUi`, `PhoneComponents`) & `PhoneScreen.kt` | Full Samsung One UI Phone App (`Keypad | Recents | Contacts`): expandable inline call & contact drawers, swipe right-to-call / left-to-SMS, T9 + Speed Dial, My Profile + Favorites + A–Z quick scrubber | Extend live InCall audio routing |
| `core/model/WorkspaceModels.kt` & `ui/screens/NotesScreen.kt` | Workspace Hub: Memoir w/ mood chips, SyncBoard w/ Markdown preview, Fossify-style Calendar Month Grid + Agenda, Tag-filtered Bookmarks | Add bidirectional Android Calendar write-back if desired |
| `ui/theme/Theme.kt` | Dynamic `VaultThemeMode` (`AMOLED`, `DARK`, `LIGHT`, `WALLPAPER` + scrim slider) + `VaultAccentPreset` incl. Android 12+ Material You `DYNAMIC_WALLPAPER` & `glassBorderBrush()` | Add custom hex accent picker if desired |
| `core/launcher/LiveMediaAndNowBar.kt` & `ui/components/NowBarPill.kt` | Samsung One UI 7-inspired Now Bar (Call > Focus > Media > Sync priority) + `MediaSessionManager` live controller & AudioManager fallback | Extend album art bitmap display if desired |
| `core/launcher/AppCategoryEngine.kt` & `FocusTimerAndHardwareControls.kt` | On-device Smart App Categorizer (`All|Social|Media|Work|Tools|Games|System`), Focus/Pomodoro state machine & Hardware Controls (Torch, Volume, Ringer, RAM Clipboard) | Add custom user categories if desired |
| `ui/components/EdgeQuickPanel.kt` | One UI Right-Edge Quick Panel with Quick Apps, Hardware Tools, Volume Slider & Volatile RAM Clipboard | Customize handle height/position if desired |
| `core/launcher/LauncherModels.kt` & `InstalledAppsRepository.kt` | Native Android `LauncherApps` multi-profile repository, live package callbacks, LRU icon cache, local usage stats & Shortcuts | Wire hidden/locked app filters in Phase 17 |
| `core/launcher/HomeWorkspaceModels.kt` & `core/storage/LauncherWorkspaceStore.kt` | Multi-page launcher workspace (`HomeAppPage`, `HomeItem.AppPin`, `HomeItem.AppFolder`) & JSON persistence | Sync workspace layout via Drive in Phase 18 |
| `core/launcher/LauncherStyleModels.kt` & `ui/screens/launcher/HomePageManagerDialog.kt` | Selectable Icon Shapes (`Squircle | Circle | Rounded | Leaf`), `Hybrid Dock` app resolution, Wallpaper Scrim clamping & Pinch-In Page Manager | Add icon pack APK loader if desired |
| `ui/screens/launcher/AppDrawerScreen.kt` & `HomeAppPagesView.kt` | Full 4/5-column App Drawer (Hidden Vault tab, Per-App Lock, Notification Dots, Hybrid Dock pinning, A–Z scrubber) + Direct Drag-to-Reorder & Drag-Onto-Icon Auto-Folder creation | Extend multi-select batch folder actions if desired |
| `core/launcher/UniversalSearchEngine.kt` & `ui/screens/launcher/LauncherSearchSheet.kt` | Zero-Knowledge Spotlight Search (apps, math calculator, URLs, commands, unlocked vault contacts/files/memoirs/bookmarks) + swipe-down & double-tap gestures | Add custom Spotlight commands |
| `core/launcher/LauncherPrivacyModels.kt`, `LauncherPrivacyStore.kt` & `VaultNotificationListenerService.kt` | Stealth Hidden Apps, Per-App Vault Lock gate & strictly RAM-only local Notification Dots service | Keep NotificationListenerService 100% offline |
| `core/launcher/VaultAppWidgetManager.kt`, `LauncherBackupCodec.kt` & `ui/screens/launcher/AndroidWidgetsHostSection.kt` | Native Android `AppWidgetHost` hosting third-party widgets + encrypted launcher layout sync (`launcher_layout_v1` in `syncboard` namespace & `.zkcal.json`) | Add multi-column Android widget sizing if desired |
| `ui/components/QuickUnlockDialog.kt` | Dual-Mode Launcher unlock modal keeping everyday apps usable while Vault stays encrypted | Add Android BiometricPrompt option if desired |
| `modules/gallery/GalleryMediaProcessor.kt` | Native Android Bitmap resize (`ORIGINAL/HIGH/BALANCED/DATA_SAVER`), EXIF/GPS strip & 240px thumbnail | Add Media3 video transcoding (see `ANTIGRAVITY_HANDOFF.md`) |
| `modules/contacts/VCardCodec.kt` | RFC 6350/vCard 3.0 `.vcf` export/import (Fossify Contacts / DAVx5 compatible) | Add vCard 4.0 photo embedding if needed |
| `modules/calendar/ICalCodec.kt` | RFC 5545 iCalendar `.ics` export/import (Fossify Calendar / Etar compatible) | Add RRULE full recurrence export if needed |
| `modules/calls/T9Matcher.kt` | Smart T9 keypad-to-contact matcher (English + Persian letters) | Customize keypad weights |
| `core/storage/VaultBootstrapCodec.kt` | `.zkcal.json` encrypted vault bootstrap export/import (wire-compatible with `calendar-vault` Web) | Wire with `GET/PUT /api/v1/vault/bootstrap` |
| `ANTIGRAVITY_HANDOFF.md` | Remaining local SDK/NDK/cross-repo tasks for Antigravity CLI | Execute sequentially on local dev machine |

---

## 6. Step-by-Step Autonomous Agent Integration Checklist

When coordinating all repos, execute in this exact order:

### Phase 1 — Finalize `jklqw/Drive` Backend
- [ ] Implement `GET /api/v1/blobs?prefix=`, `GET/PUT/DELETE /api/v1/blobs/:blobId` with strict `blobId` regex validation and `ETag` / `If-Match` (`412`) support.
- [ ] Add `GET/PUT /api/v1/vault/bootstrap` storing ONLY `{ vaultId, saltBase64, kdf, verifier }` so Android & Web clients derive identical keys on fresh login.
- [ ] Attach `X-Server-Alg`, `X-Server-Timestamp`, `X-Server-Signature` middleware on all responses.
- [ ] Deploy behind HTTPS with a fixed IP; extract SPKI SHA-256 pin and X.509 ECDSA-P256 public key.

### Phase 2 — Wire Website AI Gateway
- [ ] Expose `POST /api/v1/ai/chat` behind the same HTTPS reverse proxy (or dedicated allowlisted host/IP) using the same Bearer auth & response signing middleware.
- [ ] Verify response returns `{ "reply": "...", "model": "..." }` (or OpenAI `choices[0].message.content`).

### Phase 3 — Unify Web Apps (`calendar-vault`, `jklqw/MEMOIR`, `SyncBoard`)
- [ ] In `calendar-vault/src/bootstrap.ts`, swap `LocalMockDriveAdapter` -> `HttpDriveAdapter` pointing to `jklqw/Drive`.
- [ ] Confirm `jklqw/MEMOIR` and `SyncBoard` import the exact same `VaultCryptoEngine` (`HKDF salt = "jklqw-zero-knowledge-ecosystem-v1"`, `AAD = "v1|<namespace>|<id>"`) and write to `mem/` and `sbd/` on `jklqw/Drive`.
- [ ] If `jklqw/MEMOIR` uses Argon2id, plug the same Argon2id parameters into `MasterKdfProvider` on **both** Web and Android.

### Phase 4 — Configure & Audit `VaultSync Android`
- [ ] Update `network_security_config.xml` and `AllowedServerConfig` defaults with production `driveBaseUrl`, `aiBaseUrl`, `allowedHosts`, `allowedIps`, `spkiSha256Pins`, and `serverPublicKeyBase64`.
- [ ] Run `./gradlew assembleRelease` and inspect APK with **Exodus Privacy / ClassyShark3xodus** -> confirm **0 trackers**.
- [ ] Run on device with **PCAPdroid** / **NetGuard**:
  1. Verify **0 outbound packets** in offline mock mode.
  2. Enable **VPN Firewall**, switch to live Drive + AI, run full 9-module sync + send an AI chat message in Messenger -> verify **100% of packets go exclusively to your allowlisted IP(s)** and `TrafficAuditLog` shows `SIGNATURE_OK`.
- [ ] Cross-device E2EE test: create a Calendar event & Memoir entry on Web (`calendar-vault`) -> Sync -> tap **Sync** on Android -> verify exact plaintext decryption on Android; create an AI chat & SyncBoard doc on Android -> Sync -> verify encrypted blobs appear on Drive with blinded `ai/rec_*.enc` and `sbd/rec_*.enc` filenames.

---

## 7. Android UI Overhaul Progress (8-Phase Plan for Autonomous Agents)

- [x] **Phase 1 — Bottom Morphing Island & 3-Level Navigation** (`VaultNavigation.kt`, `FloatingIslandBar.kt`, `MainActivity.kt`, `VaultViewModel.kt`, all 4 screens wired to sub-tabs)
- [x] **Phase 2 — Google-Style Account Switcher & Settings Hub** (`AccountProfileStore.kt`, `TopAccountBar.kt`, `AccountMenuDialog.kt`, `SettingsScreen.kt`, Drive cleaned of settings)
- [x] **Phase 3 — Editable Overview Dashboard & 10 Real-Data Gadgets** (`OverviewGadgetModels.kt`, `DashboardPrefsStore.kt`, `OverviewScreen.kt` with Bento grid, Edit Mode, Gadget Catalog & Privacy Blur)
- [x] **Phase 4 — Drive Full File Manager** (`DriveFileModels.kt`, `DriveFileManagerView.kt`, `DriveGalleryView.kt`, encrypted folders, breadcrumbs, Grid/List, multi-select Move/Rename/Export/Delete, inline preview & transfer log)
- [x] **Phase 5 — Messages Overhaul (FossifyOrg/Messages patterns)** (`MessagesMetaModels.kt`, `MessagesMetaStore.kt`, modular `ui/screens/messages/*`, Pin/Archive/Unread/Swipe, English & Persian one-tap OTP copy, Dual-SIM selector, Scheduled SMS, in-thread search & dedicated AI hub)
- [x] **Phase 6 — Phone & Contacts Overhaul (FossifyOrg/Phone patterns)** (`PhoneFossifyModels.kt`, `PhonePrefsStore.kt`, modular `ui/screens/phone/*`, consecutive call collapsing, call filters, Favorites speed-dial grid, alphabetical Contacts & Contact Detail Dialog with SMS jump)
- [x] **Phase 7 — Workspace Hub (Notes, SyncBoard, Calendar, Bookmarks)** (`WorkspaceModels.kt`, `NotesScreen.kt` with Month Grid Calendar + Agenda, Markdown Preview, Mood Chips & Tag-filtered Bookmarks)
- [x] **Phase 8 — Final Polish, Theme Modes (Light/Dark/AMOLED) & Full Audit** (`Theme.kt` dynamic `AMOLED|Dark|Light` modes in `SettingsScreen`, full JUnit test suite in `CoreCodecsTest.kt`, and complete docs sync)

### Phase 9–12 Continuation Roadmap
- [x] **Phase 9 — System Telemetry & Hardware Sensor Gadgets** (`SystemTelemetryCollector.kt`, `DeviceSensorHub.kt`, CPU/GPU/FPS/Battery/Network/Compass/Gyro/Sensor Suite gadgets)
- [x] **Phase 10 — Direct Hand Drag-to-Move & Drag-to-Resize Bento Grid** (`DraggableBentoGrid.kt`, `BentoPlacementEngine`, 4 sizes `1×1|2×1|1×2|2×2`, ghost snap preview, categorized catalog)
- [x] **Phase 11 — Full Samsung One UI Phone App Redesign** (`PhoneKeypadOneUi.kt`, `PhoneRecentsOneUi.kt`, `PhoneContactsOneUi.kt`, `PhoneComponents.kt`: `Keypad | Recents | Contacts`, inline expandable drawers, swipe right-to-call / left-to-SMS, Speed Dial 2–9, `+ Add to contacts`, My Profile + Favorites + A–Z right-edge scrubber)
- [x] **Phase 12 — Remove Separate AI Part in Messages** (`MessagesSubTab = All | Unread | Archive`, unified inbox & `New conversation` search with zero separate AI tabs, headers, or badges)

### Phase 13–18 Android Home Launcher Roadmap
- [x] **Phase 13 — Home Launcher Foundation, Wallpaper Mode & Dual-Mode Lock** (`CATEGORY_HOME`, `QUERY_ALL_PACKAGES`, `ROLE_HOME`, `VaultThemeMode.WALLPAPER`, dynamic `FLAG_SECURE`, `QuickUnlockDialog`)
- [x] **Phase 14 — LauncherApps Engine & Full App Drawer** (`InstalledAppsRepository.kt`, LRU icon cache, Work Profile support, `AppDrawerScreen.kt` with A–Z scrubber, Frequent strip & Long-Press Firewall/Pin/Shortcuts menu)
- [x] **Phase 15 — Multi-Page Launcher Home, Pinned Apps & App Folders** (`HomeWorkspaceModels.kt`, `LauncherWorkspaceStore.kt`, `HorizontalPager` in `OverviewScreen`, `HomeAppPagesView.kt` with 2×2 folder preview & folder modal, App Drawer button + swipe-up on `FloatingIslandBar`)
- [x] **Phase 16 — Universal Zero-Knowledge Search (Spotlight) & Launcher Gestures** (`UniversalSearchEngine.kt`, `LauncherSearchSheet.kt`, safe math evaluator, URL opener, quick commands, swipe-down & double-tap gesture settings)
- [x] **Phase 17 — Launcher Privacy Suite (Encrypted Hidden Apps, Per-App Vault Lock & Optional Local Notification Dots)** (`LauncherPrivacyModels.kt`, `LauncherPrivacyStore.kt`, `VaultNotificationListenerService.kt`, stealth hidden tab & per-app unlock gate)
- [x] **Phase 18 — Android `AppWidgetHost`, Encrypted Layout Backup Sync & Final Launcher Polish** (`VaultAppWidgetManager.kt`, `AndroidWidgetsHostSection.kt`, `LauncherBackupCodec.kt` encrypted sync & `.zkcal.json` restore)

### Phase 19–21 Pro Launcher Polish Roadmap
- [x] **Phase 19 — Drag-and-Drop App Reordering, Auto-Folder Merge & Pinch-In Page Manager** (`HomeWorkspaceLogic.reorderItems/mergePinsIntoNewFolder/renamePage/movePage`, direct finger drag on `HomeAppPagesView.kt` with merge/folder drop highlights, `HomePageManagerDialog.kt` via 2-finger pinch-in or page-dot tap)
- [x] **Phase 20 — Launcher Style & Hybrid Dock Customization** (`LauncherStyleModels.kt`, 4 selectable icon shapes across App Drawer/Home/Spotlight/Dock, live `Wallpaper` scrim opacity slider in `Theme.kt` & `SettingsScreen.kt`, and `Hybrid Dock` mode in `FloatingIslandBar.kt` with Vault/Apps toggle & horizontal swipe)
- [x] **Phase 21 — Deep Call-Site Signature Audit, Unit Tests & Final Docs Sync**

### Phase 22–24 Flagship Ultra Edition Roadmap
- [x] **Phase 22 — Material You Dynamic Accents & One UI 7 Now Bar** (`VaultAccentPreset` w/ Android 12+ `dynamicDarkColorScheme`/`dynamicLightColorScheme`, `LiveMediaAndNowBar.kt`, `NowBarPill.kt` w/ animated equalizer & live controls)
- [x] **Phase 23 — Smart App Categories, Focus/Pomodoro & Hardware Controls** (`AppCategoryEngine.kt` category tabs in `AppDrawerScreen`, `FocusTimerAndHardwareControls.kt`, 3 new Bento gadgets: `FOCUS_TIMER`, `MEDIA_PLAYER`, `QUICK_CONTROLS` — 20 live built-in widgets total)
- [x] **Phase 24 — One UI Edge Quick Panel, Ambient Glassmorphic Polish & Final Audit** (`EdgeQuickPanel.kt`, volatile RAM clipboard, ambient aura & glassmorphic gradient borders, unit tests & full signature audit)

### Phase 25–28 Ultra V2 Launcher & Samsung My Files Roadmap
- [x] **Phase 25 — Biometric/Passkey Keystore Auto-Unlock, Screen-Off-Only Lock & Hybrid Dock Fix** (`BiometricPasskeyStore.kt`, `ACTION_SCREEN_OFF`/`ACTION_USER_PRESENT` receiver, auto-activating `HYBRID_DOCK` + `dockVersionNonce` live refresh & long-press unpin)
- [x] **Phase 26 — Drive-Only Top Bar, Calendar on Bottom Island, Compact Telemetry & Unified Micro Sensors** (removed `OverviewTopAccountBar` from Overview/Phone/Messages/Calendar; replaced Notes with Calendar on Bottom Bar; removed Clock from defaults; compact 1×1 CPU/GPU/RAM/Compass/Gyro + unified 6-sensor `SENSOR_SUITE`)
- [x] **Phase 27 — Modern Glassmorphic Long-Press Action Sheet & 4-Mode Smart App Drawer** (`ModernAppActionSheet.kt` w/ 4-column vector glass tiles + `SmartAppOrganizer.kt`: Brand Ecosystems, real Huffman Frequency Prefix-Code Tree, 26 A–Z Folders, and Classic Grid)
- [x] **Phase 28 — Samsung One UI 7 My Files + Real Phone Internal Storage (`/storage/emulated/0`)** (`LocalStorageRepository.kt`, `SamsungMyFilesView.kt`, `FileProvider`, `MANAGE_EXTERNAL_STORAGE`, live StatFs bar & 1-tap `Encrypt → Vault`)

- [x] **Phase 29 — Smaller Crisp Icons, Square 9-Slot (3×3) Folders & Adaptive Usage-Based App Promotion** (`AdaptiveFolderMode` & `SmartAppOrganizer.computeAdaptiveFolderLayout`, `AdaptiveSquareFolderCard`, `AlphabetSquareFolderCard`, 3×3 Home folder tiles & outside-folder Quick Access bar)

### Phase 30–32 Ultra V4 Polish Roadmap
- [x] **Phase 30 — Unified Graphical System Monitor & Sensors Cockpit + Pure Black OLED Tip** (`OverviewGadgetCards.kt`: side-by-side graphical CPU/GPU sparklines + RAM/Disk/VPN in `RESOURCE_FIREWALL` and side-by-side graphical Compass dial + Gyro bubble level + Micro-Sensors in `SENSOR_SUITE`; `SettingsScreen` + `InitialSetupScreen` Pure Black AMOLED recommendation & 1-tap `WallpaperManager` pure black wallpaper via `SET_WALLPAPER`)
- [x] **Phase 31 — Instant Async My Files (<10ms) & D2Studio Minimalist Vector Icon Library** (`ui/components/D2VectorIcons.kt`, removed O(N×M) subfolder `list()` stall in `LocalStorageRepository.listDirectoryFast`, added `ConcurrentHashMap` cache & `Dispatchers.IO` loading in `SamsungMyFilesView.kt` + `DriveFileManagerView.kt`)
- [x] **Phase 32 — Live Scrollable Recent Calls Above Phone Keypad** (`PhoneKeypadOneUi.kt`: recent calls list right above the 3×4 dialpad with 1-tap call, long-press edit, redial on empty call tap, and seamless switch to T9 matches while dialing)

- [x] **Phase 33 — Unified Smart Folder Drawer & 4 Selectable Probabilistic Promotion Engines** (removed 4-mode tabs; added `AppPromotionAlgorithm` = `BAYESIAN_DECAY`, `TIME_CONTEXT_BAYES`, `HUFFMAN_ENTROPY`, `FRECENCY_UCB` with 4-slot circadian launch histograms in `InstalledAppsRepository`, enlarged top Hero promotion + adaptive 3×3 square folder promotion, selectable in both `InitialSetupScreen` and `SettingsScreen`)

- [x] **Phase 35 — Variable-Scale Folder Interiors, Proactive Pure Black OLED Suggestion, Live Huffman Inspector & Stealth Focus Mode** (`AppVisualScale` LARGE/MEDIUM/COMPACT inside opened Huffman & Home folders, mirrored Root heroes keeping folders rich, 1-tap Pure Black OLED banner on Home + Setup Step 0, `dashboard_layout_v2_merged` auto-migration, `HuffmanInspectorSheet` live algorithm switcher, and 1-tap Stealth Focus in `EdgeQuickPanel`)

- [x] **Phase 36 — Ecosystem Integration Readiness (PQC-Ready Pluggable Crypto & Drive/SyncBoard/MEMOIR Adapters)** (`VaultCryptoEngine`, `VaultCryptoRegistry`, PQC-ready `EncryptedEnvelope` fields `alg`/`kemCiphertext`/`keyId`, `EcosystemIntegrationRegistry`, `MemoirPayloadMapper`, `SyncBoardPayloadMapper`, root `AGENTS.md`, and `ECOSYSTEM_INTEGRATION_AGENT_GUIDE.md`)
