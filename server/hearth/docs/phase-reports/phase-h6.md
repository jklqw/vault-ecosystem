# Phase H6 Report — Abuse Policy, Hardening, Operations & Release (`v0.1.0`)

- **Branch:** `phase/h6-release` (branched from `main` at `185c69c`, tag `phase-h5-done`)
- **Plan IDs:** `H050`–`H057`
- **Date:** 2026-12-25
- **Status:** Complete — ready for human review, merge into `main`, and tagging **`v0.1.0`**

## 1. What Shipped

| Plan ID | Commit | Summary |
|---|---|---|
| **H050** | `9f44cf0` | Abuse policy service (`abuse-policy.ts`: strikes 1–2 warn, ≥ 3 in 24h or severe signal auto-suspend via Strata stop/pause, Redis `user:<id>:abuse` alerts + `AuditEvent`), `/api/v1/abuse/incidents` & `/:id/resolve`, wired into `strata-events.ts`. |
| **H051** | `a659375` *(+ `60d582c`)* | Canonical `[REDACTED]` secret redaction across `api`, `sync-worker`, `ssh-gateway`, `port-proxy`, and `AuditEvent.metadataJson`; `quota.threshold.reached` / `quota.soft_block` audit events; multi-replica `RedisDeliveryReplayGuard` (`SET NX EX 600` + in-memory fallback). `60d582c` switched `phase-h2-lifecycle.test.ts` to `randomUUID()` delivery IDs. |
| **H052** | `3b46278` | Dynamic Next.js CSP (`NEXT_PUBLIC_API_URL` `http`/`ws`, `frame-src 'none'`, COOP), strict API Helmet CSP (`default-src 'none'`, `frame-ancestors 'none'`) + `Permissions-Policy`, host-only cookie isolation, preview CORS denial, CSRF tests, per-user sliding-window mutation rate limiter, and `15_000ms` timeout on `phase-h2-lifecycle.test.ts`. |
| **H053** | `ed8c29f` | Zero-dependency Prometheus v0.0.4 registry in `@ide/contracts`; `/healthz`, `/readyz`, and optional-bearer `/metrics` on `api` (keeping `/api/v1/health` & `/api/v1/ready`), `ssh-gateway`, `port-proxy`, and `sync-worker`; HTTP & sandbox wake metric hooks. |
| **H054** | `b80dbfd` | Hardened `infra/deploy/docker-compose.prod.yml` (non-root, `read_only`, `cap_drop: ALL`, zero Docker socket mounts, optional Caddy profile), `infra/deploy/caddy/Caddyfile` (control-plane / wildcard preview split, public `403` on internal/metrics paths), hardened `infra/deploy/systemd/hearth-*.service` templates, and `.env.example` updates. |
| **H055** | `dee869d` | Consolidated `apps/api/src/routes/phase-h6-security.test.ts` verifying 21 cross-tenant `404` checks, privilege-escalation denials (`403`/`401`), live-Redis replay (`409`), tamper/stale-ts (`401`), path traversal & privileged-port rejection (`400`), cookie isolation, preview CORS denial, CSRF (`403`), rate limit (`429`), and secret redaction. |
| **H056** | `0c98235` | Operator documentation: `docs/ops/runbook.md`, `docs/ops/security-architecture.md`, and `docs/ops/backup-restore.md`. |
| **H057** | *(this commit)* | `CHANGELOG.md` (`[0.1.0]`), this report, `README.md` Hearth links, and full `H001`–`H057` completion in `.agent/memory/PROGRESS.md`. |

## 2. Final Verification Results (Live PostgreSQL 16 + Redis 7)

All release gates passed with exit code `0` on `0c98235` prior to this docs-only commit:

- **`env -u NODE_ENV pnpm build`**: exit `0` (all 11 Next.js routes + all workspace packages).
- **`pnpm typecheck`**: exit `0`.
- **`pnpm lint`**: exit `0`.
- **`set -a && source .env && set +a && pnpm test`**: exit `0` — **264/264 tests passed** across **57/57 test files** (0 flakes):
  - `packages/database` `3/3` (1 file)
  - `packages/contracts` `34/34` (4 files)
  - `packages/editor` `1/1` (1 file)
  - `packages/strata-client` `3/3` (1 file)
  - `packages/sandbox` `16/16` (2 files)
  - `apps/runner` `15/15` (2 files)
  - `apps/port-proxy` `12/12` (5 files)
  - `apps/ssh-gateway` `11/11` (4 files)
  - `apps/sync-worker` `60/60` (9 files)
  - `apps/api` `109/109` (28 files)
- **Playwright E2E** (`NODE_PATH=/usr/share/nodejs /usr/bin/playwright test tests/e2e/hearth.spec.ts --reporter=list`, headless `/usr/bin/chromium`, `page.route` API interception against live Next.js 15 prod server): **`1 passed (5.0s)`** (exit `0`).
- **Compose syntax:** `docker compose -f infra/deploy/docker-compose.prod.yml --profile proxy config --quiet` (exit `0`).
- **Invariants:** `git diff main..HEAD -- apps/runner | wc -c` = `0`; zero `dockerode` in `api`/`sync-worker`/`ssh-gateway`/`port-proxy`; zero `docker.sock`/`privileged` in `infra/deploy/`; `.npmrc` pinned to `registry=https://registry.npmmirror.com`.

## 3. Phase H6 Acceptance Checklist (`AGENTS.hearth.md` §8)

- [x] Abuse policy consumes `abuse.suspect`, warns, auto-suspends repeat/severe offenders, and gates `suspended` resolution to admins.
- [x] Security regression suite (`phase-h6-security.test.ts` + package security suites) green with zero flakes.
- [x] Secret redaction (`[REDACTED]`) and multi-replica Redis replay guard verified across services.
- [x] CSP, preview-origin cookie isolation, CSRF, and per-user rate limits verified.
- [x] Prometheus `/metrics`, `/healthz`, and `/readyz` exposed across all 4 Hearth services.
- [x] Production Compose, Caddyfile, systemd templates, runbook, security architecture, backup/restore guide, `CHANGELOG.md`, and `README.md` complete.
- [x] `Hearth v0.1.0` ready for human merge approval and tagging on `main`.

## 4. Known Post-`v0.1.0` Roadmap (`H058`–`H069`)

- **Redis-backed API rate limiter:** Promote `hearth-rate-limit.ts` sliding-window state from process memory to Redis for multi-replica deployments.
- **Drive staged-upload isolation:** Harden `both_modified` conflict handling with staged atomic upload verification in Drive.
- **Zero-Knowledge `SessionKeyProvider`:** Plug WebAuthn PRF / passkey-backed session key leasing into `apps/api/src/services/key-provider.ts` (Rule R7).
- **Standalone service entrypoints & staging soak:** Ship default `dist/main.js` wrappers for `ssh-gateway`, `port-proxy`, and `sync-worker`, run staging soak drills against live `stratad v0.1.0` + Drive, and run live-API Playwright E2E alongside route-intercepted UI E2E.
- **Note:** Always build Next.js 15 with `env -u NODE_ENV pnpm build`. Untracked legacy `docs/program/` (`B002`) remains untouched.
