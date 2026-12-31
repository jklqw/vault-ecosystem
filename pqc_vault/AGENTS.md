# AGENTS.md — AI Coding Agent Guide for `pqc_vault`

> **Purpose:** This file is the authoritative technical reference for AI coding agents (Claude Code, Codex, Cursor, Aider, Windsurf, Copilot, etc.) working on, integrating, or extending **PQC Vault**. Read this before modifying any cryptographic code, wire format, or API contract.

---

## 1. Project Overview

**PQC Vault** is a production-oriented **Hybrid Post-Quantum Cryptography** suite written in Python (>= 3.10) backed by the official Open Quantum Safe C library (`liboqs` via `liboqs-python`) and PyCA `cryptography`.

It provides four integration surfaces built over a single cryptographic core:
1. **Python Library (`pqc_vault`)**: Direct in-process encryption, decryption, streaming file encryption, hybrid digital signatures, authenticated sign-then-encrypt (`seal`/`open_sealed`), and password-protected keystores.
2. **REST API (`pqc_vault.api`)**: Stateless FastAPI service with Swagger docs (`/docs`), constant-time `X-API-Key` auth, CORS, payload/file size limits, and multipart streaming file endpoints.
3. **Python HTTP SDK (`pqc_vault.client.PQCVaultClient`)**: Synchronous `httpx` wrapper for calling the REST API from external services.
4. **CLI (`pqc-vault`)**: Command-line utility for keygen, file encryption/decryption, signing/verifying, and launching the API server.

---

## 2. Quick Commands (Setup, Run, Test)

```bash
# Install editable with core + API + client SDK + pytest
pip install -e ".[all,dev]"

# Run full unit + API integration test suite
pytest -v

# Run only cryptographic core tests
pytest tests/test_core.py -v

# Run only FastAPI integration tests
pytest tests/test_api.py -v

# Start REST API locally (dev mode if PQC_VAULT_API_KEY is unset)
pqc-vault serve --host 0.0.0.0 --port 8000 --reload

# Build & run via Docker (compiles liboqs 0.12.0 automatically in multi-stage build)
cp .env.example .env
docker compose up --build -d
```

---

## 3. Repository Map & Layered Architecture

Dependencies strictly flow downward (no circular imports):

```text
exceptions.py  <--  keys.py  <--  core.py  <--  { cli.py, api/*, client.py (HTTP only) }
```

| Path | Responsibility | Key Symbols |
| :--- | :--- | :--- |
| `src/pqc_vault/__init__.py` | Public package exports & `__version__` | `PQCVault`, key classes, exceptions, `KEM_ALG`, `SIG_ALG`, `PROTOCOL_VERSION` |
| `src/pqc_vault/exceptions.py` | Exception hierarchy | `PQCVaultError` -> `DecryptionError`, `VerificationError`, `KeyFormatError` |
| `src/pqc_vault/keys.py` | Frozen dataclasses for keys, JSON/dict serialization, deterministic `kid` | `HybridEncPublicKey`, `HybridEncPrivateKey`, `HybridSignPublicKey`, `HybridSignPrivateKey`, `_compute_kid` |
| `src/pqc_vault/core.py` | Complete cryptographic engine & wire format framing | `PQCVault` (keygen, KEM combiner, encrypt/decrypt, seal/open_sealed, encrypt_file/decrypt_file, sign/verify, export/import private key) |
| `src/pqc_vault/cli.py` | `argparse` CLI registered as `pqc-vault` | `main`, `cmd_keygen`, `cmd_encrypt`, `cmd_decrypt`, `cmd_sign`, `cmd_verify`, `cmd_serve` |
| `src/pqc_vault/client.py` | HTTP SDK for external projects (depends only on `httpx`) | `PQCVaultClient` |
| `src/pqc_vault/api/config.py` | Env-var settings dataclass | `APISettings`, `get_settings()` |
| `src/pqc_vault/api/security.py` | Constant-time `X-API-Key` header verification | `verify_api_key`, `api_key_header` |
| `src/pqc_vault/api/schemas.py` | Pydantic v2 request/response contracts | `KeyGenRequest/Response`, `PrivateKeyInput`, `Encrypt*`, `Decrypt*`, `Sign*`, `Verify*`, `Seal*`, `OpenSealed*`, `HealthResponse` |
| `src/pqc_vault/api/app.py` | FastAPI factory (`create_app`) & module-level `app` | All `/health` and `/v1/*` routes, temp-file cleanup via `BackgroundTasks` |
| `tests/test_core.py` | Unit tests for crypto, AAD, tampering, truncation, keystores | `test_*` |
| `tests/test_api.py` | End-to-end FastAPI `TestClient` tests incl. auth & file uploads | `test_health_endpoint`, `test_api_key_authentication`, `test_full_api_crypto_workflow` |
| `examples/*.py` | Runnable integration examples | `local_usage.py`, `sign_then_encrypt.py`, `api_client_usage.py` |
| `Dockerfile` / `docker-compose.yml` | Multi-stage build compiling `liboqs` from source + non-root runtime (`pqcuser`) | Exposes port `8000`, healthchecks `/health` |

