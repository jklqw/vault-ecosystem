# Hearth Architecture

**Hearth** is the user-facing cloud sandbox platform built as a fork of **WIDE** (`jklqw/WIDE`) on top of **Strata v0.1.0** and **Drive** (`jklqw/Drive`).

## 1. System Overview

```text
                        ┌────────────────────────────────────┐
                        │  User (Browser / SSH / HTTPS App)  │
                        └───────┬──────────┬──────────┬──────┘
                                │          │          │
                      HTTPS/WS  │     SSH  │    HTTPS │ (Preview Subdomain)
                                ▼          ▼          ▼
 ┌───────────────────────────────────────────────────────────────────────────┐
 │ Hearth (pnpm monorepo — fork of WIDE)                                     │
 │                                                                           │
 │  apps/web          Next.js 15 IDE, Sandbox Dashboard, Terminal, Usage     │
 │  apps/api          Fastify: Auth, Plans, Entitlements, Strata Bridge,     │
 │                    Contract Server (A.1 Blobs, A.2 Keys, A.3 Hooks)       │
 │                    PostgreSQL 16 (Prisma) + Redis 7 (Pub/Sub, BullMQ)     │
 │  apps/ssh-gateway  Pubkey-only SSH server → Strata PTY (no sshd in sbx)   │
 │  apps/port-proxy   Private-by-default HTTP/WS proxy → Strata TCP tunnel   │
 │  apps/sync-worker  Two-way Home Sync (Drive ⇄ Strata Home API)            │
 │  apps/runner       Existing WIDE ephemeral single-file runner (UNTOUCHED) │
 │                    └─ Sole holder of Docker socket for ephemeral Run jobs │
 └──────────────┬────────────────────────────────────────┬───────────────────┘
                │ OpenAPI v1.0.0 (@hearth/strata-client) │ Drive Internal API
                │ + Contract A.1 / A.2 / A.3             │ (feat/sandbox-namespaces)
                ▼                                        ▼
 ┌──────────────────────────────┐         ┌──────────────────────────────────┐
 │ Strata v0.1.0 (stratad)      │         │ Drive (FastAPI)                  │
 │ Shared Ubuntu base + overlay │         │  - sandbox_blobs (opaque A.1)    │
 │ cgroups v2, netns, Home API  │         │  - sandbox_home/<container_name> │
 │ Encrypted checkpoints        │         │  - Sandboxes live usage panel    │
 └──────────────────────────────┘         └──────────────────────────────────┘
```

### Workspace Layout
- `packages/strata-client` (`@hearth/strata-client`): strict TypeScript mirror of `@strata/client` v0.1.0 (OpenAPI `1.0.0`), adapted for `exactOptionalPropertyTypes: true`, supporting `Last-Event-ID` SSE resume and abort-safe stream cancellation.
- `packages/contracts` (`@ide/contracts`): shared Zod schemas plus pure Hearth plan definitions, entitlement checks, quota ladder, and Strata limit mapping (`src/plans.ts`).
- `packages/database` (`@ide/database`): Prisma schema extending WIDE models with `Plan`, `UserEntitlement`, `SandboxRecord`, `SshPublicKey`, `PortRoute`, `HomeSyncState`, `QuotaAlert`, and `AbuseIncident`.
- `packages/editor`, `packages/sandbox`: preserved WIDE editor and ephemeral sandbox helpers.
- `apps/api`: Fastify control plane with `HearthStrataClient` (`src/services/strata-client.ts`, supporting TCP/HTTPS and Unix domain sockets), non-blocking `/api/v1/ready` Strata probe, and resumable `StrataEventConsumer` (`src/services/strata-events.ts`).
- `apps/ssh-gateway`, `apps/port-proxy`, `apps/sync-worker`: typed service skeletons (hardened defaults baked in; implemented in Phases H3–H4).
- `apps/runner`: **untouched** WIDE ephemeral single-file execution runner.

## 2. Responsibility Boundaries

| Layer | Owns | Must NOT Own / Touch |
|---|---|---|
| **Hearth** (`apps/api`, `apps/web`, `apps/ssh-gateway`, `apps/port-proxy`, `apps/sync-worker`) | Users, sessions/CSRF, plans, entitlements, quota ladder, abuse policy, Drive integration, UI, SSH gateway, port proxy, Contract A.1/A.2/A.3 servers. | Docker socket (except untouched `apps/runner` for ephemeral Run jobs), host filesystem overlays, Strata internals. |
| **Strata v0.1.0** (`stratad`) | Container/overlay lifecycle, cgroups v2, netns, Home API, encrypted checkpoints, stats/OOM/abuse telemetry, OpenAPI v1.0.0 control plane, Contract A.1/A.2/A.3 client calls. | User accounts, billing plans, Drive credentials, quota policy, SSH key management, HTTP preview routing. |
| **Drive** (`jklqw/Drive`) | Opaque `sandbox_blobs` (per-owner isolation, no cross-owner dedupe), `sandbox_home/<container_name>` (separate code/dotfile policy, `409 locked_by_sandbox` guard), Home Sync API with `base_version`, KeyProvider derivation, live Sandboxes panel. | Weakening any of Drive's 7 existing document security controls on normal Drive folders. |

