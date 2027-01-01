# AGENTS.md — **Hearth** (User-Facing Sandbox Platform)

> **Source of truth:** [`AGENTS.hearth.md`](./AGENTS.hearth.md) (mirrored below for automatic agent rule loading).
> **Inherited WIDE core rules:** Keep `apps/runner` untouched for ephemeral single-file "Run" jobs; `apps/api` must never depend on `dockerode` or the Docker socket; security changes get dedicated commits; keep `.npmrc` pinned to `registry.npmmirror.com`; no secrets; honest verification; keep `.agent/memory/` (and historical `.agent/MEMORY.md`/`.agent/WORKLOG.md`) current.
>
> **Audience:** an autonomous coding agent.
> **Repositories:**
> 1. **`hearth`** — fork of `jklqw/WIDE` (pnpm monorepo: Next.js 15, Fastify, Prisma/PostgreSQL 16, Redis 7, BullMQ). Existing `apps/runner` stays **untouched** for ephemeral "Run" jobs.
> 2. **`jklqw/Drive`** — targeted changes on branch `feat/sandbox-namespaces` (sandbox blobs, `sandbox_home` folder kind, Home Sync API, live Sandboxes panel).
> 3. **`strata`** — consumed strictly as an external engine (`v0.1.0`) via its frozen OpenAPI v1.0.0 (`@strata/client`) and `docs/hearth-contract.md` (Contract 1.0). **Do not modify Strata internals here.**
>
> **Mission:** Build **Hearth**, the user-facing cloud sandbox platform on top of **Strata** and **Drive**, giving every user persistent Ubuntu machines with plans/quotas, two-way Drive Home Sync, web terminal (wake-on-use), pubkey-only SSH gateway, private-by-default port proxy, and a VS Code-class web IDE.

---

## 1. Non-Negotiable Operating Rules

- **R1 Small verified commits.** One Plan ID (`H001`–`H069`) per commit with footer `Plan-Commit: Hxxx` and `Verified:` line with real commands/outputs. Update `.agent/memory/PROGRESS.md` in the same commit.
- **R2 Dedicated security commits.** Never fold security controls into feature commits; keep auth, key derivation, hook verification, SSH gateway, and port proxy controls auditable.
- **R3 Preserve WIDE's existing runner.** `apps/runner` continues handling ephemeral single-file "Run" jobs. Persistent Ubuntu sandboxes go exclusively through `Strata` (`@strata/client`). `apps/api` MUST NEVER touch the Docker socket or host filesystem directly.
- **R4 Strict Strata boundary.** Strata knows only `owner_id`, numeric limits, `BlobStore`, `KeyProvider`, and signed hooks. Hearth owns users, plans, entitlements, quota policy, abuse policy, Drive integration, UI, SSH gateway, and HTTP port routing.
- **R5 Drive document-control integrity.** Adding `sandbox_home` to Drive MUST NOT weaken Drive's 7 existing document security controls for normal Drive folders.
- **R6 Zero-data-loss quota policy.** Quota ladder is strictly: **80% warning → 95% notification → 100% soft-block**. Never auto-delete user data.
- **R7 Zero-Knowledge forward compatibility.** Keep `KeyProvider` and `Auth` behind clean interfaces so the future unified **Zero-Knowledge + Passkey (WebAuthn PRF) + Account Index** core (for Drive, Hearth, SyncBoard, Memoir, Vault) can plug in without rewriting sandbox orchestration.
- **R8 No secrets & honest verification.** Never commit `.env`, keys, tokens, or local data. Never claim a test passed unless executed in the current session. Never weaken tests (`skip`, deleted assertions).
- **R9 Branching.** One branch per phase: `phase/h0-foundation` … `phase/h6-release` (and `feat/sandbox-namespaces` in `Drive`). Never merge, push, or tag without human approval.
- **R10 Anti-AI-slop UI.** Follow `WIDE`'s industrial developer aesthetic (neutral slate/obsidian dark + light parity, `lucide-react` 16px icons, no neon gradients, no emojis in chrome, no fake buttons).

---

## 2. Environment Notes (Verified Host Facts)

