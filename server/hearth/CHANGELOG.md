# Changelog

All notable changes to **Hearth** are documented in this file.
Format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and [Semantic Versioning](https://semver.org/).

## [0.1.0] — 2026-12-25 *(ready for release tagging after merge to `main`)*

Initial release of **Hearth**, the user-facing cloud sandbox platform built as a fork of `WIDE` on top of **Strata v0.1.0** (OpenAPI v1.0.0 + Contract 1.0) and **Drive** (`phase-h1-done` + `phase-h5-drive-done`).

### Added

- **Phase H0 — Foundation & Strata Client (`H001`–`H007`, tag `phase-h0-done`):**
  - Hearth monorepo layout adding `packages/strata-client`, `apps/ssh-gateway`, `apps/port-proxy`, and `apps/sync-worker` while keeping `apps/runner` untouched.
  - Prisma schema extensions (`Plan`, `UserEntitlement`, `SandboxRecord`, `SshPublicKey`, `PortRoute`, `HomeSyncState`, `QuotaAlert`, `AbuseIncident`).
  - Seeded plans (`Start`, `Plus`, `Pro`, `Max`) with pure entitlement evaluator (all toolchains unlocked on every plan).
  - Typed `HearthStrataClient`, `/readyz` Strata probe, resumable `Last-Event-ID` SSE consumer, and fake-Strata contract harness.
- **Phase H1 — Drive Sandbox Namespaces (`H008`–`H015`, Drive tag `phase-h1-done`):**
  - Opaque `sandbox_blobs` namespace with per-owner accounting, ≤ 16 MiB cap, `409` size conflict, `507` quota enforcement, and constant-time service auth (zero cross-owner dedupe).
  - `sandbox_home` folder kind with `409 locked_by_sandbox` guard, separate source-code/dotfile policy (preserving Drive's 7 existing document security controls), atomic `base_version` Home Sync API, and HKDF-SHA256 `POST /v1/keys:derive` endpoint.
- **Phase H2 — Contract Server & Lifecycle API (`H016`–`H025`, tag `phase-h2-done`):**
  - Contract A.1 BlobStore bridge (`/v1/blobs*`), A.2 KeyProvider bridge (`POST /v1/keys:derive` behind `KeyDerivationProvider` with `Cache-Control: no-store`), and A.3 signed hook receiver (`POST /internal/strata/hooks`).
  - Sandbox CRUD, lifecycle actions (`start`, `stop`, `restart`, `pause`, `resume`, `evict`, `hydrate`), Redis single-flight wake-on-use orchestrator, checkpoints/clone/diff/restore APIs, unified usage aggregator (excluding informational `shared_base`), and zero-data-loss `80/95/100%` quota ladder.
- **Phase H3 — Two-Way Home Sync (`H026`–`H032`, tag `phase-h3-done`):**
  - `apps/sync-worker` with Redis per-sandbox mutex, `pre_start` hydration, durable `post_stop` flush (non-2xx on failure so Strata never evicts unsaved data), live SSE + change-feed sync with `resync_required` recovery, conflict-copy preservation, and symlink/path-jail/size-quota security guards.
- **Phase H4 — Access Channels (`H033`–`H040`, tag `phase-h4-done`):**
  - Wake-on-use WebSocket terminal proxy using single-use 30-second Redis tickets.
  - SSH public key management API (`ssh-ed25519` and `ssh-rsa` ≥ 2048-bit) and pubkey-only `apps/ssh-gateway` (no `sshd` inside sandboxes; password, forwarding, agent, X11, SFTP, and exec bypass hard-disabled; brute-force rate limit).
  - Private-by-default port discovery & route management API and `apps/port-proxy` with strict `Host` validation, cookie isolation, SSRF guards, and per-route rate limits.
- **Phase H5 — Web UI, IDE Integration & Drive Sandboxes Panel (`H041`–`H049`, tags `phase-h5-done` & Drive `phase-h5-drive-done`):**
  - Industrial anti-AI-slop UI: `/sandboxes` dashboard, `/sandboxes/[sandboxId]` detail view with SVG CPU/RAM sparklines & storage breakdown, `/sandboxes/[sandboxId]/ide` Monaco workbench wired to Strata Home API (`409` conflict modal + `xterm.js` terminal + escaped Exec/Output panel), Checkpoints/Clone/Diff/Restore panel with typed destructive confirmations, Ports panel, `/settings/ssh-keys`, `QuotaBanner` (`80/95/100%`), and `CapacityExceededModal`.
  - Drive `/sandboxes` live panel and `Managed by Sandbox` lock badges on `sandbox_home` folders.
  - Playwright E2E suite (`tests/e2e/hearth.spec.ts`) covering the full user journey.
- **Phase H6 — Abuse Policy, Hardening, Operations & Release (`H050`–`H057`):**
  - Abuse policy handler (`abuse-policy.ts`, warning on strikes 1–2, auto-suspend on ≥ 3 in 24h or severe signal) and `/api/v1/abuse/incidents` + admin-gated `suspended` resolution.
  - Canonical `[REDACTED]` secret redaction across `api`, `sync-worker`, `ssh-gateway`, `port-proxy`, and `AuditEvent.metadataJson`; `quota.threshold.reached` / `quota.soft_block` audit events; multi-replica `RedisDeliveryReplayGuard` (`SET NX EX 600` + in-memory fallback).
  - Dynamic Next.js CSP (`NEXT_PUBLIC_API_URL` `http`/`ws`, `frame-src 'none'`, COOP), strict API Helmet CSP (`default-src 'none'`), `Permissions-Policy`, host-only cookie isolation, CSRF enforcement, and per-user sliding-window mutation rate limiter.
  - Zero-dependency Prometheus v0.0.4 metrics registry (`@ide/contracts`), `/healthz`, `/readyz`, and optional-bearer `/metrics` across all 4 Hearth services, plus wake duration/outcome metric hooks.
  - Hardened production manifests (`infra/deploy/docker-compose.prod.yml`, `infra/deploy/caddy/Caddyfile`, `infra/deploy/systemd/hearth-*.service`), final consolidated security test suite (`phase-h6-security.test.ts`), and operator documentation (`docs/ops/`).

### Verification Summary (`v0.1.0`)

- `env -u NODE_ENV pnpm build`: exit `0` (all 11 Next.js routes + all packages).
- `pnpm typecheck`: exit `0`.
- `pnpm lint`: exit `0`.
- `pnpm test` (live PostgreSQL 16 + Redis 7): **264/264 passed** across **57/57 test files** (0 flakes).
- Playwright E2E (`tests/e2e/hearth.spec.ts`, headless `/usr/bin/chromium`, `page.route` API interception): **1 passed (5.0s)**.
- `apps/runner` diff vs `main`: `0` bytes; zero `dockerode` in `api`, `sync-worker`, `ssh-gateway`, or `port-proxy`.
