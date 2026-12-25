# Drive Sandbox Namespaces & Hearth Contract Reference

> Branch: `feat/sandbox-namespaces` (Phase H1, Plan IDs `H008`–`H015`).

This document describes the internal service APIs, database schema, security controls, and configuration added to **Drive** so **Hearth** and **Strata v0.1.0** can store opaque encrypted sandbox blobs, derive per-owner key material, manage locked `sandbox_home` root folders, and run optimistic two-way Home Sync **without weakening Drive's 7 existing document security controls** on standard Drive folders.

---

## 1. Boundary Overview

| Actor | Role |
|---|---|
| **Strata v0.1.0** | Encrypts checkpoint/diff blobs client-side and defines Contract A.1 / A.2. Never accesses Drive directly without Hearth's service gateway. |
| **Hearth** (`apps/api`, `apps/sync-worker`) | Authenticates to Drive's internal `/v1/*` routes using `DRIVE_SANDBOX_SERVICE_TOKEN`. Owns user plans, quotas, and wake-on-use orchestration. |
| **Drive** (this repo) | Stores opaque `sandbox_blobs`, derives HKDF-SHA256 keys, manages `sandbox_home` folders (`409 locked_by_sandbox`), serves optimistic Home Sync versioned commits & change feeds, and preserves all 7 standard document controls. |

---

## 2. Authentication & Common Headers

Every `/v1/*` internal endpoint requires **router-level fail-closed service authentication**:

- **`Authorization: Bearer <DRIVE_SANDBOX_SERVICE_TOKEN>`**
  - Verified in constant time using `hmac.compare_digest(sha256(candidate), sha256(expected))`.
  - **Fail-closed:** if `DRIVE_SANDBOX_SERVICE_TOKEN` is unset or empty, every request returns `401 unauthorized`.
  - Normal Drive user JWTs are **rejected** (`401`).
  - Candidate and expected tokens are never logged or echoed in error responses.
