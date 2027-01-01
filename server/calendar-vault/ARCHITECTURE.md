# Zero-Knowledge Ecosystem Architecture (`Calendar` + `MEMOIR` + `Drive`)

## 1. Key Hierarchy

All three applications can share a single user passphrase or 256-bit recovery key without reusing encryption keys across subsystems:

```text
User Passphrase + 32-byte Vault Salt
        │
        ▼  KDF (PBKDF2-SHA256 600k iterations; swappable with Argon2id from MEMOIR)
  Master Key (256-bit raw bytes, zeroed immediately after import into HKDF CryptoKey)
        │
        ├── HKDF-SHA256(info="ecosystem:vault:verifier:v1")  ──► Verifier AES-256-GCM key
        ├── HKDF-SHA256(info="ecosystem:calendar:data:v1")   ──► Calendar records AES-256-GCM key
        ├── HKDF-SHA256(info="ecosystem:drive:sync:v1")      ──► Drive manifest AES-256-GCM key
        ├── HKDF-SHA256(info="ecosystem:drive:blind-id:v1")  ──► HMAC-SHA256 key for opaque blob IDs
        └── HKDF-SHA256(info="ecosystem:memoir:bridge:v1")   ──► MEMOIR bridge AES-256-GCM key
```

## 2. Envelope Format & AAD

Every record persisted to `IndexedDB` or pushed to `Drive` is serialized as an `EncryptedEnvelope`:

```json
{
  "v": 1,
  "id": "uuid-v4",
  "namespace": "calendar",
  "iv": "<base64 12-byte random IV>",
  "ciphertext": "<base64 AES-256-GCM ciphertext + 128-bit auth tag>",
  "updatedAt": "2026-12-20T16:00:00.000Z"
}
```

Additional Authenticated Data (AAD) bound during encryption/decryption:
```text
v1|<namespace>|<id>
```

If an untrusted storage server swaps ciphertext between two records or tampers with the envelope header, AES-GCM authentication immediately rejects decryption.

## 3. Drive Synchronization Protocol

1. **Filename Blinding:** A local record UUID is never sent in plaintext as a filename to `Drive`. Instead, `blobId = "cal/rec_" + HMAC-SHA256(K_blind, recordId).slice(0, 32) + ".enc"`.
2. **Encrypted Manifest (`cal/manifest.enc`):** Stores an encrypted map of `recordId -> { blobId, updatedAt, rev, deletedAt }` protected by `ETag` optimistic concurrency (`If-Match`).
3. **Deterministic Conflict Resolution:** When local and remote states diverge, each record is merged deterministically using:
   - Higher `updatedAt` timestamp wins;
   - Tie-breaker 1: higher `rev`;
   - Tie-breaker 2: lexicographically larger `deviceId`.
4. **Tombstone Deletion:** Deleted records keep `deletedAt != null` inside their encrypted payload so offline devices reliably observe deletions on next sync.

## 4. MEMOIR Integration Contract

- Canonical daily join key: `DayKey = "YYYY-MM-DD"` (Gregorian ISO date, independent of Jalali/Gregorian UI rendering).
- Links (`MemoirLink[]`) live inside the encrypted event/task payload, preventing `Drive` from learning which calendar events correspond to which diary entries.
- `MemoirBridgeAdapter` provides a clean boundary for fetching day summaries and deep-linking / creating entries in `MEMOIR`.
