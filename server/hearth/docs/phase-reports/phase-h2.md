# Phase H2 Report — Contract Server & Sandbox Lifecycle API

- **Branch:** `phase/h2-lifecycle` (branched from `main` at `8931ff0`, tag `phase-h0-done`)
- **Plan IDs:** `H016`–`H025`
- **Date:** 2026-12-25
- **Status:** Complete (ready for review & merge approval into `main`)

## 1. What Shipped

| Plan ID | Commit | Summary |
|---|---|---|
| **H016** | `ae1b232` | Shared constant-time `contract-auth.ts`, Drive env config, and A.1 BlobStore HTTP bridge (`strata-blobs.ts`) preserving `409`/`413`/`507`. |
| **H017** | `9cf3337` | Pluggable `KeyDerivationProvider` interface (R7), `DriveKeyDerivationProvider`, and `POST /v1/keys:derive` with `Cache-Control: no-store`. |
| **H018** | `5937222` | Dedicated security commit: A.3 signed `pre_start`/`post_stop` hook receiver (`strata-hooks.ts`) verifying raw-byte `HMAC-SHA256`, `±300s` timestamp skew, `delivery_id` replay guard, and fail-closed `503`. |
| **H019** | `0ba34bb` | `packages/contracts/src/sandboxes.ts` + authenticated sandbox CRUD API enforcing `maxStored`, `blocked_100` (`507`), `allowAlwaysOn`/auto-stop caps, username parity, and cross-tenant `404`. |
| **H020** | `e85b523` | `restartSandbox` client method + all 7 lifecycle endpoints (`start`, `stop`, `restart`, `pause`, `resume`, `evict`, `hydrate`) enforcing `maxRunning`, `409 capacity_exceeded` candidates, and `409 hydrate_required`. |
| Closeout | `7d50986` | Recorded Session H5 SHAs and 155/155 live Postgres/Redis test run. |
| **H021** | `aaecfb7` | Single-flight wake-on-use orchestrator (`wake-orchestrator.ts`, Redis Lua lock) + `POST /api/v1/sandboxes/:id/wake`. |
| **H022** | `c84be47` | Checkpoint create, list, restore, clone, diff, and delete APIs (`checkpoints.ts`) + `@hearth/strata-client` extensions. |
| **H023** | `a816434` | Unified Drive + Strata usage aggregator (`usage-aggregator.ts`, excluding `sharedBaseBytes`) + `/api/v1/usage`, `/stats`, `/usage`, `/oom`. |
| **H024** | `a6565a8` | Zero-data-loss quota ladder reconciler (`quota-ladder.ts`, deduped `QuotaAlert`, Redis pub/sub), `/api/v1/quota/alerts` + `/ack`, and `onClose` SSE shutdown hook. |
| **H025** | *(this commit)* | End-to-end Phase H2 integration suite (`phase-h2-lifecycle.test.ts`) against live Postgres 16 + Redis 7 + Fake-Strata/Fake-Drive servers + this report. |

## 2. Phase H2 Acceptance Checklist (`AGENTS.hearth.md` §8)

- [x] Plans (`Start`/`Plus`/`Pro`/`Max`) and `maxStored`/`maxRunning`/`allowAlwaysOn` enforced cleanly.
- [x] Zero-data-loss quota ladder (`80% warn → 95% notify → 100% soft-block`) persists alerts, blocks new writes/creates/checkpoints with `507`, and never auto-deletes user data.
- [x] Single-flight wake-on-use verified with 5 concurrent callers on **live Redis** → exactly 1 `hydrate` + 1 `start`.
- [x] Contract A.1 (Blobs), A.2 (Keys), and A.3 (Signed Hooks `pre_start`/`post_stop`) verified end-to-end on the running Fastify app.
- [x] `apps/runner` untouched (`git diff main..HEAD -- apps/runner` is empty).
- [x] `apps/api/package.json` has zero `dockerode` dependency.
- [x] `.npmrc` remains pinned to `registry=https://registry.npmmirror.com`.
- [x] Full `pnpm build`, `pnpm typecheck`, `pnpm lint`, and `pnpm test` pass on live PostgreSQL 16 & Redis 7.

## 3. Open Notes & Next Phase

- `InMemoryReplayGuard` in `strata-hooks.ts` is single-instance; swap in a Redis-backed `DeliveryReplayGuard` before multi-replica production rollout.
- Untracked legacy `docs/program/` (`B002`) remains untouched.
- **Exact next phase:** After human review & merge of `phase/h2-lifecycle` into `main`, begin **Phase H3 — Two-Way Home Sync (`apps/sync-worker`)** on branch `phase/h3-sync`, starting with **`H026 — feat(sync): scaffold apps/sync-worker with per-sandbox lock and state tracking`**.
