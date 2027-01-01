# Hearth Blockers

Active environment or cross-repo blockers discovered during execution.

| ID | Discovered | Area | Description | Status / Mitigation |
|---|---|---|---|---|
| B001 | 2026-12-25 | Infra / Docker | `docker` CLI targets `unix:///run/kiri/docker.sock`, which does not exist on this host. Rootless Podman `5.8.10` is installed, but its socket is inactive and no `postgres:16-alpine` or `redis:7-alpine` image is cached locally. | Open. Recorded honestly during `H001`; impacts live `pnpm infra:up` / `prisma migrate deploy` / `pnpm db:seed` unless Docker/Postgres becomes available. |
| B002 | 2026-12-25 | Repo hygiene | Untracked legacy draft `docs/program/AGENTS.hearth.md` (`0600`) existed prior to Session H1 with an earlier commit numbering scheme. | Kept untouched to avoid destroying pre-existing files; active source of truth is root `AGENTS.hearth.md`. |
| B003 | 2026-12-25 | Lint (`apps/web`) | Pre-existing `apps/web/next-env.d.ts` line 3 (`/// <reference path="./.next/types/routes.d.ts" />`) triggered `@typescript-eslint/triple-slash-reference` under `eslint .`. | **Resolved in `H005`:** added `**/next-env.d.ts` to `eslint.config.mjs` ignores; full `pnpm lint` now exits `0` across all 11 workspace packages. |