- **npm registry:** `registry.npmjs.org` is unreachable on this machine; **keep `.npmrc` pinned to `registry.npmmirror.com`**.
- **Toolchain:** Node v22, pnpm 10, Docker 29 + Compose v5, PostgreSQL 16, Redis 7.
- **Testing note:** Vitest `toEqual` on multi-MB buffers is slow; use `Buffer.compare`.
- **Strata Engine:** Local `stratad` (`v0.1.0`) reachable via Unix socket or mTLS TCP; `@strata/client` vendored/linked from `strata/clients/ts`.

---

## 3. Architecture & Data Flow

```text
                        ┌────────────────────────────────────┐
                        │  User (Browser / SSH / HTTPS App)  │
                        └───────┬──────────┬──────────┬──────┘
                                │          │          │
                      HTTPS/WS  │     SSH  │    HTTPS │ (Port Proxy)
                                ▼          ▼          ▼
 ┌───────────────────────────────────────────────────────────────────────────┐
 │ Hearth (Fork of WIDE — pnpm monorepo)                                     │
 │  apps/web          Next.js 15 IDE + Sandbox Dashboard + Terminal + Usage  │
 │  apps/api          Fastify: Auth, Plans, Entitlements, Strata Bridge,     │
 │                    Contract Server (A.1 Blobs, A.2 Keys, A.3 Hooks)       │
 │  apps/ssh-gateway  Pubkey-only SSH server → Strata PTY (no sshd in sbx)   │
 │  apps/port-proxy   Private-by-default HTTP/WS proxy → Strata TCP tunnel   │
 │  apps/sync-worker  Two-way Home Sync (Drive <-> Strata Home API)          │
 │  apps/runner       (Existing WIDE ephemeral runner — UNTOUCHED)           │
 └──────────────┬────────────────────────────────────────┬───────────────────┘
                │ OpenAPI v1.0.0 (@strata/client)        │ Drive Internal API
                │ + Contract A.1 / A.2 / A.3             │ (feat/sandbox-namespaces)
                ▼                                        ▼
 ┌──────────────────────────────┐         ┌──────────────────────────────────┐
 │ Strata v0.1.0 (stratad)      │         │ Drive (FastAPI)                  │
 │ Shared Ubuntu base + overlay │         │  - sandbox_blobs (opaque A.1)    │
 │ cgroups v2, netns, Home API  │         │  - sandbox_home/<container_name> │
 │ Encrypted checkpoints        │         │  - Sandboxes live usage panel    │
 └──────────────────────────────┘         └──────────────────────────────────┘
```

---

## 4. Plans, Entitlements & Quota Policy

All developer tools and toolchains (`go`, `node-lts`, `python-3.12`, `jdk-21`, `rust`) are **unlocked on every plan**; only resource quantities differ:

| Plan | Running | Stored | Drive Quota | RAM / sbx | vCPU (Burst) | Auto-Stop (Idle) |
|---|---:|---:|---:|---:|---:|---:|
| **Start** *(default)* | 1 | 3 | 2 GB | 1 GB | 0.5 (burst 1.0) | 30 min |
| **Plus** | 2 | 6 | 10 GB | 2 GB | 1.0 (burst 2.0) | 2 hours |
| **Pro** | 4 | 15 | 50 GB | 4 GB | 2.0 (burst 4.0) | 8 hours |
| **Max** | 10 | 50 | 250 GB | 8 GB | 4.0 (burst 4.0) | Configurable / always-on |

- **Quota ladder:** `80%` UI/event warning → `95%` notification → `100%` soft-block (reject new writes/checkpoints/creates with `507 quota_exceeded`; **never auto-delete user data**).
- **Storage accounting:** `Total Used = Drive files + sandbox_home + system_diff + checkpoints_unique` (`shared_base` is informational only and never billed).

---

## 5. Strata ⇄ Hearth Contract Implementation (Normative v1.0)

Hearth implements the server side of `strata/docs/hearth-contract.md`:

