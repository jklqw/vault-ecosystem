# Phase H3 Report — Two-Way Home Sync (`apps/sync-worker`)

- **Branch:** `phase/h3-sync` (branched from `main` at `13c487c`, tag `phase-h2-done`)
- **Plan IDs:** `H026`–`H032`
- **Date:** 2026-12-25
- **Status:** Complete (ready for review & merge approval into `main`)

## 1. What Shipped

| Plan ID | Commit | Summary |
|---|---|---|
| **H026** | `d22a2b9` | Wired `@hearth/sync-worker` deps (zero downloads), added `RedisSandboxSyncLock` (Lua token-checked mutex) / `InMemorySandboxSyncLock`, `PrismaSyncStateRepository` / `InMemorySyncStateRepository`, `HttpDriveSyncClient`, and `HttpStrataHomeClient`. |
| **H027** | `e626147` | Implemented `hydrateSandboxHome` (`pre_start` Drive `sandbox_home` → Strata Home API) with delta collapsing, empty-sandbox handling, and safe error/lock cleanup. |
| **H028** | `013c241` | Implemented `flushSandboxHome` (`post_stop` Strata Home API → Drive `sandbox_home`) with atomic `base_version` commit, no-op fast path, fail-loudly durability on `409`/`507`/`5xx`, and `createHomeSyncHookHandler` helper in `apps/api/src/routes/strata-hooks.ts`. |
| **H029** | `67ae054` | Implemented `LiveHomeSyncer` watching Strata `/home/events` SSE (debounced push + `resync_required` full reconcile) and Drive change feed (periodic pull) with clean `AbortController` shutdown. |
| Closeout | `0c84826` | Recorded Session H7 SHAs and `178/178` live Postgres/Redis test run. |
| **H030** | `1e3a939` | Added `conflict.ts` (`formatConflictCopyPath` + `resolveSyncConflict` for `both_modified` and `modify_vs_delete`, zero silent overwrite), fixed `flush.ts` to diff against baseline versions `<= baseVersion`, and integrated into `flushSandboxHome` and `LiveHomeSyncer`. |
| **H031** | `ba617f2` | Dedicated security commit: added `security.ts` (`assertSafeSyncPath`, `isSymlinkEntry` by type & POSIX mode bit, file-size/file-count/total-byte caps) enforced across `clients.ts`, `hydrate.ts`, `flush.ts`, `conflict.ts`, and `live-sync.ts` before any mutation. |
| **H032** | *(this commit)* | End-to-end Phase H3 integration suite (`phase-h3-sync.test.ts`) using real Redis 7 `RedisSandboxSyncLock` + in-process HTTP/SSE fake Drive & fake Strata servers, plus this report. |

## 2. Phase H3 Acceptance Checklist (`AGENTS.hearth.md` §8)

- [x] `pre_start` hydration streams changed files and deletions from Drive `sandbox_home` into Strata Home API and handles new empty sandboxes cleanly.
- [x] `post_stop` flush uses atomic `base_version` commit and throws on `409 version_conflict`, `507 quota_exceeded`, and `503` so Strata never evicts unsaved Home data.
- [x] Live incremental sync debounces Strata SSE bursts, pulls Drive-side updates, and handles `resync_required` overflow via full reconcile.
- [x] Concurrent edits (`both_modified` and `modify_vs_delete`) preserve both versions via deterministic conflict copies (never silent overwrite).
- [x] Security boundary blocks path traversal (including URL/double-encoded, absolute, backslash, Windows drive, null/control chars, depth > 32, len > 1024), never follows or uploads symlinks (explicit `type` or POSIX mode bit), and enforces file-size/count/total-byte caps before mutation.
- [x] `apps/runner` untouched (`git diff main..HEAD -- apps/runner` is empty).
- [x] `apps/api/package.json` and `apps/sync-worker/package.json` have zero `dockerode` dependency.
- [x] `.npmrc` remains pinned to `registry=https://registry.npmmirror.com`.
- [x] Full `pnpm build`, `pnpm typecheck`, `pnpm lint`, and `pnpm test` pass on live PostgreSQL 16 & Redis 7.

## 3. Open Notes & Next Phase

- **Drive staging contract note:** For `both_modified` conflict resolution (`resolveSyncConflict`), `drive.downloadFile(path)` must return the last *committed* Drive bytes even after `flushSandboxHome` calls `drive.uploadFile(path)` ahead of a `409` commit. Ensure Drive's production `/sync/files/{path}` endpoint stages uncommitted uploads separately from committed files when wiring real Drive staging.
- Untracked legacy `docs/program/` (`B002`) remains untouched.
- **Exact next phase:** After human review & merge of `phase/h3-sync` into `main`, begin **Phase H4 — Access Channels: Terminal, SSH Gateway & Port Proxy** on branch `phase/h4-access`, starting with **`H033 — feat(terminal): add wake-on-use WebSocket terminal proxy to Strata PTY`**.