---

## 4. Cryptographic Specification & Security Invariants

### 4.1 Algorithm Suite
- **Hybrid KEM:** `ML-KEM-1024` (NIST FIPS 203, Level 5) + `X25519` (RFC 7748)
- **KEM Combiner:** `HKDF-SHA3-256` producing a 32-byte (256-bit) symmetric key
- **Symmetric AEAD:** `AES-256-GCM` (12-byte nonce, 16-byte authentication tag)
- **Hybrid Digital Signature:** `ML-DSA-87` (NIST FIPS 204, Level 5) + `Ed25519` (RFC 8032), both signing `DOMAIN_SIG || SHA3-512(data)`
- **Encrypted Keystore:** `Scrypt(n=2**14, r=8, p=1)` + `AES-256-GCM` with AAD = `f"{key_type}:{kid}"`
- **Key ID (`kid`):** First 16 hex chars of `SHA3-256(prefix || len(p1):4B || p1 || len(p2):4B || p2)` where prefix is `"enc:"` or `"sig:"`.

### 4.2 Critical Security Invariants (DO NOT BREAK)
When editing `core.py`, `keys.py`, or `api/`, you **MUST** preserve every invariant below:

1. **Transcript-Bound Hybrid Combiner (`PQCVault._derive_hybrid_key`):**
   - `ikm = ss_pqc + ss_classic`
   - `context_info = DOMAIN_KEM || eph_x25519_pk || recipient_x25519_pk || SHA3-256(ml_kem_ct) || SHA3-256(recipient_ml_kem_pk)`
   - Never drop either shared secret, public key, or ciphertext hash from the HKDF `info`; this maintains IND-CCA2 security even if one primitive is weakened.
2. **Full Header Authentication:**
   - In message/sealed modes (`_encrypt_with_mode`), the entire binary `header` is prepended to caller `aad` (`header + aad`) as AES-GCM AAD. Any bit flip in magic, version, mode, salt, nonce, ephemeral key, or KEM ciphertext triggers `InvalidTag` -> `DecryptionError`.
3. **Chunked File Stream Integrity (`encrypt_file` / `decrypt_file`):**
   - Nonce per chunk is strictly `nonce_prefix (8B) || chunk_idx (uint32 BE)` — never reuse a nonce.
   - AAD per chunk is `SHA3-256(header) || chunk_idx (uint32 BE) || is_last (uint8)`.
   - `decrypt_file` MUST verify `is_last == 1` on the final chunk AND confirm zero trailing bytes exist after it, defending against truncation, reordering, deletion, and append attacks.
   - `decrypt_file` writes to a temporary file in `output_path.parent` and atomically moves it with `shutil.move` ONLY after all chunks authenticate; on any failure, the temp file is deleted. Never write directly to `output_path`.
4. **Sign-then-Encrypt Anti-Forwarding Binding (`seal` / `open_sealed`):**
   - Signed payload is `DOMAIN_SEAL || recipient_kid (ASCII) || SHA3-256(aad) || SHA3-256(plaintext)`.
   - Never sign raw `plaintext` without `recipient_kid` and `aad`; doing so re-opens surreptitious forwarding and AAD-swap attacks.
