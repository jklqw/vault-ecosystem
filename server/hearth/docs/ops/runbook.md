# Hearth Operator Runbook (`v0.1.0`)

## 1. Startup Order

Bring services up in dependency order so hooks, storage, and wake locks are ready before user traffic arrives:

1. **PostgreSQL 16 & Redis 7** (`noeviction` + AOF enabled on Redis so replay guards and distributed locks are never evicted under memory pressure).
2. **`stratad` v0.1.0** (listening on `STRATA_SOCKET_PATH` or mTLS `STRATA_BASE_URL`, configured with Hearth's A.1/A.2/A.3 URLs and shared tokens/secrets).
3. **Drive** (`feat/sandbox-namespaces` + `feat/sandboxes-panel` backend on `DRIVE_API_URL`, configured with `DRIVE_SANDBOX_SERVICE_TOKEN` and `DRIVE_KEY_DERIVATION_MASTER_KEY`).
4. **Database migrations & plan seed** (run once per release):
   ```bash
   pnpm db:migrate && pnpm db:seed
   ```
5. **Hearth services** (production manifests in [`infra/deploy/`](../../infra/deploy/)):
   - `api` (`:3001`) — wait for `GET /readyz` → `200`
   - `web` (`:3000`) — built with **`env -u NODE_ENV pnpm build`** (see build caveat below)
   - `sync-worker` (ops `:3004`)
   - `ssh-gateway` (`:2222`, ops `:3005`)
   - `port-proxy` (`:3003`, ops `:3006`)
6. **Reverse proxy** (`infra/deploy/caddy/Caddyfile`) serving `{$HEARTH_DOMAIN}` and `*.{$PREVIEW_DOMAIN}`.

> **Build Caveat (Next.js 15):** Sourcing `.env` typically exports `NODE_ENV=development`, which breaks Next.js 15's `/404` static prerender. Always build with:
> ```bash
> env -u NODE_ENV pnpm build
> ```

> **Standalone Entrypoint Note:** `apps/ssh-gateway`, `apps/port-proxy`, and `apps/sync-worker` export tested server/worker/ops factories (`createSshGatewayServer`, `createPortProxyServer`, `createHomeSyncWorker`, `create*OpsServer`). Production systemd units reference operator bootstrap scripts (`dist/main.js`) that wire those factories to your deployment's config and secret loader.

## 2. Environment Checklist

Copy [`.env.example`](../../.env.example) to `/etc/hearth/hearth.env` (`chmod 0600`) and populate:

- **Secrets** (generate each independently via `openssl rand -hex 32`): `SESSION_SECRET`, `RUNNER_SHARED_SECRET`, `STRATA_CONTRACT_TOKEN`, `STRATA_HOOK_SECRET`, `DRIVE_SERVICE_TOKEN`, `METRICS_TOKEN`, `POSTGRES_PASSWORD`, `REDIS_PASSWORD`.
- **Integration URLs:** `STRATA_BASE_URL` or `STRATA_SOCKET_PATH` (+ `STRATA_TOKEN_FILE`), `DRIVE_API_URL`, `API_PUBLIC_URL`, `WEB_ORIGIN`, `PREVIEW_DOMAIN`, `HEARTH_DOMAIN`.
- **Governance:** `ADMIN_USER_IDS` (comma-separated user IDs allowed to resolve `suspended` abuse incidents), `HEARTH_MUTATION_RATE_LIMIT_MAX` (default `60`), `HEARTH_MUTATION_RATE_LIMIT_WINDOW_MS` (default `60000`).
- **Drive Frontend:** set `VITE_HEARTH_API_URL` at Drive build time to point Drive's `/sandboxes` panel at Hearth's API origin.
- **Keep `.npmrc` pinned:** `registry=https://registry.npmmirror.com` when building in environments without `registry.npmjs.org` access.

## 3. Health, Readiness & Metrics

All Hearth services expose consistent ops endpoints:

| Service | Liveness | Readiness | Metrics (`text/plain; version=0.0.4`) |
|---|---|---|---|
| `api` | `GET :3001/healthz` (`/api/v1/health`) | `GET :3001/readyz` (`/api/v1/ready`) | `GET :3001/metrics` |
| `sync-worker` | `GET :3004/healthz` | `GET :3004/readyz` | `GET :3004/metrics` |
| `ssh-gateway` | `GET :3005/healthz` | `GET :3005/readyz` | `GET :3005/metrics` |
| `port-proxy` | `GET :3006/healthz` | `GET :3006/readyz` | `GET :3006/metrics` |

Key Prometheus series:
- `hearth_http_requests_total{service,method,status}`
- `hearth_sandbox_wake_total{outcome}` and `hearth_sandbox_wake_duration_seconds`
- `hearth_sync_operations_total{op,outcome}`
- `hearth_ssh_auth_total{outcome}`
- `hearth_proxy_requests_total{visibility,status}`

Set `METRICS_TOKEN` to require `Authorization: Bearer <token>` on `/metrics`. The provided Caddyfile also returns `403` for `/metrics`, `/internal/*`, `/v1/blobs*`, and `/v1/keys:derive` on the public edge.

## 4. Incident Playbooks

### Quota `100%` Soft-Block (`blocked_100`)
- **Behavior:** New writes, checkpoints, clones, and sandbox creation return `507 quota_exceeded`. Existing data is **never** auto-deleted (Rule R6).
- **Action:** Direct the user to delete unneeded checkpoints/files/sandboxes or upgrade plan (`Start` → `Plus` → `Pro` → `Max`). Re-check `GET /api/v1/usage`; state clears automatically once usage drops below `100%`.

### Abuse Auto-Suspend (`abuse.sandbox.suspended`)
- **Behavior:** Strikes 1–2 emit warnings (`status: warned`, Redis `user:<id>:abuse`). Strike ≥3 in 24h or a severe signal (`crypto_mining`, `ddos`, `botnet`, `malware`, `sandbox_escape`, `fork_bomb_persistent`) stops/pauses the sandbox and marks the incident `suspended`.
- **Resolution:** Regular users receive `403 ADMIN_REVIEW_REQUIRED` when attempting to self-resolve `suspended` incidents. An operator whose user ID is listed in `ADMIN_USER_IDS` reviews `AuditEvent` + evidence, then calls `POST /api/v1/abuse/incidents/:id/resolve`.

### `post_stop` Hook / Home Flush Failure (`503`)
- **Behavior:** `POST /internal/strata/hooks` returns `503 hook_handler_failed` and **does not** record `delivery_id` so Strata refuses eviction and retries safely.
- **Triage:** Check `sync-worker` logs (`[REDACTED]`) for Drive `507 quota_exceeded`, `409 version_conflict`, or upstream `5xx`. Fix Drive availability/quota and allow Strata's retry to commit cleanly.

### Host Capacity Exceeded (`409 capacity_exceeded`)
- **Behavior:** Strata reports host RAM/CPU exhaustion with the requesting user's own stop candidates.
- **Action:** Users stop an idle sandbox via the Capacity Exceeded modal (`Stop & Retry`). Operators monitor `hearth_sandbox_wake_total{outcome="error"}` and scale Strata host nodes.

### Redis Replay Guard Fallback
- **Symptom:** Warning log `hook replay guard falling back to in-memory store`.
- **Impact:** Single replica remains protected; cross-replica replay protection is degraded until Redis recovers. Restore Redis immediately and verify `GET /readyz` reports `"redis": "ok"`.
