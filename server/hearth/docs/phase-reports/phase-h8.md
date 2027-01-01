# Phase H8 Report — Template Studio & Custom Container OS Versions (`H064`–`H071`)

**Branches:**
- **Strata:** `feat/template-commit` (from `main` `db754de`)
- **Hearth:** `phase/h8-templates` (from `main` `0afd9cc` / `phase-h7-done`)

**Status:** Complete & Verified — ready for human review (not merged, pushed, or tagged).

## Plan IDs & Commits

| ID | Repo | Commit | Summary |
|---|---|---|---|
| **H064** | Strata | `cb86e33` | `feat(templates): add scrubbed template commit and image catalog` (`GET /v1/images`, `POST /v1/sandboxes/{id}/commit-template` with deterministic rootfs scrubbing, `DELETE /v1/images/{ref}` with `403 builtin_image_protected` & `409 image_in_use`, OpenAPI 3.1 additive update, `Refs: S020`) |
| **H065** | Hearth | `81d56a3` | `feat(templates): add Template, TemplateVersion and TemplateBuildSession schema, contracts and Strata client methods` (Prisma migration `20261227074000_templates`, idempotent `ubuntu-24-04@1.0.1` seed, strict Zod schemas, typed Strata client methods) |
| **H066** | Hearth | `c8d9870` | `feat(template-builder): scaffold standalone builder service and template boot API` (`@hearth/template-builder` service, `GET /api/v1/templates`, optional `templateVersionId` resolution in `POST /api/v1/sandboxes`) |
| **H067** | Hearth | `4b6b48c` | `security(templates): enforce owner-only boundaries, image validation and Caddy isolation` (`SANDBOX_IMAGE_RE` validation, main Caddy edge blocks `/api/v1/template-builder/*`, commented IP-allowlisted Template Studio origin block, comprehensive `security.test.ts`) |
| **H068** | Hearth | `f2f7718` | `feat(web): add isolated Template Studio UI (/template-studio)` (`template-studio-api.ts`, catalog/versions manager, interactive build workbench with `xterm.js` + TTL countdown, scrub checklist + seal/publish modal, graceful `403`/`503` gates, role-gated nav link) |
| **H069** | Hearth | `f1d68ab` | `feat(web): integrate published templates into Create Sandbox and Detail views` (`listPublishedTemplates()`, grouped Official/Global & Private templates with `sharedBaseBytes` note, resolved template chip on `/sandboxes/[sandboxId]`) |
| **H070** | Hearth | `2a51ec8` | `feat(deploy): add standalone entrypoint, Compose profile, systemd unit and env docs for template-builder` (`src/main.ts` w/ Unix socket adapter & TTL sweep, opt-in Compose profile `template-builder`, hardened systemd unit, Caddy `/template-studio*` IP-allowlist path, `.env.example`) |
| **H071** | Hearth | *(this commit)* | `test(templates): add Template Studio Playwright E2E tests and phase-h8.md report` |

## Access Modes & Security Model

`apps/template-builder` defaults to **`TEMPLATE_BUILDER_ACCESS=owner_only`** and supports three explicit operator modes:

- **`owner_only` *(default)*** — Only `OWNER` accounts may access Template Studio or create/seal/publish templates. Both regular `USER` and `ADMIN` accounts receive `403 TEMPLATE_BUILDER_FORBIDDEN` (with `template.access.denied` audit entries).
- **`admin_only`** — Both `OWNER` and `ADMIN` may manage templates and publish `GLOBAL` versions.
- **`users_private`** — Authenticated users may build and publish **only `PRIVATE`** templates scoped to their own `ownerId`. Creating or promoting `GLOBAL` templates remains restricted to `OWNER`/`ADMIN`, and cross-tenant mutations are denied with `403`.