- **`X-Strata-Owner: <owner_id>`** (required on `/v1/blobs*` and `/v1/sandbox-homes*`)
  - Strictly validated: non-empty, `<= 128` chars, no control chars, no null bytes, no `/`, `\`, `.`, or `..`. Violations return `400 invalid_owner`.

---

## 3. Contract A.1 — Opaque BlobStore (`/v1/blobs*`)

Blobs are stored already-encrypted by Strata with **zero cross-owner deduplication** under:

```text
<STORAGE_ROOT>/sandbox_blobs/<sha256(owner_id)>/<id[0:2]>/<id[2:4]>/<id>
```

Writes stream in `64 KiB` chunks to a temporary file, enforce the hard `16 MiB` cap, commit atomically via `os.replace`, and set mode `0o600`. Blob IDs must match `^[0-9a-f]{64}$`.

| Method | Path | Request | Success | Errors |
|---|---|---|---|---|
| `POST` | `/v1/blobs:check` | `{"ids": ["<64hex>", ...]}` (max `1000`) | `200 {"missing": [...]}` | `400 too_many_ids / invalid_blob_id` |
| `HEAD` | `/v1/blobs/{id}` | — | `200` (`Content-Length`, `application/octet-stream`) | `400`, `404` |
| `GET` | `/v1/blobs/{id}` | — | `200` raw bytes (`nosniff`, `private, no-store`) | `400`, `404` |
| `PUT` | `/v1/blobs/{id}` | raw bytes (`<= 16 MiB`) | `201` new / `200` idempotent same size | `400`, `409 blob_size_conflict`, `413 payload_too_large`, `507 quota_exceeded` |
| `DELETE` | `/v1/blobs/{id}` | — | `204` (idempotent) | `400` |
| `GET` | `/v1/blobs` | `?prefix=&cursor=&limit=1..1000` | `200 {"ids": [...], "next": "..."}` | `400 invalid_query` |
| `GET` | `/v1/blobs:usage` | — | `200 {"bytes": N, "count": M}` | `400` |

**Cross-owner guarantee:** Owner B calling `check`, `HEAD`, `GET`, `PUT` (same ID, different size), `DELETE`, `LIST`, or `:usage` on Owner A's blob ID sees `missing`/`404`/`0 bytes`, gets an isolated `201` in Owner B's shard on `PUT`, and never affects Owner A's data.

---

## 4. Contract A.2 — KeyProvider (`POST /v1/keys:derive`)

Derives a 32-byte purpose-scoped key using RFC 5869 **HKDF-SHA256** (stdlib `hmac` + `hashlib`):

```text
info = "strata/v1/owner/{owner_id}/purpose/{purpose}/v{key_version}"
```

- **Request:** `{"owner_id": "<str>", "purpose": "owner" | "chunk" | "manifest", "key_version": <int >= 1 | null>}` (`null` defaults to `1`).
- **Response (`200`, `Cache-Control: no-store`, `Pragma: no-cache`):**
  ```json
  {
    "key_id": "drive-v1-<sha256_prefix>",
    "key_version": 1,
    "key": "<base64-encoded 32 bytes>"
  }
  ```
- **Errors:** `401 unauthorized` (missing/invalid service token or user JWT), `400 invalid_owner / invalid_purpose / invalid_key_version`, `503 key_provider_unconfigured / key_provider_misconfigured` (fail-closed when `DRIVE_KEY_DERIVATION_MASTER_KEY` is unset or not 32 bytes).
- **Forward compatibility:** Isolated in `backend/app/services/key_provider.py` so a future Zero-Knowledge / Passkey WebAuthn PRF key hierarchy can plug in without modifying callers.

---

## 5. `sandbox_home` Folders & Lock Guard

Root folders bound to sandboxes store `kind="sandbox_home"`, `sandbox_id=<id>`, and `locked_by_sandbox=true`:

| Method | Path | Auth | Behavior |
|---|---|---|---|
| `POST` | `/v1/sandbox-homes` | Service Bearer + `X-Strata-Owner` | Creates (or returns existing) locked root `<container_name>/`. `409 folder_name_conflict` if a different root folder already uses that name. |
| `POST` | `/v1/sandbox-homes/{folder_id}:unlock` | Service Bearer + `X-Strata-Owner` | Unlocks and clears `sandbox_id` (used on sandbox purge). |
| `PATCH` / `DELETE` | `/api/v1/folders/{folder_id}` | User JWT | Rejects rename, move, or delete of any locked folder (or parent containing a locked child) with **`409 {"code": "locked_by_sandbox"}`**. |

### Dual File Policy (`SandboxHomeFilePolicy`)

- **Standard Drive folders (`kind="standard"`):** Keep 100% of Drive's 7 existing document security controls (extension allowlist, magic-byte MIME check, Pillow verification, single-extension rule, blocklist, UUIDv4 keys, CSP/attachment headers).
- **`sandbox_home` folders (and all descendant subfolders):** Allow source code extensions (`.py`, `.js`, `.ts`, `.go`, `.rs`, `.c`, `.cpp`, `.h`, `.java`, `.sh`, `.json`, `.yaml`, `.toml`, `.md`, `.html`, `.css`, etc.), project files (`Makefile`, `Dockerfile`), dotfiles (`.bashrc`, `.gitignore`, `.env.example`), and 0-byte source files.
- **Preserved invariants in `sandbox_home`:** Rejects `..`, absolute paths, backslashes, null bytes, control chars, and Windows reserved names; keeps extensionless UUIDv4 disk keys, streaming `MAX_FILE_SIZE_BYTES` cap, and atomic quota accounting; **always serves downloads with `Content-Type: application/octet-stream`, `X-Content-Type-Options: nosniff`, `Content-Disposition: attachment`, and `Content-Security-Policy: default-src 'none'; sandbox`**.

---

## 6. Home Sync API (`/v1/sandbox-homes/{sandbox_id}/sync/*`)

Protected by fail-closed service bearer auth + `X-Strata-Owner` ownership verification (`404` for foreign/unknown `sandbox_id`):

| Method | Path | Behavior |
|---|---|---|
| `GET` | `/v1/sandbox-homes/{sandbox_id}/sync/changes?cursor=0&limit=1..500` | Returns `{"current_version": N, "changes": [...], "next_cursor": "<seq>" | null}`. |
| `POST` | `/v1/sandbox-homes/{sandbox_id}/sync/commit` | Body: `{"base_version": N, "ops": [{"op": "upsert"|"delete", "path": "...", "size_bytes": M, "sha256": "<64hex>"}]}`. Validates relative POSIX paths (`400 invalid_path`), `sha256` (`400 invalid_sha256`), and quota (`507 quota_exceeded`). Atomically checks `current_version == base_version`; returns **`409 {"code": "version_conflict", "current_version": actual}`** on stale base without mutating state. On match, increments version to `base_version + 1` and appends `SandboxHomeChange` rows. |

---

## 7. Environment Variables

| Variable | Default | Notes |
|---|---|---|
| `DRIVE_SANDBOX_SERVICE_TOKEN` | `""` | Required for all `/v1/*` internal routes. Empty → fail-closed `401`. Generate with `openssl rand -hex 32`. |
| `DRIVE_KEY_DERIVATION_MASTER_KEY` | `""` | Required for `POST /v1/keys:derive`. Must be 32 bytes (64-char hex or base64). Empty/invalid → fail-closed `503`. |
| `SANDBOX_BLOB_MAX_BYTES` | `16777216` (`16 MiB`) | Streaming hard cap for `PUT /v1/blobs/{id}`. |
| `SANDBOX_BLOB_CHECK_MAX_IDS` | `1000` | Maximum IDs accepted by `POST /v1/blobs:check`. |

---

## 8. Database Migrations

Linear Alembic chain:

```text
0001_initial_schema -> 0002_sandbox_blobs -> 0003_sandbox_home_folder -> 0004_sandbox_home_sync
```

Verify migration chain integrity via `backend/tests/test_phase_h1_regression.py`. Run `alembic upgrade head` against PostgreSQL 16 during deployment.
