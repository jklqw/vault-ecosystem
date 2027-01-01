# `SUPER/` Ecosystem Hybrid Post-Quantum Cryptography Specification (`ECOSYSTEM_PQC_SPEC.md`)

**Status:** Normative (`v2.0.0`, Phase 0 Canonical Spec)
**Scope:** Single byte-for-byte source of truth for Python (`pqc_vault_suite-v2`, `Drive`), TypeScript (`@jklqw/ecosystem-pqc`, `calendar-vault`, `MEMOIR`, `syncboard`, `hearth`), Kotlin/JVM (`vault-sync-android-main`), and Go (`strata`).
**KAT Oracle:** [`shared/pqc-kat-vectors.json`](./shared/pqc-kat-vectors.json)

All multi-byte integer fields in binary formats are **Big-Endian (`>`)** unless explicitly stated otherwise.
All string constants are UTF-8 / ASCII bytes without trailing NUL bytes.

---

## 1. Canonical Encoding Rules (`v=2`)

### 1.1 Base64URL (No Padding)
Every `v=2` JSON envelope field, salt, nonce/IV, ciphertext, `kemCiphertext`, wrapped key, recovery fingerprint, public/private key inside `wrappedKeyBundle` / bootstrap objects, and HTTP `X-Server-Signature` header **MUST** use **RFC 4648 §5 Base64URL without padding (`=`)**:
- Alphabet: `A-Z`, `a-z`, `0-9`, `-`, `_`
- No `=` padding characters
- No whitespace, CR, or LF characters
- Decoders MUST reject invalid characters and whitespace.

> **Compatibility note:** Legacy `pqc_vault` v1 standalone key JSON files (`type: "PQC_VAULT_*_KEY"`, `version: 1`) retain standard Base64 with padding for backward compatibility with existing `pqc_vault` tooling. All `v=2` ecosystem envelopes, bootstrap JSON payloads, and HTTP headers use **Base64URL without padding**.

### 1.2 Hexadecimal Digests
All SHA-256 hashes, SHA3-256 digests, Key IDs (`kid`), blinded blob IDs, and `X-Ciphertext-SHA256` headers **MUST** be **lowercase ASCII hex** (`[0-9a-f]`).

### 1.3 Timestamps
- Record timestamps (`createdAt`, `updatedAt`, `deletedAt`, `exportedAt`, `entryDate`, `unlockAt`): ISO-8601 UTC (`YYYY-MM-DDTHH:mm:ss.sssZ`, millisecond precision preferred).
- Calendar / MEMOIR canonical join key (`dayKey`): Gregorian ISO date `"YYYY-MM-DD"` (independent of Jalali/Gregorian UI display).
- HTTP `X-Server-Timestamp`: ASCII UTC timestamp (recommended `YYYY-MM-DDTHH:MM:SSZ` or Unix seconds). Verifiers MUST echo the **exact** received header byte sequence into the canonical signature string.

---

## 2. Cryptographic Primitives & Exact Parameters

| Layer | Algorithm | Standard | Parameters / Sizes |
| :--- | :--- | :--- | :--- |
| Master KDF (`v=2`) | `Argon2id` | RFC 9106 | version `0x13` (19), `memory_cost = 65536` KiB (64 MiB), `time_cost = 3`, `parallelism = 1`, `hash_len = 32` B, `salt_len = 32` B random |
| Legacy Master KDF (`v=1` import only) | `PBKDF2-SHA256` | RFC 2898 | `iterations = 600000`, `hash_len = 32` B, `salt_len = 32` B — **read/import only** for legacy `.zkcal.json` |
| Hybrid KEM | `ML-KEM-1024` + `X25519` | FIPS 203 + RFC 7748 | ML-KEM-1024: seed `64` B (`d \|\| z`), `ek = 1568` B, `ct = 1568` B, `ss = 32` B (liboqs expanded `dk = 3168` B). X25519: priv `32` B, pub `32` B, `ss = 32` B |
| KEM Combiner / KDF | `HKDF-SHA3-256` | RFC 5869 + FIPS 202 | Hash = `SHA3-256` (32 B digest), output = `32` B |
| Blinded ID MAC | `HMAC-SHA3-256` | RFC 2104 + FIPS 202 | Hash = `SHA3-256`, key = `32` B, output = `32` B |
| Symmetric AEAD | `AES-256-GCM` | NIST SP 800-38D | Key `32` B, nonce/IV `12` B random, auth tag `16` B **appended** (`ciphertext \|\| tag`) |
| Hybrid Digital Signature | `ML-DSA-87` + `Ed25519` | FIPS 204 + RFC 8032 | ML-DSA-87: seed `32` B (`xi`), `pk = 2592` B, `sig = 4627` B (empty context `b""`). Ed25519: priv `32` B, pub `32` B, `sig = 64` B |
| Integrity Hash | `SHA-256` | FIPS 180-4 | 32 B digest, 64-char lowercase hex |
| Key ID Fingerprint | `SHA3-256` | FIPS 202 | First 16 lowercase hex chars (64-bit truncated fingerprint) |