Additional safeguards:
- **Deterministic Rootfs Scrubbing (`H064`):** Every commit operates on a staged copy (never mutating the live host or source sandbox upperdir) and strips `/tmp/*`, `/var/tmp/*`, `/var/cache/apt/archives/*`, `/root/.bash_history`, `/home/*/.bash_history`, `/home/*/.zsh_history`, `/etc/ssh/ssh_host_*`, `/home/*`, plus validated relative `scrubPaths`.
- **Quota & TTL Controls (`H066`/`H067`/`H070`):** Concurrent session caps (`MAX_CONCURRENT_BUILDS_PER_USER=1`, `MAX_CONCURRENT_BUILDS_GLOBAL=3`), bounded TTL (`5–180m`), automatic 60-second background sweep purging expired sandboxes, and `TEMPLATE_BUILDER_ENABLED=false` kill switch (`503 template_builder_disabled`).
- **Edge & Browser Hardening (`H067`/`H068`/`H070`):** Main Caddy edge blocks `/api/v1/template-builder/*`; dedicated `template-builder` Compose service sits behind opt-in `--profile template-builder` (`127.0.0.1:4100`, non-root `10001:10001`, `read_only: true`, `cap_drop: ALL`, zero `docker.sock`); double-submit CSRF, `Cache-Control: no-store`, inline secret redaction, and zero `dangerouslySetInnerHTML`.
- **Quota Accounting:** Published template images report their base size as `sharedBaseBytes` (informational, never billed to user storage quota).

## Deployment Profile

```bash
# Enable optional standalone template-builder service alongside production stack:
docker compose -f infra/deploy/docker-compose.prod.yml --profile proxy --profile template-builder up -d
```

See `.env.example` for `TEMPLATE_BUILDER_*` and `NEXT_PUBLIC_TEMPLATE_BUILDER_URL` / `NEXT_PUBLIC_TEMPLATE_BUILDER_ACCESS`.

## Verification Results (Session H18)

1. **`env -u NODE_ENV pnpm build`** → **exit `0`** (12/12 workspace projects incl. Next.js 15 production build; `/template-studio` prerendered at `10.3 kB` / `122 kB` First Load JS; rebuilt `@ide/web` after CSP `connect-src` update → exit `0`).
2. **`pnpm typecheck`** → **exit `0`** (12/12 workspace projects).
3. **`pnpm lint`** → **exit `0`** (12/12 workspace projects).
4. **`set -a && source .env && set +a && pnpm test`** (live PostgreSQL 16 + Redis 7) → **301/301 committed tests passed** (`apps/api` 33/33 committed files / 134/134 tests; `apps/template-builder` 9/9; `apps/runner` 15/15; `packages/contracts` 36/36; `packages/sandbox` 16/16; `apps/sync-worker` 60/60; `apps/port-proxy` 12/12; `apps/ssh-gateway` 11/11; `packages/strata-client` 4/4; `packages/database` 3/3; `packages/editor` 1/1). Note: overall exit `1` solely due to pre-existing untracked `apps/api/src/routes/internal-users.test.ts` (`404` vs `401`, unpaired unregistered route left untouched).
5. **Playwright E2E (`tests/e2e/template-studio.spec.ts`, `tests/e2e/admin.spec.ts`, `tests/e2e/hearth.spec.ts`):** → **exit `0`**, **6 passed (`6.1s`)**:
   - Non-owner `403` graceful gate & hidden nav link (`1.6s`)
   - Disabled `503` graceful gate (`1.2s`)
   - Owner build → terminal mount → scrub checklist → seal (`sha256` digest) → publish → Create Sandbox modal `templateVersionId` dispatch (`2.3s`)
   - Admin `403` gate (`1.6s`), Admin telemetry/controls/audit (`2.2s`), Hearth user journey (`5.1s`)
   - *Fix caught by E2E:* Added `template-builder` origins (`127.0.0.1:4100`, `localhost:4100`, `NEXT_PUBLIC_TEMPLATE_BUILDER_URL`) to CSP `connect-src` in `apps/web/next.config.mjs`.
6. **`docker compose -f infra/deploy/docker-compose.prod.yml --profile proxy --profile template-builder config --quiet`** → **exit `0`** (`COMPOSE_CONFIG=OK`).
7. **`rg -n 'dangerouslySetInnerHTML' apps/web/src/app/template-studio apps/web/src/components/template-studio`** → **`NONE`**.
8. **`git diff main..HEAD -- apps/runner | wc -c`** → **`0`**.
9. **`rg -n 'dockerode' apps/api/package.json apps/template-builder/package.json`** → **`NONE`**.
