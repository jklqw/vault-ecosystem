# Hearth (fork of WebIDE)

**Hearth** is a user-facing cloud sandbox platform built as a fork of `WIDE`
on top of **Strata v0.1.0** (OpenAPI v1.0.0 + Contract 1.0) and **Drive**
(`sandbox_blobs` + `sandbox_home`). It preserves `WIDE`'s ephemeral single-file
Docker runner (`apps/runner`) untouched while adding persistent Ubuntu
sandboxes, plans/quotas, two-way Home Sync, wake-on-use web terminals,
pubkey-only SSH access, a private-by-default preview port proxy, and a Monaco
web IDE.

## Documentation

- **Architecture & Strata boundary:** [`docs/architecture.md`](./docs/architecture.md)
- **Operator runbook:** [`docs/ops/runbook.md`](./docs/ops/runbook.md)
- **Security architecture:** [`docs/ops/security-architecture.md`](./docs/ops/security-architecture.md)
- **Backup, restore & key rotation:** [`docs/ops/backup-restore.md`](./docs/ops/backup-restore.md)
- **Release notes & changelog:** [`CHANGELOG.md`](./CHANGELOG.md)
- **Production deployment manifests:** [`infra/deploy/`](./infra/deploy/) (Compose, Caddyfile, systemd)

## Stack

- **Web** — Next.js 15, React 19, Tailwind, Monaco editor, xterm.js
- **API** — Fastify, Prisma, PostgreSQL 16, Redis 7, Zod contracts (never touches Docker socket)
- **Sync Worker** — Two-way Home Sync (`Drive sandbox_home` ⇄ `Strata Home API`)
- **SSH Gateway** — Pubkey-only SSH server → wake-on-use → Strata PTY (no `sshd` in sandbox)
- **Port Proxy** — Private-by-default HTTP/WS preview proxy on isolated preview origin
- **Runner** — Preserved private Fastify service; sole Docker socket holder for ephemeral "Run" jobs

## Quick start

```bash
pnpm install
pnpm infra:up                 # Postgres + Redis on 127.0.0.1
pnpm db:migrate && pnpm db:seed
pnpm runner:build-images      # one-time ephemeral runner images
pnpm dev                      # web :3000 · api :3001 · runner :3002
```

For production builds, unset `NODE_ENV` if `.env` sets `NODE_ENV=development`:

```bash
env -u NODE_ENV pnpm build
```

Demo login: `demo@webide.local` / `Demo1234!` (local dev only).

## Layout

```
apps/web            Next.js IDE + Sandboxes Dashboard + Checkpoints/Ports/SSH Keys UI
apps/api            Fastify API (auth, plans, quotas, abuse, Strata bridge, A.1-A.3 contract)
apps/sync-worker    Two-way Home Sync worker + ops server (/healthz, /readyz, /metrics)
apps/ssh-gateway    Pubkey-only SSH gateway + ops server
apps/port-proxy     Private-by-default preview port proxy + ops server
apps/runner         Preserved WIDE ephemeral sandbox orchestrator (Docker)
packages/strata-client  Typed @strata/client v0.1.0 mirror
packages/contracts  Shared Zod schemas + Prometheus metrics registry
packages/database   Prisma schema + migrations + plan seeds
packages/sandbox    Runtime registry, diagnostics, capability tokens
packages/editor     Editor language/theme helpers
infra/compose       Local dev Postgres + Redis
infra/deploy        Production Compose, Caddyfile, and systemd unit templates
infra/docker        Ephemeral runner Dockerfiles, seccomp profile, build script
```

## Security

See [`docs/ops/security-architecture.md`](./docs/ops/security-architecture.md)
(and legacy WIDE notes in [`docs/security.md`](./docs/security.md)) for
cross-tenant isolation, Contracts A.1–A.3, Redis replay protection, host-only
cookie isolation, CSP, CSRF, rate limits, secret redaction, pubkey-only SSH,
symlink/path-jail sync controls, and zero-data-loss quota enforcement.

## Scripts

`pnpm dev` · `env -u NODE_ENV pnpm build` · `pnpm lint` · `pnpm typecheck` ·
`pnpm test` · `pnpm infra:up/down`