> **Backend Portability Note (`ML-KEM-1024` private key storage):**
> - **Canonical `v=2` seed representation** (portable across Python `cryptography>=49`/OpenSSL 3.5+, TS `@noble/post-quantum`, Kotlin BouncyCastle `bcprov-jdk18on`, and Go `crypto/mlkem`):
>   - `ML-KEM-1024` private seed: **64 bytes** (`d || z`, FIPS 203 `ML-KEM.KeyGen_internal`).
>   - `ML-DSA-87` private seed: **32 bytes** (`xi`, FIPS 204 `ML-DSA.KeyGen_internal`).
> - When `liboqs` is used directly (`pqc_vault` Docker image), `export_secret_key()` produces the **3168-byte expanded `dk`** for ML-KEM-1024 and **4896-byte expanded `sk`** for ML-DSA-87. `wrappedKeyBundle` uses the portable seed fields (`mlKem1024Seed`, `mlDsa87Seed`).

---

## 3. Deterministic Key ID (`kid`) Formula

Matches `pqc_vault/keys.py:_compute_kid` byte-for-byte:

```text
kid(prefix, p1, p2) = hex_lower(
    SHA3-256(
        ASCII(prefix) ||
        uint32_be(len(p1)) || p1 ||
        uint32_be(len(p2)) || p2
    )
)[0:16]
```

- Encryption Key ID (`encKid`): `kid("enc:", x25519_public_32B, ml_kem_1024_public_1568B)`
- Signing Key ID (`signKid`): `kid("sig:", ed25519_public_32B, ml_dsa_87_public_2592B)`

---

## 4. Recovery Key Format (53 Characters, Crockford Base32 + Mod-37)