5. **Dual-Signature Enforcement (`verify`):**
   - `PQCVault.verify()` MUST require **both** Ed25519 AND ML-DSA-87 to succeed. Never short-circuit to `True` if only one succeeds.
6. **Domain Separation:**
   - Distinct ASCII domain constants (`DOMAIN_KEM`, `DOMAIN_SIG`, `DOMAIN_SEAL`) prevent cross-protocol replay. Add a new unique constant for any new cryptographic mode.
7. **No Pure-Python PQC Substitutions:**
   - Never replace `oqs` (`liboqs`) with custom or pure-Python lattice math (vulnerable to timing/side-channel attacks).
8. **Constant-Time Auth & No Secret Logging:**
   - API key comparison MUST use `secrets.compare_digest`.
   - Never log private keys, passphrases, shared secrets, or raw plaintexts in `api/app.py` or exception messages.

---

## 5. Exact Wire Formats & Data Schemas

All multi-byte integers are **Big-Endian (`>`)**.

### 5.1 Message Envelope (`MODE_MESSAGE = 1`) & Sealed Envelope (`MODE_SEALED_MESSAGE = 3`)
```text
+------------+---------+------+------+-------+---------------+------------+-----------+------------------+
| MAGIC (4B) | VER(1B) | MODE | SALT | NONCE | EPH_X25519_PK | KEM_CT_LEN | ML_KEM_CT | AES_GCM_CT + TAG |
|  b"PQCV"   |    1    | 1|3  | 32B  |  12B  |     32B       |   uint16   |  variable |  len(pt) + 16B   |
+------------+---------+------+------+-------+---------------+------------+-----------+------------------+
|<------------------------------- authenticated header (AAD prefix) ----------------->|
```
- For `MODE_SEALED_MESSAGE = 3`, the decrypted `plaintext` inside AES-GCM is:
  `sig_len (uint32 BE, 4B) || hybrid_signature (sig_len B) || actual_plaintext`

### 5.2 Streaming File Archive (`MODE_STREAM_FILE = 2`)
```text
Header:
  MAGIC(4B="PQCV") | VER(1B=1) | MODE(1B=2) | SALT(32B) | NONCE_PREFIX(8B) | EPH_X25519_PK(32B) | KEM_CT_LEN(2B) | ML_KEM_CT(var)

Repeated Chunks (chunk_idx = 0, 1, ..., N):
  CT_LEN(uint32 BE, 4B) | IS_LAST(uint8, 1B: 0 or 1) | AES_GCM_CT_CHUNK(CT_LEN B)
```
- `chunk_nonce = NONCE_PREFIX (8B) || chunk_idx (uint32 BE, 4B)`
- `chunk_aad   = SHA3-256(Header) (32B) || chunk_idx (uint32 BE, 4B) || IS_LAST (1B)`

### 5.3 Hybrid Signature Binary Format
```text
MAGIC(4B="PQCV") | VER(1B=1) | LEN_ED(uint16 BE, 2B) | LEN_PQ(uint16 BE, 2B) | SIG_ED25519(64B) | SIG_ML_DSA_87(var)
```

### 5.4 Key JSON Formats
- **Public Encryption Key:** `type = "PQC_VAULT_ENC_PUBLIC_KEY"`, fields: `version`, `kem_alg`, `kid`, `x25519` (b64), `ml_kem` (b64)
- **Public Signing Key:** `type = "PQC_VAULT_SIGN_PUBLIC_KEY"`, fields: `version`, `sig_alg`, `kid`, `ed25519` (b64), `ml_dsa` (b64)
- **Encrypted Keystore (Enc or Sign):** `type = "PQC_VAULT_ENC_PRIVATE_KEY"` or `"PQC_VAULT_SIGN_PRIVATE_KEY"`, fields: `version`, `kid`, `kdf` (`"scrypt"`), `kdf_params` (`{n, r, p}`), `salt` (b64), `nonce` (b64), `ciphertext` (b64)
- **Unencrypted Raw Private Key (in-memory/TLS API use only):** `type = "PQC_VAULT_ENC_PRIVATE_KEY_RAW"` or `"PQC_VAULT_SIGN_PRIVATE_KEY_RAW"`

---

## 6. REST API Contract Reference

