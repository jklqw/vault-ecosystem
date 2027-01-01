# Hearth Runtime Context

Verified host facts and paths recorded at session start (`2026-12-25`).

## Toolchain & Services
| Component | Observed Value |
|---|---|
| OS | Linux (x86_64) |
| Node.js | `v24.20.0` (`engines`: `>=20.18.0`; `AGENTS.hearth.md` baseline notes Node v22) |
| pnpm | `10.34.9` (`/home/vbnm/.local/share/pnpm/bin/pnpm`) |
| pnpm store | `/home/vbnm/.local/share/pnpm/store/v11` |
| npm registry (`.npmrc`) | `https://registry.npmmirror.com` (`registry.npmjs.org` unreachable — keep pinned) |
| Docker CLI | `29.9.2` (`unix:///run/kiri/docker.sock` absent) |
| Docker Compose | `v5.8.0` |
| Podman | `5.8.10` rootless (socket path `/run/user/1000/podman/podman.sock`, inactive) |
| PostgreSQL 16 (host) | Not installed on host; nothing listening on `127.0.0.1:5432` |
| Redis 7 (host) | Not installed on host; nothing listening on `127.0.0.1:6379` |

## External & Sibling Paths
- **Strata TypeScript client (`@strata/client` v0.1.0):** `../strata/clients/ts`
  - `src/index.ts`, `src/client.ts`, `src/types.ts`, `src/generated-paths.ts`
  - OpenAPI version: `1.0.0`
  - Note: upstream `tsconfig.json` has `exactOptionalPropertyTypes: false`; Hearth `tsconfig.base.json` has `exactOptionalPropertyTypes: true`, so mirrored source in `packages/strata-client` must satisfy strict optional property types.

## Existing WIDE Baseline
- Base commit: `45eb5fe` (`main`)
- Active branch: `phase/h0-foundation`
- Existing apps: `apps/api`, `apps/runner` (MUST remain untouched), `apps/web`
- Existing packages: `packages/contracts`, `packages/database`, `packages/editor`, `packages/sandbox`
- Existing Prisma migration: `packages/database/prisma/migrations/20261123170949_init`
- Existing seed script: `packages/database/prisma/seed.ts` (invoked by `pnpm db:seed` / `pnpm --filter @ide/database seed`)
- `node_modules`: not yet installed at Session H1 start.