Matches `MEMOIR/packages/crypto/src/recovery.ts`:
- Raw entropy: **32 random bytes** (256 bits).
- Encoding alphabet (32 chars): `0123456789ABCDEFGHJKMNPQRSTVWXYZ`
- Modulo-37 check alphabet (37 chars): `0123456789ABCDEFGHJKMNPQRSTVWXYZ*~$=U`
- Bit encoding: pack 256 bits MSB-first into 5-bit groups (final group zero-padded on the right with 4 zero bits) → **52 characters**.
- Checksum: compute `sum = sum(alphabet_index(ch) * 32^(51 - i)) mod 37` (streaming Horner's rule: `acc = (acc * 32 + idx) % 37` for each of the 52 chars) → append `MOD37_ALPHABET[acc]`.
- Display formatting: uppercase, grouped by 4 characters separated by `-` (`13 × 4 + 1 = 14` groups, 53 non-hyphen chars).
- Decoding normalization: strip whitespace and `-`, uppercase, replace `I`→`1`, `L`→`1`, `O`→`0`, verify length == 53 and check character, unpack MSB-first to exactly 32 bytes.
- Recovery fingerprint: `base64url(SHA-256(recoveryRaw32))[0:12]`.

---

## 5. Unified Vault Key Hierarchy & HKDF-SHA3-256 Domain Separation

### 5.1 Constants
```text
ECOSYSTEM_HKDF_SALT_V2     = b"jklqw-zero-knowledge-ecosystem-v2"
INFO_PASSPHRASE_KEK        = b"jklqw:zk:v2:passphrase-kek"
INFO_RECOVERY_KEK          = b"jklqw:zk:v2:recovery-kek"
INFO_BLIND_ID_V2           = b"ecosystem:drive:blind-id:v2"

DOMAIN_KEM                 = b"PQC-VAULT-v1-HYBRID-KEM"
DOMAIN_SIG                 = b"PQC-VAULT-v1-HYBRID-SIG"
DOMAIN_SEAL                = b"PQC-VAULT-v1-SEALED-MSG"
```

### 5.2 Key Generation & Derivation Tree
```text
User Passphrase (UTF-8) + kdfSalt (32B random)
        │
        ▼  Argon2id (m=65536 KiB, t=3, p=1, out=32B)
  passphraseMaster (32B, zeroized after HKDF)
        │
        ▼  HKDF-SHA3-256(ikm=passphraseMaster, salt=kdfSalt, info="jklqw:zk:v2:passphrase-kek")
  PassphraseKEK (32B, AES-256-GCM key)
        │
        └── wraps ──► DEK_root (32B random)
                      AAD = UTF8("jklqw:zk:v2|dek-wrap|" + vaultId)
                      ──► wrappedDek (b64url(ct||tag)), wrappedDekNonce (b64url(12B))

RecoveryKey raw entropy (32B random) + recoverySalt (32B random)
        │
        ▼  HKDF-SHA3-256(ikm=recoveryRaw, salt=recoverySalt, info="jklqw:zk:v2:recovery-kek")
  RecoveryKEK (32B, AES-256-GCM key)
        │
        └── wraps ──► DEK_root (32B random)
                      AAD = UTF8("jklqw:zk:v2|recovery-wrap|" + vaultId)
                      ──► recoveryWrappedDek (b64url(ct||tag)), recoveryNonce (b64url(12B))

DEK_root (32B, held strictly in volatile RAM)
        ├── AES-256-GCM wraps ──► KeyBundle JSON (AAD = UTF8("jklqw:zk:v2|keybundle|" + vaultId))
        │                         ──► wrappedKeyBundle (b64url(ct||tag)), wrappedKeyBundleNonce (b64url(12B))
        │
        ├── HKDF-SHA3-256(ikm=DEK_root, salt=ECOSYSTEM_HKDF_SALT_V2, info="ecosystem:drive:blind-id:v2")
        │   ──► K_blind (32B, HMAC-SHA3-256 key for Drive blob filenames)
        │
        ├── Mode A (per-envelope / EpochKey / BoardKey / FileKey wrap):
        │   ML-KEM-1024 + X25519 + HKDF-SHA3-256 ──► fresh 32B AES-256-GCM key
        │
        └── Mode B (records inside an epoch or board):
            recordKey = HKDF-SHA3-256(
                ikm  = EpochKey(32B) || DEK_root(32B),
                salt = ECOSYSTEM_HKDF_SALT_V2,
                info = moduleDomainInfo,
                len  = 32
            )
```

> **Note on `EpochKey` and cross-user boards:**
> - For single-user vault modules (`cal`, `mem`, `gal`, `cnt`, `sms`, `call`, `bmk`, `ai`, personal `sbd`), `EpochKey` (32 random bytes) is wrapped using Mode A to the user's `encPub` and stored in `<prefix>/manifest.enc` under `epochs[epochId]`.
> - For shared collaborative boards (`syncboard`), `BoardKey` (32 random bytes) is wrapped using Mode A to each member's `encPub` and stored in `BoardMember.wrappedBoardKey` (referenced by `keyId = boardEpochId`). When a board does not share a user's `DEK_root`, `DEK_root` MUST be replaced by 32 zero bytes (`0x00 * 32`) or an empty `boardRoot` as explicitly specified in Phase 5; for single-user vault Mode B envelopes, `ikm = EpochKey(32B) || DEK_root(32B)` is normative.

### 5.3 Canonical `moduleDomainInfo` Strings (`v=2`)

| Module / Purpose | `namespace` / `dataType` | Drive `prefix` | HKDF `info` (UTF-8) |
| :--- | :--- | :--- | :--- |
| Vault verifier | `verifier` | — | `ecosystem:vault:verifier:v2` |
| Drive manifest | `manifest` | `<prefix>/manifest.enc` | `ecosystem:drive:sync:v2` |
| Blind ID key | — | — | `ecosystem:drive:blind-id:v2` |
| Calendar | `calendar` | `cal` | `ecosystem:calendar:data:v2` |
| MEMOIR | `memoir` | `mem` | `ecosystem:memoir:bridge:v2` |
| SyncBoard | `syncboard` | `sbd` | `ecosystem:syncboard:data:v2` |
| Gallery | `gallery` | `gal` | `ecosystem:gallery:data:v2` |
| Gallery chunks | `gallery_chunk` | `gal` | `ecosystem:gallery:data:v2` |
| Contacts | `contacts` | `cnt` | `ecosystem:contacts:data:v2` |
| SMS | `sms` | `sms` | `ecosystem:sms:data:v2` |
| Calls | `calls` | `call` | `ecosystem:calls:data:v2` |
| Bookmarks | `bookmarks` | `bmk` | `ecosystem:bookmarks:data:v2` |
| AI Chat | `aichat` | `ai` | `ecosystem:ai-chat:data:v2` |

### 5.4 Blinded Drive Blob IDs
Never leak plaintext record UUIDs in Drive object paths:
```text
blobId = "<prefix>/rec_" + hex_lower(HMAC-SHA3-256(K_blind, UTF8("record:" + recordId)))[0:32] + ".enc"
```
Unblinded module manifests live at `<prefix>/manifest.enc`.
Gallery binary chunks live at `gal/chunk_<sha24>_<index>.enc` (where `<sha24>` is the first 24 lowercase hex chars of the asset's plaintext SHA-256 — or blinded equivalent in future versions).

### 5.5 `wrappedKeyBundle` Plaintext JSON Schema
Encrypted under `DEK_root` with `AES-256-GCM`, 12B nonce, AAD = `UTF8("jklqw:zk:v2|keybundle|" + vaultId)`:
```json
{
  "v": 2,
  "encAlg": "ML-KEM-1024+X25519",
  "signAlg": "ML-DSA-87+Ed25519",
  "encKid": "<16 lowercase hex>",
  "signKid": "<16 lowercase hex>",
  "encPriv": {
    "x25519": "<b64url 32B raw private scalar>",
    "mlKem1024Seed": "<b64url 64B FIPS 203 seed d||z>"
  },
  "signPriv": {
    "ed25519": "<b64url 32B raw private seed>",
    "mlDsa87Seed": "<b64url 32B FIPS 204 seed xi>"
  }
}
```

---

## 6. Hybrid KEM Combiner & `PQCV v1` Binary Wire Formats

Matches [`pqc_vault_suite-v2/pqc_vault/src/pqc_vault/core.py`](./pqc_vault_suite-v2/pqc_vault/src/pqc_vault/core.py) byte-for-byte.

### 6.1 Transcript-Bound Hybrid KEM Combiner
```text
ikm          = ss_mlkem1024 (32B) || ss_x25519 (32B)
context_info = b"PQC-VAULT-v1-HYBRID-KEM"
            || eph_x25519_pk (32B)
            || recipient_x25519_pk (32B)
            || SHA3-256(ml_kem_ct) (32B)
            || SHA3-256(recipient_ml_kem_pk) (32B)
sym_key      = HKDF-SHA3-256(ikm=ikm, salt=salt(32B), info=context_info, length=32)
```
> **Security invariant:** Never omit either shared secret, either X25519 public key, or either ML-KEM SHA3-256 hash from `context_info`.

### 6.2 `PQCV v1` Message Envelope (`MODE_MESSAGE = 1`) & Sealed Message (`MODE_SEALED_MESSAGE = 3`)
```text
+------------+---------+------+------+-------+---------------+------------+-----------+------------------+
| MAGIC (4B) | VER(1B) | MODE | SALT | NONCE | EPH_X25519_PK | KEM_CT_LEN | ML_KEM_CT | AES_GCM_CT + TAG |
|  b"PQCV"   |  0x01   | 1|3  | 32B  |  12B  |     32B       | uint16 BE  |  1568 B   |  len(pt) + 16B   |
+------------+---------+------+------+-------+---------------+------------+-----------+------------------+
|<------------------------------- header (authenticated AAD prefix) ----------------->|
```
- AEAD: `AES-256-GCM`, key = `sym_key`, nonce = `NONCE(12B)`, AAD = `header || caller_aad`.
- For `MODE_SEALED_MESSAGE = 3`, decrypted plaintext is:
  `sig_len (uint32 BE, 4B) || hybrid_sig (sig_len B) || actual_plaintext`
  where `hybrid_sig` signs:
  `b"PQC-VAULT-v1-SEALED-MSG" || ASCII(recipient_kid) || SHA3-256(caller_aad) || SHA3-256(actual_plaintext)`

### 6.3 `PQCV v1` Streaming File Archive (`MODE_STREAM_FILE = 2`)
```text
Header (80 + 1568 = 1648 bytes):
  MAGIC(4B="PQCV") | VER(1B=1) | MODE(1B=2) | SALT(32B) | NONCE_PREFIX(8B)
  | EPH_X25519_PK(32B) | KEM_CT_LEN(uint16 BE, 2B) | ML_KEM_CT(1568B)

Repeated Chunks (chunk_idx = 0, 1, ..., N):
  CT_LEN(uint32 BE, 4B) | IS_LAST(uint8, 1B: 0 or 1) | AES_GCM_CT_CHUNK(CT_LEN B)
```
- `chunk_nonce = NONCE_PREFIX(8B) || uint32_be(chunk_idx)`
- `chunk_aad   = SHA3-256(Header)(32B) || uint32_be(chunk_idx) || uint8(is_last)`
- Decryption MUST confirm `is_last == 1` on final chunk and zero trailing bytes after it.

### 6.4 `PQCV v1` Hybrid Digital Signature Binary Format
Signed digest:
```text
digest = b"PQC-VAULT-v1-HYBRID-SIG" || SHA3-512(message_bytes)
```
Both `Ed25519` and `ML-DSA-87` (context = empty `b""`) sign `digest`.
Wire format:
```text
MAGIC(4B="PQCV") | VER(1B=1) | LEN_ED(uint16 BE, 2B=64) | LEN_PQ(uint16 BE, 2B=4627)
| SIG_ED25519(64B) | SIG_ML_DSA_87(4627B)
```
Total signature size: `4 + 1 + 2 + 2 + 64 + 4627 = 4700 bytes` (`6267` Base64URL chars).
Verification **MUST** succeed for **BOTH** `Ed25519` AND `ML-DSA-87`.

---

## 7. Unified `EncryptedEnvelope v2` JSON Schema

### 7.1 Mode A — Per-Envelope Hybrid KEM (`ML-KEM-1024+X25519+AES-256-GCM`)
Used for: `EpochKey` wraps in manifests, `BoardMember.wrappedBoardKey`, attachment `FileKey` wraps, cross-user sealed items, and standalone sensitive records.
- `kemCiphertext` = `base64url(salt(32) || eph_x25519_pk(32) || ml_kem_ct(1568))` (raw length = **1632 bytes**).
- `keyId` = `recipientEncKid` (16 lowercase hex).
- `sym_key` derived using §6.1 transcript-bound combiner.
- **Exact AAD (UTF-8):**
  ```text
  v2|<namespace>|<id>|ML-KEM-1024+X25519+AES-256-GCM|<recipientEncKid>
  ```
- **JSON Schema:**
  ```json
  {
    "v": 2,
    "id": "<recordId>",
    "namespace": "<namespace>",
    "dataType": "<namespace>",
    "alg": "ML-KEM-1024+X25519+AES-256-GCM",
    "keyId": "<recipientEncKid>",
    "kemCiphertext": "<b64url 1632B>",
    "iv": "<b64url 12B>",
    "ciphertext": "<b64url ct||16B_tag>",
    "ciphertextSha256": "<64 lowercase hex SHA-256(raw ct||tag)>",
    "updatedAt": "<ISO-8601 UTC>"
  }
  ```

### 7.2 Mode B — Hybrid-Epoch Domain Key (`PQC-EPOCH-AES-256-GCM`)
Used for: bulk module records (`cal`, `mem`, `sbd`, `gal`, `cnt`, `sms`, `call`, `bmk`, `ai`) and high-frequency updates. Each `EpochKey` (32B random) is wrapped with **Mode A** (`namespace = "manifest"`, `id = epochId`).
- `keyId` = `epochId` (e.g. `"ep_2026_12_01"`).
- `kemCiphertext` is **omitted**.
- `recordKey = HKDF-SHA3-256(ikm = EpochKey(32B) || DEK_root(32B), salt = b"jklqw-zero-knowledge-ecosystem-v2", info = moduleDomainInfo, length = 32)`.
- **Exact AAD (UTF-8):**
  ```text
  v2|<namespace>|<id>|PQC-EPOCH-AES-256-GCM|<epochId>
  ```
- **JSON Schema:**
  ```json
  {
    "v": 2,
    "id": "<recordId>",
    "namespace": "<namespace>",
    "dataType": "<namespace>",
    "alg": "PQC-EPOCH-AES-256-GCM",
    "keyId": "<epochId>",
    "iv": "<b64url 12B>",
    "ciphertext": "<b64url ct||16B_tag>",
    "ciphertextSha256": "<64 lowercase hex SHA-256(raw ct||tag)>",
    "updatedAt": "<ISO-8601 UTC>"
  }
  ```

### 7.3 Optional Envelope Signature Fields
When an envelope is author-signed (optional for cross-user/sealed records):
- `"signature"`: `<b64url of PQCV v1 hybrid signature over UTF-8 canonical string "v2|<namespace>|<id>|<alg>|<keyId>|<ciphertextSha256>|<updatedAt>">`
- `"signerKid"`: `<16 lowercase hex signKid>`

### 7.4 Dual-Read Compatibility Rules (`v=1` Legacy Readers)
- All **new writes** across every client MUST emit `v: 2` envelopes.
- Readers MUST inspect `envelope.v`:
  - `v === 2`: verify `ciphertextSha256`, dispatch on `alg` (Mode A vs Mode B), decode **Base64URL (no padding)**, AAD = `v2|<namespace>|<id>|<alg>|<keyId>`.
  - `v === 1` (`calendar-vault` / Android legacy): decode **standard Base64**, `AES-256-GCM`, `HKDF-SHA256` with salt `b"jklqw-zero-knowledge-ecosystem-v1"` and `info = "ecosystem:*:v1"`, AAD = `v1|<namespace>|<id>`.
  - `MEMOIR` legacy v1 (`envelopeVersion === 1`): decode **Base64URL**, `Argon2id` (16B salt) + `HKDF-SHA256` (`info = "memoir:v1|kdf|passphrase-kek"`), 256B block unpadding, AAD = `memoir:v1|memory|user:<userId>|id:<memoryId>`.
  - `strata` legacy `STRB v2`: `XChaCha20-Poly1305` / `AES-256-GCM` with length-prefixed `strata/v2/blob-aad`.

---

## 8. Strict Hash Semantics (Fixes Existing Android Discrepancy)

| Field / Header | Exact Input Bytes | Encoding |
| :--- | :--- | :--- |
| `EncryptedEnvelope.ciphertextSha256` | Raw decoded AEAD `ciphertext \|\| 16B_tag` bytes **only** | 64-char lowercase hex `SHA-256` |
| `X-Ciphertext-SHA256` (HTTP request & response header) | **Exact raw HTTP body bytes** (e.g., UTF-8 bytes of serialized envelope JSON, or raw archive bytes) | 64-char lowercase hex `SHA-256` |
| `ManifestEntry.wireSha256` | **Exact raw HTTP body bytes** uploaded for `blobId` (matches `X-Ciphertext-SHA256`) | 64-char lowercase hex `SHA-256` |
| `ManifestEntry.ciphertextSha256` *(optional)* | Raw decoded AEAD `ciphertext \|\| 16B_tag` bytes inside the envelope | 64-char lowercase hex `SHA-256` |

- On `PUT /api/v1/blobs/{blobId}`, Drive MUST recompute `SHA-256(raw_body)` and reject mismatch with `400` / `422` (`HASH_MISMATCH`).
- On `GET /api/v1/blobs/{blobId}`, clients MUST verify `SHA-256(response_body) == X-Ciphertext-SHA256` (when present) using constant-time comparison.
- On manifest upload/download, `X-Vault-Data-Type` header is `"manifest"` (NOT the module name).

---

## 9. HTTP Server Response Signature Contract

Every Drive ZK endpoint (`/api/v1/vault/*`, `/api/v1/blobs*`) signs responses when the server hybrid signing key is configured:

- **Response Headers:**
  - `X-Server-Alg`: `HYBRID-MLDSA87-ED25519`
  - `X-Server-Timestamp`: exact timestamp string (e.g. `2026-12-31T22:00:00Z`)
  - `X-Server-Signature`: Base64URL (no padding) of `PQCV v1` hybrid signature (§6.4)
- **Canonical Signed Message (UTF-8):**
  ```text
  <METHOD>|<PATH>|<TIMESTAMP>|<SHA256_HEX(BODY)>
  ```
  - `<METHOD>`: uppercase HTTP verb (`GET`, `PUT`, `DELETE`, `POST`).
  - `<PATH>`: request target path **including query string** exactly as received (e.g. `/api/v1/blobs?prefix=cal%2F`).
  - `<TIMESTAMP>`: exact `X-Server-Timestamp` response header value.
  - `<SHA256_HEX(BODY)>`: 64-char lowercase hex SHA-256 of exact raw response body bytes (for empty body `DELETE`/`204`, `e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855`).
- **Server Public Key Discovery:**
  - `GET /api/v1/vault/server-public-key` returns:
    ```json
    {
      "alg": "HYBRID-MLDSA87-ED25519",
      "kid": "<16 lowercase hex signKid>",
      "ed25519PublicKey": "<b64url 32B>",
      "mlDsa87PublicKey": "<b64url 2592B>",
      "ecdsaP256PublicKey": "<optional legacy b64url X.509 DER>"
    }
    ```
  - Clients may still fall back to legacy `X-Server-Alg: ECDSA-P256` or `ED25519` only when explicitly permitted by configuration (`strictSignatureCheck = false`).

---

## 10. Drive REST API Contract (`v=2` Zero-Knowledge Sync)

All routes require `Authorization: Bearer <user JWT>` (except `GET /api/v1/vault/server-public-key`, which is public).

### 10.1 `GET /api/v1/vault/bootstrap` & `PUT /api/v1/vault/bootstrap`
Optimistic concurrency via `ETag` / `If-Match` (`412 Precondition Failed` on mismatch).
Payload JSON (never contains plaintext secrets, passphrases, `DEK_root`, or unwrapped private keys):
```json
{
  "schemaVersion": 2,
  "vaultId": "vault_<uuid>",
  "kdf": {
    "algorithm": "ARGON2ID",
    "memoryKiB": 65536,
    "iterations": 3,
    "parallelism": 1,
    "hashLen": 32,
    "salt": "<b64url 32B>"
  },
  "wrappedDek": "<b64url ct||16B_tag>",
  "wrappedDekNonce": "<b64url 12B>",
  "recovery": {
    "salt": "<b64url 32B>",
    "fingerprint": "<b64url SHA256(raw)[:12]>",
    "wrappedDek": "<b64url ct||16B_tag>",
    "nonce": "<b64url 12B>"
  },
  "publicKeys": {
    "encAlg": "ML-KEM-1024+X25519",
    "encKid": "<16 lowercase hex>",
    "x25519": "<b64url 32B>",
    "mlKem1024": "<b64url 1568B>",
    "signAlg": "ML-DSA-87+Ed25519",
    "signKid": "<16 lowercase hex>",
    "ed25519": "<b64url 32B>",
    "mlDsa87": "<b64url 2592B>"
  },
  "wrappedKeyBundle": "<b64url ct||16B_tag>",
  "wrappedKeyBundleNonce": "<b64url 12B>",
  "updatedAt": "<ISO-8601 UTC>"
}
```

### 10.2 `/api/v1/blobs` Endpoints
- `GET /api/v1/blobs?prefix=<prefix>&dataType=<optional>` → `200 OK` JSON array:
  ```json
  [
    {
      "blobId": "cal/rec_0123...cdef.enc",
      "dataType": "calendar",
      "blobKind": "record | manifest | chunk",
      "ciphertextSha256": "<64 lowercase hex wire SHA-256>",
      "etag": "\"<opaque-etag>\"",
      "updatedAt": "<ISO-8601 UTC>",
      "sizeBytes": 1234
    }
  ]
  ```
- `GET /api/v1/blobs/{blob_id:path}` → `200 OK` raw bytes + `ETag`, `X-Vault-Data-Type`, `X-Blob-Kind`, `X-Ciphertext-SHA256`, `X-Server-*` (`404` if missing).
- `PUT /api/v1/blobs/{blob_id:path}` → raw `application/octet-stream` body. Request headers: `X-Vault-Data-Type`, `X-Blob-Kind`, `X-Ciphertext-SHA256`, optional `If-Match`, optional `X-Chunk-Index`/`X-Chunk-Total`. Responses: `200`/`201` + `ETag`, `412` on `If-Match` mismatch, `400`/`422` on hash mismatch, `413` over size cap, `507` over quota.
- `DELETE /api/v1/blobs/{blob_id:path}` → optional `If-Match`. Responses: `204` / `404` / `412`.
- **Path validation regex:** `^(cal|mem|sbd|gal|cnt|sms|call|bmk|ai)/(manifest\.enc|rec_[0-9a-f]{32}\.enc|chunk_[0-9a-f]{24}_[0-9]{1,6}\.enc)$` (rejects `..`, backslashes, leading `/`, control chars).

### 10.3 Encrypted Module Manifest (`<prefix>/manifest.enc`)
Encrypted under `DEK_root` with Mode A (`namespace = "manifest"`, `id = "manifest"`, `alg = "ML-KEM-1024+X25519+AES-256-GCM"`), or under `HKDF-SHA3-256(DEK_root, salt, "ecosystem:drive:sync:v2")`:
```json
{
  "schemaVersion": 2,
  "vaultId": "vault_<uuid>",
  "module": "calendar | memoir | syncboard | gallery | contacts | sms | calls | bookmarks | aichat",
  "activeEpochId": "ep_2026_12_01",
  "epochs": {
    "ep_2026_12_01": { "...": "EncryptedEnvelope v2 Mode A wrapping raw 32B EpochKey" }
  },
  "updatedAt": "<ISO-8601 UTC>",
  "records": {
    "<recordId>": {
      "recordId": "<recordId>",
      "blobId": "<prefix>/rec_<32hex>.enc",
      "dataType": "<module>",
      "keyId": "ep_2026_12_01",
      "wireSha256": "<64 lowercase hex SHA-256 of raw HTTP body bytes>",
      "ciphertextSha256": "<64 lowercase hex SHA-256 of raw AEAD ct||tag>",
      "updatedAt": "<ISO-8601 UTC>",
      "rev": 1,
      "deleted": false
    }
  }
}
```
Deterministic LWW comparator:
1. Higher `updatedAt` (ISO-8601 UTC lexicographic) wins.
2. Tie-breaker 1: higher `rev` (integer).
3. Tie-breaker 2: lexicographically larger `deviceId`.

---

## 11. Canonical `v=2` Plaintext JSON Schemas

All synced records share these base LWW fields:
```json
{
  "id": "string",
  "createdAt": "ISO-8601 UTC",
  "updatedAt": "ISO-8601 UTC",
  "deletedAt": "ISO-8601 UTC | null",
  "rev": 1,
  "deviceId": "string"
}
```

### 11.1 `MEMOIR` (`namespace = "memoir"`, `prefix = "mem"`)
```json
{
  "id": "string",
  "dayKey": "YYYY-MM-DD",
  "entryDate": "ISO-8601 UTC",
  "title": "string",
  "bodyMarkdown": "string",
  "mood": "peaceful | reflective | grateful | melancholy | turbulent | focused | null",
  "tags": ["string"],
  "isPinned": false,
  "isTimeCapsule": false,
  "unlockAt": "ISO-8601 UTC | null",
  "attachmentIds": ["string"],
  "schemaVersion": 2,
  "createdAt": "ISO-8601 UTC",
  "updatedAt": "ISO-8601 UTC",
  "deletedAt": null,
  "rev": 1,
  "deviceId": "string"
}
```
> **Client compatibility:** On read from legacy Android entries, map `titlePreview`→`title`, `body`/`excerpt`→`bodyMarkdown`, and Persian mood label `"آرام"`→`"peaceful"`.

### 11.2 `Calendar` (`namespace = "calendar"`, `prefix = "cal"`)
Event (`kind = "event"`):
```json
{
  "id": "string",
  "kind": "event",
  "title": "string",
  "description": "string",
  "dayKey": "YYYY-MM-DD",
  "allDay": false,
  "startTime": "HH:MM (empty string if allDay)",
  "endTime": "HH:MM (empty string if allDay)",
  "color": "#6366f1",
  "tags": ["string"],
  "recurrence": {
    "freq": "DAILY | WEEKLY | MONTHLY | YEARLY",
    "interval": 1,
    "until": "YYYY-MM-DD | undefined",
    "count": "number | undefined",
    "byWeekday": [0]
  },
  "memoirLinks": [
    {
      "memoirEntryId": "string",
      "dayKey": "YYYY-MM-DD",
      "relation": "REFLECTION | ATTACHED_MEMORY | DAILY_LOG",
      "titleHint": "string | undefined"
    }
  ],
  "createdAt": "ISO-8601 UTC",
  "updatedAt": "ISO-8601 UTC",
  "deletedAt": null,
  "rev": 1,
  "deviceId": "string"
}
```
Task (`kind = "task"`):
```json
{
  "id": "string",
  "kind": "task",
  "title": "string",
  "notes": "string",
  "dayKey": "YYYY-MM-DD | null",
  "completed": false,
  "priority": 2,
  "tags": ["string"],
  "linkedEventId": "string | undefined",
  "memoirLinks": [],
  "createdAt": "ISO-8601 UTC",
  "updatedAt": "ISO-8601 UTC",
  "deletedAt": null,
  "rev": 1,
  "deviceId": "string"
}
```

### 11.3 `SyncBoard` (`namespace = "syncboard"`, `prefix = "sbd"`)
Document (`kind = "syncboard_doc"`):
```json
{
  "id": "sbd_<uuid>",
  "kind": "syncboard_doc",
  "title": "string",
  "docType": "MARKDOWN | CODE | WHITEBOARD | DOC | SHEET | IMPORTED_FILE",
  "content": "UTF-8 string or base64:<b64url>",
  "yjsSnapshotBase64": "string | undefined",
  "mimeType": "string",
  "language": "string | undefined",
  "folderPath": "/normalized/path",
  "sizeBytes": 0,
  "sourceAppHint": "string",
  "createdAt": "ISO-8601 UTC",
  "updatedAt": "ISO-8601 UTC",
  "deletedAt": null,
  "rev": 1,
  "deviceId": "string"
}
```
Folder (`kind = "drive_folder"`):
```json
{
  "id": "fld_<uuid>",
  "kind": "drive_folder",
  "name": "string",
  "parentPath": "/",
  "createdAt": "ISO-8601 UTC",
  "updatedAt": "ISO-8601 UTC",
  "deletedAt": null,
  "rev": 1,
  "deviceId": "string"
}
```
> **Unknown `kind` rule:** Android stores `kind = "launcher_layout"` in the `syncboard` namespace. Web `syncboard` and `Drive` clients **MUST** preserve and ignore unknown `kind` records during sync/manifest merges without deleting or overwriting them.

### 11.4 Android-Only Synced Module Note
`GALLERY`, `CONTACTS`, `SMS`, `CALLS`, `BOOKMARKS`, and `AI_CHAT` remain on `vault-sync-android-main` using Mode B (`v=2`) with their existing plaintext fields, except:
- `SMS` and `AI_CHAT` messages **MUST** strip local filesystem `attachmentPath` before encrypting/syncing.
- `SMS` wire encryption upgrades from `[ZK1:...]` to `[ZK2:...]` (retaining `[ZK1:...]` decrypt fallback).

---

## 12. Standard Error Codes

| HTTP Status | Code | Trigger |
| :--- | :--- | :--- |
| `400` / `422` | `HASH_MISMATCH` | `SHA-256(body) != X-Ciphertext-SHA256` |
| `400` | `INVALID_BLOB_PATH` | `blobId` fails strict path regex |
| `401` | `UNAUTHORIZED` | Missing/invalid Bearer JWT |
| `412` | `SYNC_CONFLICT` | `If-Match` ETag mismatch |
| `413` | `PAYLOAD_TOO_LARGE` | Blob or bootstrap exceeds server cap |
| `507` | `QUOTA_EXCEEDED` | User storage quota exhausted |
