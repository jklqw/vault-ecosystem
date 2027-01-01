# Hearth Security Architecture (`v0.1.0`)

## 1. Trust Boundaries

```text
Internet
  │
  ├── HTTPS/WSS  {$HEARTH_DOMAIN}        ──► Caddy ──► apps/web (:3000) & apps/api (:3001)
  ├── HTTPS/WSS  *.{$PREVIEW_DOMAIN}     ──► Caddy ──► apps/port-proxy (:3003)   [isolated origin]
  └── SSH :2222                          ──► apps/ssh-gateway (:2222)             [pubkey-only, no sshd in sbx]

Private Network / Local Unix Socket (blocked at public edge)
  ├── apps/api ◄── A.1 /v1/blobs*        ──► Drive (/v1/blobs*, sandbox_blobs)
  ├── apps/api ◄── A.2 /v1/keys:derive   ──► Drive (/v1/keys:derive, HKDF-SHA256)
  ├── apps/api ◄── A.3 /internal/strata/hooks (HMAC-SHA256 + ±300s + Redis replay guard)
  ├── apps/api / sync-worker / ssh-gateway / port-proxy ──► stratad v0.1.0 (OpenAPI v1.0.0)
  └── apps/runner (preserved WIDE ephemeral single-file runner; sole Docker socket holder)
```

**Hard Isolation Guarantees:**
- `apps/api`, `apps/sync-worker`, `apps/ssh-gateway`, and `apps/port-proxy` have **zero `dockerode` dependency** and **never mount the Docker socket**.
- `apps/runner` remains strictly isolated for legacy ephemeral single-file "Run" jobs.
- Public reverse proxy blocks `/internal/*`, `/v1/blobs*`, `/v1/keys:derive`, and `/metrics` with `403`.

## 2. Strata ⇄ Hearth Contract Controls (v1.0)

| Contract | Endpoint | Authentication & Guardrails |
|---|---|---|
| **A.1 BlobStore** | `/v1/blobs*` | Fail-closed constant-time `STRATA_CONTRACT_TOKEN` (SHA-256 + `timingSafeEqual`) + strict `X-Strata-Owner` validation. Opaque encrypted blobs ≤ 16 MiB (`413`), idempotent `PUT` with `409` size-conflict guard, `507` owner quota guard, zero cross-owner dedupe. |
| **A.2 KeyProvider** | `POST /v1/keys:derive` | Fail-closed `STRATA_CONTRACT_TOKEN`. `KeyDerivationProvider` interface keeps Hearth ready for a future Zero-Knowledge `SessionKeyProvider` (R7). Responses set `Cache-Control: no-store`. Key material is never logged. |
| **A.3 Hooks** | `POST /internal/strata/hooks` | Fail-closed `STRATA_HOOK_SECRET`. Verifies raw wire bytes with `HMAC-SHA256(secret, "${ts}.${rawBody}")` via `timingSafeEqual`, rejects timestamp skew > ±300s (`401`), enforces `payload.ts === X-Strata-Timestamp` (`401`), and prevents replay across replicas via `RedisDeliveryReplayGuard` (`SET hearth:hook-delivery:<sha256> 1 NX EX 600` → `409`, in-memory fallback on Redis error). Failed `post_stop` returns `503` without recording `delivery_id` so Strata never evicts unsaved Home data. |

## 3. Control-Plane & Web Hardening

- **Sessions & CSRF:** `webide_session` (`HttpOnly`, `SameSite=Lax`, no `Domain=`) and `webide_csrf` (`HttpOnly`, `SameSite=Strict`, no `Domain=`). All cookie-authenticated mutations require matching HMAC-signed `X-CSRF-Token` (`403 CSRF_INVALID`).
- **Preview-Origin Isolation:** `{$PREVIEW_DOMAIN}` is a distinct origin from `{$HEARTH_DOMAIN}`. API CORS rejects preview origins. `apps/port-proxy` validates strict `Host` headers, blocks SSRF/privileged ports, strips `webide_session`/`webide_csrf`/`Authorization` cookies before forwarding upstream, scopes `Set-Cookie`, and enforces per-route rate limits.
- **CSP & Headers:** Next.js sets strict CSP supporting Monaco workers (`worker-src 'self' blob:`) and configured `http`/`ws` API origins, `frame-src 'none'`, `frame-ancestors 'none'`, `object-src 'none'`, `nosniff`, `DENY`, `COOP: same-origin`, `Permissions-Policy`. API Helmet sets `default-src 'none'; frame-ancestors 'none'`.
- **Rate Limits:** Global IP `@fastify/rate-limit` (`300/min`) plus per-user/per-session sliding-window mutation limiter on `/api/v1/{sandboxes,ssh-keys,abuse,quota}` (`429 RATE_LIMITED` + `Retry-After`).
- **Multi-Tenant Isolation:** Every sandbox, checkpoint, port, SSH key, home file, exec, terminal, and abuse-incident route scopes DB queries to `ownerId === request.user.id` and returns `404` on cross-tenant access. Internal endpoints reject cookie-only sessions with `401`.

## 4. Access Channel & Sync Hardening

- **SSH Gateway (`apps/ssh-gateway`):** No `sshd` inside sandboxes. Only `ssh-ed25519` and `ssh-rsa` (≥ 2048-bit) keys accepted. Password, keyboard-interactive, `none` auth, local/remote/agent/X11 forwarding, SFTP subsystem, and exec bypass are hard-disabled, with brute-force rate limiting.
- **WebSocket Terminal:** Wake-on-use issues single-use 30-second Redis tickets (`GETDEL`); long-lived session tokens never appear in WS URLs.
- **Two-Way Home Sync (`apps/sync-worker`):** Strict relative path validation (blocks `..`, leading `/`, backslashes, null bytes, control chars, encoded traversal, excessive length/depth), explicit symlink non-following, file-size/file-count/quota caps, and conflict-copy preservation (never silent overwrite).

## 5. Logging, Redaction & Zero-Data-Loss Quota

- Canonical redaction policy censors `authorization`, `cookie`, `set-cookie`, `x-csrf-token`, `x-strata-signature`, `password`, `token`, `secret`, `privateKey`, `private_key`, and derived `key` fields as `[REDACTED]` across `api`, `sync-worker`, `ssh-gateway`, `port-proxy`, and `AuditEvent.metadataJson`.
- Inline `Bearer ...`, `webide_session=...`, `webide_csrf=...`, and PEM private-key blocks are scrubbed before persistence.
- Quota ladder is strictly `80% warn → 95% notify → 100% soft-block` (never auto-deletes user data).
