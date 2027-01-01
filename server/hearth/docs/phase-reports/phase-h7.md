# Phase H7 Report — Admin RBAC, Telemetry, Fleet Control & Monitoring UI (`H058`–`H063`)

**Branch:** `phase/h7-admin` (from `main` `53dcd1f` / `v0.1.0`)
**Status:** Complete & Verified — ready for human review (not merged, pushed, or tagged).

## Plan IDs & Commits

| ID | Commit | Summary |
|---|---|---|
| **H058** | `9a70291` | `feat(admin): add OWNER/ADMIN RBAC guard, bootstrap config and audited admin plugin` (`UserRole` enum, migration `20261227070500_user_roles`, `HEARTH_OWNER_EMAIL` seed bootstrap, `requireAdmin`/`requireOwner` guards + audit logging on denial) |
| **H059** | `d4aa7ec` | `feat(admin): add host resource telemetry and service health/metrics aggregator` (zero-dependency `/proc/stat` CPU delta, `/proc/meminfo`, loadavg, `fs.statfs`, Postgres `pg_database_size`, redacted numeric Redis `INFO`, bounded `1500ms` internal service probes) |
| **H060** | `41e64b0` | `feat(admin): add fleet monitor, top consumers, abuse overview and safe control endpoints` (`overview`, paginated/filterable/metric-sortable `sandboxes`, audited `force-stop`/`force-evict` requiring non-empty reason with redaction, sanitized `audit-logs`) |
| **H061** | `3bb85a1` | `security(admin): harden admin endpoints with rate limiting, IP allowlist support, Caddy rules and security tests` (`ADMIN_ALLOWED_CIDRS` IPv4/IPv6 CIDR matching, `ADMIN_TRUST_PROXY_HEADERS` opt-in, strict `20/min` mutation rate limit, unconditional `Cache-Control: no-store` on `/api/v1/admin/*`, Caddy snippet) |
| **H062** | `fa847e6` | `feat(web): add Admin Monitoring Dashboard (/admin) for host telemetry, service health, fleet control and audit logs` (`role` on `/api/v1/auth/me`, role-gated `SandboxShell` link, typed `admin-api.ts`, modular `/admin` console with zero `dangerouslySetInnerHTML`) |
| **H063** | *(this commit)* | `test(admin): add Phase H7 admin dashboard E2E tests, vitest timeout hardening and phase-h7.md report` |

## Security Guarantees

- **Fail-closed RBAC:** Every `/api/v1/admin/*` route requires an authenticated session (`401`) and `ADMIN`/`OWNER` role (or legacy `ADMIN_USER_IDS` fallback on `requireAdmin` only), returning constant-shape `403 ADMIN_REQUIRED`/`OWNER_REQUIRED` with `admin.access.denied` audit events on denial.
- **CSRF & Rate Limiting:** All cookie-authenticated admin mutations require valid double-submit HMAC CSRF tokens (`403 CSRF_INVALID`) and enforce a dedicated stricter mutation limiter (`ADMIN_MUTATION_RATE_LIMIT_MAX=20` per `60s` window).
- **IP Allowlist & Proxy Safety:** Optional `ADMIN_ALLOWED_CIDRS` restricts admin access to exact IPv4/IPv6 addresses or CIDRs (handling IPv4-mapped IPv6 `::ffff:x.x.x.x`). `X-Forwarded-For` / `X-Real-IP` headers are ignored unless `ADMIN_TRUST_PROXY_HEADERS=true`.
- **Non-Cacheable Responses:** An `onSend` hook enforces `Cache-Control: no-store` and `Pragma: no-cache` on every `/api/v1/admin/*` response, including `401`, `403`, and `429` error responses.
- **Secret Redaction & XSS Safety:** Redis `INFO` returns only allowlisted numeric fields; Prometheus scrape extracts only allowlisted numeric counters; force-action `reason` and all `AuditEvent` metadata pass through `redaction.ts`; all `/admin` React components contain zero `dangerouslySetInnerHTML`.
- **Boundary Integrity:** `apps/runner` diff vs `main` is `0` bytes. Zero `dockerode` or Docker socket dependencies in `apps/api`. `.npmrc` remains pinned to `registry.npmmirror.com`.

## Operator Setup

1. **Bootstrap Platform Owner (no hardcoded passwords):**
   ```bash
   HEARTH_OWNER_EMAIL=owner@example.com pnpm --filter @ide/database seed
   ```
   Existing users matching that email are promoted to `OWNER`; new accounts are created with `!locked` password hash so the password must be set via normal auth registration/reset flow.
2. **Optional Admin IP Allowlist (`apps/api` env):**
   ```bash
   ADMIN_ALLOWED_CIDRS=10.0.0.0/8,192.168.0.0/16,127.0.0.1/32
   ADMIN_TRUST_PROXY_HEADERS=true   # Enable ONLY behind a trusted reverse proxy
   ADMIN_MUTATION_RATE_LIMIT_MAX=20
   ADMIN_MUTATION_RATE_LIMIT_WINDOW_MS=60000
   ```
3. **Optional Service & Storage Probes (`apps/api` env):**
   ```bash
   SYNC_WORKER_OPS_URL=http://127.0.0.1:3004
   SSH_GATEWAY_OPS_URL=http://127.0.0.1:3005
   PORT_PROXY_OPS_URL=http://127.0.0.1:3006
   TELEMETRY_STORAGE_PATHS=/var/lib/strata,/var/lib/drive
   ```
4. **Edge IP Restriction (`infra/deploy/caddy/Caddyfile`):**
   Uncomment the `@admin_blocked` matcher block for `/admin*` and `/api/v1/admin/*` and replace the example CIDRs with your operator VPN or bastion subnets.

## Verification Results (Session H16)

1. **`env -u NODE_ENV pnpm build`** → exit `0` (all 11/12 workspace projects incl. Next.js 15 production build with `/admin`)
2. **`pnpm typecheck`** → exit `0` (all 11/12 workspace projects)
3. **`pnpm lint`** → exit `0` (all 11/12 workspace projects)
4. **`set -a && source .env && set +a && pnpm test`** (no manual CLI timeout flags; live PostgreSQL 16 + Redis 7) → exit `0`, **287/287 passed (62/62 files, 0 flakes)**:
   - `apps/api`: 132/132 (33 files, `8.18s`)
   - `apps/sync-worker`: 60/60 (9 files)
   - `packages/contracts`: 34/34 (4 files)
   - `packages/sandbox`: 16/16 (2 files)
   - `apps/runner`: 15/15 (2 files)
   - `apps/port-proxy`: 12/12 (5 files)
   - `apps/ssh-gateway`: 11/11 (4 files)
   - `packages/database`: 3/3 (1 file)
   - `packages/strata-client`: 3/3 (1 file)
   - `packages/editor`: 1/1 (1 file)
5. **Playwright E2E (`tests/e2e/admin.spec.ts` + `tests/e2e/hearth.spec.ts`, headless `/usr/bin/chromium` against Next.js 15 `next start`):** → exit `0`, **3 passed (`3.7s`)**
   - Non-admin `403` graceful access gate & hidden `Admin` nav link (`815ms`)
   - Admin telemetry, service health, fleet sort/filter, Force Stop reason modal + CSRF dispatch, redacted audit log (`862ms`)
   - Full Hearth user journey (`3.1s`)
6. **`rg -n 'dangerouslySetInnerHTML' apps/web/src/app/admin apps/web/src/components/admin`** → `NONE`
7. **`git diff main..HEAD -- apps/runner | wc -c`** → `0`