Base URL default: `http://127.0.0.1:8000` | Interactive OpenAPI: `/docs` | Auth header: `X-API-Key` (enforced only when `PQC_VAULT_API_KEY` env var is non-empty).

| Method | Endpoint | Request | Response |
| :--- | :--- | :--- | :--- |
| `GET` | `/health` | — | `HealthResponse` (always public) |
| `POST` | `/v1/keys/encryption/generate` | `KeyGenRequest` (`passphrase?`) | `KeyGenResponse` (`kid`, `public_key`, `private_key_keystore` OR `private_key_raw`) |
| `POST` | `/v1/keys/signing/generate` | `KeyGenRequest` (`passphrase?`) | `KeyGenResponse` |
| `POST` | `/v1/encrypt` | `EncryptRequest` (`plaintext_b64`, `recipient_public_key`, `aad_b64?`) | `EncryptResponse` (`envelope_b64`, `recipient_kid`) |
| `POST` | `/v1/decrypt` | `DecryptRequest` (`envelope_b64`, `private_key`, `aad_b64?`) | `DecryptResponse` (`plaintext_b64`) |
| `POST` | `/v1/sign` | `SignRequest` (`data_b64`, `signing_key`) | `SignResponse` (`signature_b64`, `signer_kid`) |
| `POST` | `/v1/verify` | `VerifyRequest` (`data_b64`, `signature_b64`, `signer_public_key`) | `VerifyResponse` (`valid`, `signer_kid`) |
| `POST` | `/v1/seal` | `SealRequest` (`plaintext_b64`, `recipient_public_key`, `sender_signing_key`, `aad_b64?`) | `SealResponse` (`envelope_b64`, `recipient_kid`, `sender_kid`) |
| `POST` | `/v1/open` | `OpenSealedRequest` (`envelope_b64`, `recipient_private_key`, `sender_public_key`, `aad_b64?`) | `OpenSealedResponse` (`plaintext_b64`, `verified`, `sender_kid`) |
| `POST` | `/v1/files/encrypt` | Multipart form: `file`, `recipient_public_key_json` | Binary `FileResponse` (`*.pqc`) |
| `POST` | `/v1/files/decrypt` | Multipart form: `file`, `private_key_keystore_json`, `passphrase` | Binary `FileResponse` (original filename) |

**Error Handling Convention:**
- `400 Bad Request`: invalid Base64, invalid key format, wrong passphrase, decryption/tag failure, or signature verification failure.
- `401 Unauthorized`: missing or wrong `X-API-Key`.
- `413 Request Entity Too Large`: exceeds `PQC_VAULT_MAX_PAYLOAD_BYTES` or `PQC_VAULT_MAX_FILE_BYTES`.

---

## 7. Integration Recipes (Using `pqc_vault` in Other Projects)

### Recipe A: Direct Python Library (Lowest Latency)
```python
from pqc_vault import PQCVault, HybridEncPublicKey

priv, pub = PQCVault.generate_encryption_keypair()
envelope = PQCVault.encrypt(b"secret", pub, aad=b"table:users|col:ssn")
plaintext = PQCVault.decrypt(envelope, priv, aad=b"table:users|col:ssn")
```

### Recipe B: Microservice Integration via SDK
```python
from pqc_vault.client import PQCVaultClient

with PQCVaultClient("http://pqc-vault:8000", api_key="your-secret") as pqc:
    ct = pqc.encrypt(b"payload", recipient_pub_dict, aad=b"svc:billing")
```

### Recipe C: Key Rotation Pattern (Using `kid`)
- Store `{kid: public_key_dict}` and `{kid: encrypted_keystore_dict}` in your DB or secrets manager.
- Store `recipient_kid` alongside each ciphertext column in your database.
- On decrypt, look up the keystore matching `recipient_kid`, decrypt, and optionally re-encrypt under the latest active `kid`.

---

## 8. Modification & Extension Playbooks (For Future Agents)

### Playbook 1: Adding a New REST Endpoint
1. Define request/response Pydantic models in `src/pqc_vault/api/schemas.py`.
2. Add the route inside `create_app()` in `src/pqc_vault/api/app.py` with `dependencies=[Depends(verify_api_key)]`.
   - Decode Base64 via `_b64_decode(..., cfg.max_payload_bytes)`.
   - Resolve private keys via `_resolve_private_key(req.key, ExpectedClass)`.
   - Map `PQCVaultError` subclasses to `HTTPException(status_code=400)`.
