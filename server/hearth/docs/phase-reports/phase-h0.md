# Phase H0 Report — Foundation & Strata Client Wiring

- **Branch:** `phase/h0-foundation` (branched from `main` at `45eb5fe`)
- **Plan IDs:** `H001`–`H007`
- **Date:** 2026-12-25
- **Status:** Complete (ready for live Postgres `db:migrate`/`db:seed` check + merge approval into `main`)

## 1. What Shipped

| Plan ID | Commit | Summary |
|---|---|---|
| **H001** | `22518fa` | Bootstrapped `.agent/memory/*` (`MEMORY.md`, `PROGRESS.md`, `DECISIONS.md`, `BLOCKERS.md`, `CONTEXT.md`, session log) and added root `AGENTS.hearth.md` referenced from `AGENTS.md`. |
| **H002** | `c3634eb` | Preserved `.npmrc` (`registry.npmmirror.com`) and scaffolded `@hearth/strata-client`, `@hearth/ssh-gateway`, `@hearth/port-proxy`, `@hearth/sync-worker`; documented Strata/Drive/channel vars in `.env.example`. |
| **H003** | `dc6badc` | Extended `packages/database/prisma/schema.prisma` with `Plan`, `UserEntitlement`, `SandboxRecord`, `SshPublicKey`, `PortRoute`, `HomeSyncState`, `QuotaAlert`, `AbuseIncident` + offline SQL migration `20261225092000_hearth_models/migration.sql` (204 lines, incl. partial unique index on active `(owner_id, name)`). |
| **H004** | `d98de3b` | Updated idempotent `packages/database/prisma/seed.ts` for `start`/`plus`/`pro`/`max` plans + default demo entitlement; added pure `packages/contracts/src/plans.ts` evaluator with 18 Vitest unit tests. |
| Closeout | `32275fd` | Recorded Session H1 exact SHAs and verification outputs in `.agent/memory/*`. |
| **H005** | `c2e5a67` | Resolved `B003` (`**/next-env.d.ts` ignored in `eslint.config.mjs`); enhanced `@hearth/strata-client` with `Last-Event-ID`, `Retry-After`, CRLF SSE parsing, and abort-safe cancellation; added `HearthStrataClient`, Unix socket fetch adapter, redacted Pino logging, typed error mapping, `checkStrataHealth`, non-blocking `/api/v1/ready` integration, and resumable `StrataEventConsumer`. |
| **H006** | `1fb8384` | Built in-process Fake-Strata OpenAPI v1.0.0 contract harness (`apps/api/src/services/strata-contract.test.ts`): verified bearer auth `401`, full lifecycle round-trip, `409 capacity_exceeded` candidates + `429 retryAfter`, real TCP SSE drop → `Last-Event-ID` reconnect without duplicate dispatch, and real Unix domain socket transport. |
| **H007** | *(this commit)* | Updated `docs/architecture.md` with Hearth system diagram, Strata/Drive boundaries, plans/quota ladder, security boundaries, and wrote this Phase H0 report. |

## 2. Phase H0 Acceptance Checklist (`AGENTS.hearth.md` §8)

- [x] Hearth monorepo builds cleanly (`pnpm build`: 11/11 workspace projects).
- [x] `pnpm typecheck` passes across all 11 workspace projects.
- [x] `pnpm lint` passes across all 11 workspace projects (`B003` resolved in `H005`).
- [x] WIDE `apps/runner` completely untouched (`git diff main..HEAD -- apps/runner` is empty).
- [x] `apps/api/package.json` has zero `dockerode` dependency.
- [x] `.npmrc` remains pinned to `registry=https://registry.npmmirror.com`.
- [x] Prisma schema valid, client generated, offline migration SQL generated (`prisma migrate diff`).
- [~] Live `prisma migrate deploy` and idempotent `pnpm db:seed` (twice): **pending host Docker/Postgres (`B001`)**.
- [x] Hearth Strata client verified against OpenAPI v1.0.0 contract harness (TCP + Unix socket + SSE `Last-Event-ID` resume). No live `/run/strata` socket was available on host for a live `stratad` smoke.

## 3. Open Blockers & Follow-Up Notes

- **`B001` (Infra — Open):** Host `docker` CLI points to missing `unix:///run/kiri/docker.sock`; rootless Podman `5.8.10` socket is inactive with no `postgres:16-alpine` or `redis:7-alpine` cached; no host `postgres`/`redis-server`. Once Docker/Postgres/Redis are running, execute `pnpm db:migrate`, `pnpm db:seed` (twice), and full `pnpm test` (`apps/api` + `apps/runner` integration suites).
- **`B002` (Repo hygiene — Open):** Pre-existing untracked `docs/program/AGENTS.hearth.md` (`0600`) carries an older commit numbering scheme; left untouched.
- **`B003` (Lint — Resolved in `H005`):** Added `**/next-env.d.ts` to `eslint.config.mjs` ignores.
- **Max plan burst confirmation:** `packages/contracts/src/plans.ts` and `seed.ts` set `max.cpuBurstMillis = 8000` per explicit `H004` spec; `AGENTS.hearth.md` §4 table shows `4.0 (burst 4.0)`. Confirm preferred production value before launch.

## 4. Exact Next Phase

- After human approval (live Postgres check + merge of `phase/h0-foundation` into `main`), begin **Phase H1 — Drive Sandbox Namespaces** in the `jklqw/Drive` repository on branch `feat/sandbox-namespaces`, starting with **`H008 — feat(drive): add opaque sandbox_blobs namespace and per-owner storage accounting`**.