1. **A.1 BlobStore Server (`/v1/blobs*`):** Authenticated via `Authorization: Bearer` (constant-time SHA-256 compare) + `X-Strata-Owner`. Forwards opaque encrypted blobs (≤ 16 MiB) into Drive's `sandbox_blobs` namespace. Strict per-owner isolation (no cross-owner dedupe). Returns `413` (> 16 MiB), `507` (over plan quota), `409` (existing ID with different size).
2. **A.2 KeyProvider Server (`POST /v1/keys:derive`):** Derives 32-byte per-owner key material from Drive's key hierarchy (never logged, zeroized). Designed behind a clean `KeyDerivationProvider` interface for future Zero-Knowledge session key leasing.
3. **A.3 Signed Hooks Receiver (`/internal/strata/hooks`):** Verifies `X-Strata-Signature: sha256=<hmac>` and `X-Strata-Timestamp` (reject skew > 5 min).
   - `pre_start`: triggers `sync-worker` to hydrate `/home/<username>` from Drive `sandbox_home/<container_name>/`.
   - `post_stop`: flushes final Home changes to Drive; returns `2xx` ONLY after Drive commit succeeds (guaranteeing Strata never evicts before Home is durable).

---

## 6. Memory Protocol

Maintain `.agent/memory/` (same protocol as Strata):
- `MEMORY.md` (≤ 80 lines, read first)
- `PROGRESS.md` (checklist `H001`–`H069`, updated in every commit)
- `DECISIONS.md` (ADRs under `docs/adr/`)
- `BLOCKERS.md` / `CONTEXT.md` / `sessions/SESSION_YYYYMMDD_HHMM.md`

---

## 7. Commit Plan (`H001`–`H069` across Phases `H0`–`H6`)

### Phase H0 — Foundation & Strata Client Wiring *(branch `phase/h0-foundation`)*
- **H001 — `chore(memory): bootstrap Hearth agent memory and copy AGENTS.hearth.md`**
- **H002 — `chore(repo): fork WIDE layout, preserve .npmrc mirror and add Hearth workspace packages`** — add `packages/strata-client` (wrapping `@strata/client` v0.1.0), `apps/ssh-gateway`, `apps/port-proxy`, `apps/sync-worker` skeletons.
- **H003 — `feat(db): extend Prisma schema with plans, entitlements, sandboxes, ssh keys and sync state`** — tables: `Plan`, `UserEntitlement`, `SandboxRecord`, `SshPublicKey`, `PortRoute`, `HomeSyncState`, `QuotaAlert`, `AbuseIncident`.
- **H004 — `feat(plans): seed Start, Plus, Pro and Max plans with entitlement evaluator`** — pure limit/quota math + unit tests.
- **H005 — `feat(strata): add typed Strata client wrapper, health probe and SSE event consumer`** — reconnects with `Last-Event-ID`, syncs `sandbox.state_changed`, `sandbox.oom`, `quota.disk_threshold`, `abuse.suspect` into Hearth DB + Redis pub/sub.
- **H006 — `test(contract): verify Hearth Strata client against real stratad or fake-Strata harness`**
- **H007 — `docs(arch): document Hearth architecture and Strata boundary`**

### Phase H1 — Drive Sandbox Namespaces *(Drive repo branch `feat/sandbox-namespaces`)*
- **H008 — `feat(drive): add opaque sandbox_blobs namespace and per-owner storage accounting`** — implements A.1 backend storage (`check`, `head`, `get`, `put`, `delete`, `list`, `usage`), ≤ 16 MiB cap, `409` size-mismatch, `507` quota enforcement, zero cross-owner dedupe.
- **H009 — `security(drive): enforce per-owner isolation and constant-time service auth on sandbox_blobs`**
- **H010 — `feat(drive): add sandbox_home root folder kind with 409 locked_by_sandbox guard`** — locks `<container_name>/` against rename/delete while bound to a sandbox.
- **H011 — `feat(drive): add separate sandbox_home file policy allowing source code and dotfiles`** — accepts code/dotfiles/binaries in `sandbox_home` while preserving all 7 existing document controls on normal Drive folders (negative tests for both!).
- **H012 — `feat(drive): add Home Sync API with atomic base_version commits and change feed`** — cursor-based change feed + optimistic `base_version` conflict detection.
- **H013 — `feat(drive): add KeyProvider derivation endpoint for Hearth A.2 contract`** — derives per-owner key material from Drive key hierarchy, zero logging.
- **H014 — `test(drive): add Drive sandbox_blobs, sandbox_home lock and policy regression tests`**
- **H015 — `docs(drive): document sandbox_blobs and sandbox_home APIs`**