3. Expose a matching helper method in `src/pqc_vault/client.py` (`PQCVaultClient`).
4. Add end-to-end tests in `tests/test_api.py`.

### Playbook 2: Changing Wire Format or Cryptographic Primitives
- **NEVER silently change header offsets or algorithms under `PROTOCOL_VERSION = 1`.**
- Increment `PROTOCOL_VERSION` (in `src/pqc_vault/keys.py`) to `2`.
- Keep v1 decoding branches in `_decrypt_with_mode`, `decrypt_file`, and `verify` so existing ciphertexts remain readable during migration.
- Add backward-compatibility test vectors in `tests/test_core.py`.

### Playbook 3: Adding Argon2id Keystore KDF Support
- In `core.py` (`export_private_key` / `import_private_key`), dispatch on `obj["kdf"]` (`"scrypt"` vs `"argon2id"`).
- Keep `"scrypt"` decoding intact so existing keystores continue to load seamlessly.

### Playbook 4: Adding Server-Side Key Management (Stateful KMS Mode)
- Keep existing stateless `/v1/*` routes untouched for backward compatibility.
- Introduce a pluggable `KeyStoreBackend` protocol (e.g., `src/pqc_vault/storage.py`) and new routes under `/v1/kms/keys/*` that reference keys by `kid` so private keys never cross the network.

### Playbook 5: Adding an Async HTTP Client
- Add `AsyncPQCVaultClient` in `src/pqc_vault/client.py` using `httpx.AsyncClient` with the exact same method names and signatures as `PQCVaultClient`.

---

## 9. Environment Variables & Gotchas

| Variable | Default | Notes |
| :--- | :--- | :--- |
| `PQC_VAULT_API_KEY` | `""` (empty) | **Empty = auth disabled (dev mode).** Always set in production. |
| `PQC_VAULT_CORS_ORIGINS` | `"*"` | Comma-separated origins. `allow_credentials` is intentionally `False`. |
| `PQC_VAULT_MAX_PAYLOAD_BYTES` | `10485760` (10 MiB) | Applies to JSON Base64 endpoints. |
| `PQC_VAULT_MAX_FILE_BYTES` | `104857600` (100 MiB) | Applies to `/v1/files/encrypt` and `/v1/files/decrypt`. |
| `PQC_VAULT_HOST` / `PORT` | `0.0.0.0` / `8000` | Used by `docker-compose.yml`. |

**Common Pitfalls:**
- **`liboqs` shared library not found locally:** Ensure `liboqs` is compiled/installed and `LD_LIBRARY_PATH=/usr/local/lib` (Linux) or `DYLD_LIBRARY_PATH` (macOS) is set, OR run inside Docker.
- **`create_app()` reads `APISettings` at app construction time** for CORS middleware, while route dependencies call `get_settings()` per request. In tests using `monkeypatch.setenv(...)`, instantiate `TestClient(create_app())` *after* setting env vars (see `tests/test_api.py`).
- **Base64 strict mode:** `_b64_decode` uses `validate=True`; whitespace or unpadded Base64 will return `400`.
- **Temp files on file endpoints:** Always register cleanup in `BackgroundTasks` AND clean up in `except` blocks to avoid leaking plaintext/ciphertext temp files.

---

## 10. Pre-Commit Verification Checklist for Agents

Before finishing any task on this repository, verify:
1. [ ] `pytest -v` passes with 0 failures and 0 skipped security tests.
2. [ ] Every tampered ciphertext, wrong AAD, wrong key, wrong sender, and truncated file test still raises the expected exception (`DecryptionError`, `VerificationError`, or `KeyFormatError`).
3. [ ] No secret material (keys, passphrases, shared secrets, plaintexts) is printed or logged.
4. [ ] If any API schema or endpoint changed, `src/pqc_vault/client.py`, `tests/test_api.py`, `README.md`, and this `AGENTS.md` were updated in lockstep.
5. [ ] If wire format changed, `PROTOCOL_VERSION` was bumped and v1 backwards compatibility was preserved.