### Strata ⇄ Hearth Contract v1.0
1. **A.1 BlobStore (`/v1/blobs*`):** Bearer auth (constant-time SHA-256 compare) + `X-Strata-Owner`. Forwards opaque encrypted blobs (`≤ 16 MiB`) to Drive `sandbox_blobs`; enforces `413`, `507`, `409` size-mismatch.
2. **A.2 KeyProvider (`POST /v1/keys:derive`):** Derives 32-byte per-owner key material via a clean `KeyDerivationProvider` interface (zero logging, zeroized).
3. **A.3 Signed Hooks (`/internal/strata/hooks`):** Verifies `X-Strata-Signature: sha256=<hmac>` and `X-Strata-Timestamp` (`≤ 5 min` skew). `pre_start` hydrates Home from Drive; `post_stop` flushes durably before returning `2xx`.

## 3. Plans, Quota Ladder & Forward Compatibility

All developer toolchains (`go`, `node-lts`, `python-3.12`, `jdk-21`, `rust`) are unlocked on every plan; only resource quantities differ:

| Plan | Running | Stored | Drive Quota | RAM / sbx | vCPU (Burst) | Auto-Stop |
|---|---:|---:|---:|---:|---:|---:|
| **Start** *(default)* | 1 | 3 | 2 GiB | 1024 MB | 500m (1000m) | 1800s |
| **Plus** | 2 | 6 | 10 GiB | 2048 MB | 1000m (2000m) | 7200s |
| **Pro** | 4 | 15 | 50 GiB | 4096 MB | 2000m (4000m) | 28800s |
| **Max** | 10 | 50 | 250 GiB | 8192 MB | 4000m (8000m\*) | Always-on (`allowAlwaysOn: true`) |

*\*Note: `Max` burst is currently `8000m` per explicit `H004` spec; `AGENTS.hearth.md` §4 lists `4.0 (burst 4.0)` — tracked in `.agent/memory/DECISIONS.md` for final confirmation.*

- **Zero-data-loss quota ladder (`evaluateQuotaLadder`):** `< 80%` `ok` → `≥ 80%` `warn_80` (UI/event warning) → `≥ 95%` `warn_95` (notification) → `≥ 100%` `blocked_100` (soft-block new writes with `507 quota_exceeded`; **never auto-delete user data**). Thresholds use `BigInt` cross-multiplication to eliminate floating-point boundary drift.
- **Storage accounting (`computeTotalUsedBytes`):** `Drive files + sandbox_home + system_diff + checkpoints_unique`. `shared_base` is informational only and never billed.
- **Zero-Knowledge forward compatibility:** `KeyDerivationProvider` and `Auth` stay behind clean interfaces so future unified **Zero-Knowledge + Passkey (WebAuthn PRF) + Account Index** key leasing can plug in without rewriting sandbox orchestration.

## 4. Security Boundaries

- **No Docker socket in `apps/api`:** `apps/api` has zero `dockerode` dependency and talks to persistent sandboxes exclusively over HTTP/HTTPS or Unix socket to `stratad`. `apps/runner` stays isolated for legacy ephemeral Run jobs.
- **Secret handling:** `STRATA_TOKEN_FILE` bearer tokens are read at startup, never logged, and redacted from all error envelopes (`Bearer [redacted]` + literal token scrubbing). Pino redacts `req.headers.authorization`, `req.headers.cookie`, `*.password`, `*.token`, and `*.secret`.
- **Pubkey-only SSH gateway (Phase H4):** `apps/ssh-gateway` hard-disables password auth, port forwarding, agent forwarding, and X11 forwarding; no `sshd` runs inside sandboxes.
- **Preview-origin cookie isolation (Phase H4):** `apps/port-proxy` defaults all routes to private (`defaultPublic: false`) and serves previews from a dedicated `PREVIEW_DOMAIN` origin so sandbox apps cannot access Hearth session cookies.
- **Symlink-safe sync (Phase H3):** `apps/sync-worker` enforces `followSymlinks: false`, strict path validation, and atomic `base_version` commits.
- **Database integrity:** Active sandbox names are guarded by a PostgreSQL partial unique index (`UNIQUE (owner_id, name) WHERE deleted_at IS NULL`), allowing name reuse after soft delete.