### Phase H2 — Hearth Contract Server & Sandbox Lifecycle API *(branch `phase/h2-lifecycle`)*
- **H016 — `feat(contract): implement A.1 BlobStore HTTP bridge in apps/api backed by Drive`**
- **H017 — `feat(contract): implement A.2 KeyProvider HTTP bridge in apps/api`**
- **H018 — `security(hooks): implement A.3 signed pre_start and post_stop hook receiver with replay guard`** — HMAC-SHA256 + 5-min timestamp skew check + negative tests.
- **H019 — `feat(sandboxes): add sandbox CRUD API enforcing plan entitlements and username parity`** — maps plan limits/idle_policy to Strata spec; rejects over-plan counts with clear UX payload.
- **H020 — `feat(sandboxes): add lifecycle actions (start, stop, restart, pause, resume, evict, hydrate)`** — handles `409 capacity_exceeded` (surfacing user's own stop candidates) and `409 hydrate_required`.
- **H021 — `feat(sandboxes): add wake-on-use orchestrator (cold -> hydrate -> start -> ready)`** — idempotent single-flight wake lock in Redis so concurrent requests wait cleanly.
- **H022 — `feat(checkpoints): expose checkpoint create, list, restore, clone, diff and delete APIs`**
- **H023 — `feat(usage): add unified user storage & live stats API aggregating Drive + Strata`**
- **H024 — `feat(quota): implement 80/95/100% quota ladder alerts and soft-block enforcement`**
- **H025 — `test(lifecycle): add integration tests for plans, wake-on-use, quota ladder and contract A.1-A.3`**

### Phase H3 — Two-Way Home Sync (`apps/sync-worker`) *(branch `phase/h3-sync`)*
- **H026 — `feat(sync): scaffold apps/sync-worker with per-sandbox lock and state tracking`**
- **H027 — `feat(sync): implement pre_start hydration (Drive sandbox_home -> Strata Home API)`** — streams changed files, respects `base_version`, handles empty/new sandboxes.
- **H028 — `feat(sync): implement post_stop flush (Strata Home API -> Drive sandbox_home)`** — atomic commit with `base_version`; fails hook on transient/quota error so Strata never evicts unsaved data.
- **H029 — `feat(sync): add live incremental sync watching Strata /home/events SSE + Drive change feed`** — debounced, handles SSE `resync_required` overflow cleanly.
- **H030 — `feat(sync): add conflict resolution policy (conflict copy, never silent overwrite)`**
- **H031 — `security(sync): enforce symlink non-following, path validation and size/quota caps in sync`**
- **H032 — `test(sync): add two-way sync, conflict, overflow-resync and post_stop durability tests`**

### Phase H4 — Access Channels: Terminal, SSH Gateway & Port Proxy *(branch `phase/h4-access`)*
- **H033 — `feat(terminal): add wake-on-use WebSocket terminal proxy to Strata PTY`** — single-use WS ticket, resize, reconnect grace, ownership check.
- **H034 — `feat(ssh): add user SSH public key management API (ed25519/rsa allowlist, fingerprints)`**
- **H035 — `feat(ssh): build apps/ssh-gateway (pubkey-only SSH -> wake-on-use -> Strata PTY)`** — NO `sshd` inside sandbox.
- **H036 — `security(ssh): hard-disable password auth, remote/local/agent/X11 forwarding and brute-force rate limit`** — negative tests for every disabled SSH channel!
- **H037 — `feat(ports): add port discovery & route management API (private by default, explicit public toggle)`**
- **H038 — `feat(proxy): build apps/port-proxy routing HTTPS/WS to Strata TCP tunnel`** — enforces session auth for private ports, allows unauthenticated access only when explicitly toggled public.
- **H039 — `security(proxy): enforce host-header validation, SSRF/origin guards, cookie isolation and rate limits`** — separate preview subdomain/origin so user sandbox apps cannot steal Hearth session cookies!
- **H040 — `test(access): add E2E tests for wake-on-use terminal, SSH gateway restrictions and private/public port proxy`**

### Phase H5 — Web UI, IDE Integration & Drive Sandboxes Panel *(branch `phase/h5-ui`)*
- **H041 — `feat(web): add Sandboxes Dashboard (create, plan/quota bars, status badges, wake/stop/evict)`** — industrial anti-AI-slop UI.
- **H042 — `feat(web): add Sandbox Detail view (live CPU/RAM sparklines, storage breakdown, OOM & abuse alerts)`**
- **H043 — `feat(web): wire WIDE Monaco Workbench to Strata Home API (browse, edit, autosave, conflict modal)`**
- **H044 — `feat(web): wire xterm.js terminal and Exec/Output panel to Strata sandbox (keeping WIDE runner for ephemeral Run)`**
- **H045 — `feat(web): add Checkpoints, Clone, Diff and Restore UI with typed destructive confirmations`**
- **H046 — `feat(web): add Ports panel (live discovered ports, private/public toggle, copy URL) and SSH Keys settings`**
- **H047 — `feat(web): add Quota 80/95/100% banners and Capacity Exceeded stop-candidate modal`**
- **H048 — `feat(drive-ui): add live Sandboxes panel inside Drive UI (RAM/CPU + Home/System/Checkpoints breakdown)`** *(in Drive repo)*
- **H049 — `test(e2e): add Playwright E2E suite for full Hearth user journey (create -> IDE -> sync -> terminal -> port -> checkpoint)`**

### Phase H6 — Abuse Policy, Hardening, Operations & Release *(branch `phase/h6-release`)*
- **H050 — `feat(abuse): add Hearth abuse policy handler consuming Strata abuse.suspect events`** — audit, user warning, admin review queue, optional sandbox suspend.
- **H051 — `security(audit): add comprehensive security audit log and redaction verification across Hearth services`**
- **H052 — `security(web): update CSP, preview-origin isolation, CSRF and rate limits for all new Hearth endpoints`**
- **H053 — `feat(ops): add Prometheus metrics, structured logs and health/readiness probes for all Hearth services`**
- **H054 — `feat(deploy): add production Docker Compose / systemd deployment and reverse-proxy config`**
- **H055 — `test(security): run full cross-tenant, SSH-escape, port-proxy cookie-isolation and sync-traversal suite`**
- **H056 — `docs: write Hearth README, operator guide, troubleshooting and user guide`**
- **H057 — `chore(release): prepare Hearth v0.1.0 release notes, CHANGELOG and phase-h6 report`**

*(Reserve `H058`–`H069` for post-v0.1 review fixes, staging soak drills, or optional Phase H7 / Zero-Knowledge `SessionKeyProvider` integration.)*

---

## 8. Phase Acceptance Criteria

| Phase | Acceptance (all must pass) |
|---|---|
| H0 | Hearth monorepo builds cleanly; WIDE `apps/runner` untouched; Prisma migrated; Strata client talks to `stratad` v0.1.0. |
| H1 | Drive passes A.1 BlobStore conformance, `sandbox_home` lock (`409`), separate code/dotfile policy, and all 7 existing document controls intact. |
| H2 | Plans (`Start/Plus/Pro/Max`) and 80/95/100% quota ladder enforced; A.1/A.2/A.3 contract verified end-to-end with real `stratad`. |
| H3 | Two-way Home Sync hydrates on `pre_start`, flushes durably on `post_stop`, handles conflicts without data loss, and never follows symlinks. |
| H4 | Wake-on-use terminal works; pubkey-only SSH gateway blocks all forwarding; port proxy isolates preview cookies and enforces private-by-default. |
| H5 | Full browser workflow (Dashboard → Monaco IDE → Terminal → Ports → Checkpoints → Drive Sandboxes panel) passes Playwright E2E with industrial UI. |
| H6 | Security regression suite green, deployment verified, docs complete, `Hearth v0.1.0` ready to tag. |
