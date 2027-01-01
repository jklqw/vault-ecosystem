# Phase H5 Report — Web UI, IDE Integration & Drive Sandboxes Panel

- **Branch (Hearth):** `phase/h5-ui` (branched from `main` at `6b3755e`, tag `phase-h4-done`)
- **Branch (Drive):** `feat/sandboxes-panel` (branched from `main` at `c789a88`, `/home/vbnm/Projects/Drive`)
- **Plan IDs:** `H041`–`H049`
- **Date:** 2026-12-25
- **Status:** Complete (ready for review & merge approval into `main` in both repos)

## 1. What Shipped

| Plan ID | Repo | Commit | Summary |
|---|---|---|---|
| **H041** | `hearth` | `db6cfa8` | Typed `hearth-api.ts`, industrial `SandboxShell` & `SandboxStateBadge`, and `/sandboxes` dashboard (Plan/Quota header, dense table, Create modal, Wake/Stop/Evict/typed Delete). |
| **H042** | `hearth` | `c43e846` | Zero-dependency SVG `Sparkline.tsx` and `/sandboxes/[sandboxId]` detail page (full lifecycle controls, 4s-polled CPU/RAM sparklines, Storage Breakdown excluding `Shared Base`, OOM & alerts panel). |
| **H043** | `hearth` | `c0252fc` | `rawFetch` on `HearthStrataClient`, `sandbox-home-files.ts` (+ test, `ETag`/`If-Match` → `409 home_file_conflict`), and `/sandboxes/[sandboxId]/ide` (Monaco + `react-resizable-panels`, explorer, tabs, 750ms autosave, `409` conflict modal, auto-wake prompt). |
| **H044** | `hearth` | `bfea607` | `sandbox-exec.ts` (+ test, bounded 512 KiB NDJSON decode) and `SandboxBottomPanel.tsx` (`xterm.js` + `FitAddon` wake-on-use WS terminal, escaped plain-text Output/Exec, Problems tab, `` Ctrl+` `` toggle). Kept `/workspace/[workspaceId]` and `apps/runner` untouched. |
| Closeout | `hearth` | `6982283` | Recorded Session H11 SHAs and `246/246` live Postgres/Redis test run. |
| **H045** | `hearth` | `df6140a` | Checkpoint methods in `hearth-api.ts` + `SandboxCheckpointsPanel.tsx` (create, list, Diff modal, Clone modal, typed destructive confirmations for Restore and Delete). |
| **H046** | `hearth` | `6f0c5c3` | Ports & SSH key methods in `hearth-api.ts`, `SandboxPortsPanel.tsx` (live discovered ports, private-by-default badge, public confirmation modal, copy URL, delete), and `/settings/ssh-keys`. |
| **H047** | `hearth` | `c8f2e32` | `QuotaBanner.tsx` (80% warning, 95% critical, 100% soft-block stating no data deleted, alert ack) and `CapacityExceededModal.tsx` (stop-candidate Stop & Retry flow on `409`/`403`). |
| **H048** | `Drive` | `bf8fc22` | `frontend/src/api/hearth.ts`, `/sandboxes` page (`SandboxesPage.tsx`), Sidebar link, and `Managed by Sandbox` badge + lock guard on `sandbox_home` folders in `FileExplorer.tsx`. |
| **H049** | `hearth` | *(this commit)* | `playwright.config.ts`, `tests/e2e/hearth.spec.ts` (full user journey in headless `/usr/bin/chromium` with `page.route` API interception against live Next.js 15 prod server), and this report. |

## 2. Phase H5 Acceptance Checklist (`AGENTS.hearth.md` §8)

- [x] Industrial anti-AI-slop UI (neutral slate/obsidian dark + light parity, `16px` `lucide-react` icons, zero emojis, zero `dangerouslySetInnerHTML`, `tabular-nums`).
- [x] Sandboxes Dashboard (`/sandboxes`), Detail View (`/sandboxes/[sandboxId]`), Monaco IDE (`/sandboxes/[sandboxId]/ide`), Ports, Checkpoints, SSH Keys (`/settings/ssh-keys`), Quota 80/95/100% banners, and Capacity Exceeded stop-candidate modal all built and wired.
- [x] WIDE's `/workspace/[workspaceId]` and `apps/runner` remain untouched (`git diff main..HEAD -- apps/runner` is empty).
- [x] Drive UI (`feat/sandboxes-panel`) adds live Sandboxes panel and `Managed by Sandbox` lock badges (`tsc -b && vite build` green).
- [x] `.npmrc` remains pinned to `registry=https://registry.npmmirror.com`.
- [x] Full `env -u NODE_ENV pnpm build`, `pnpm typecheck`, `pnpm lint`, and `pnpm test` pass on live PostgreSQL 16 & Redis 7.

## 3. Open Notes & Next Phase

- **Next.js build note:** Sourcing `.env` exports `NODE_ENV=development`, which causes Next.js 15's `/404` static prerender to fail; run production builds with `env -u NODE_ENV pnpm build`.
- Untracked legacy `docs/program/` (`B002`) remains untouched.
- **Exact next phase:** After human review & merge of `phase/h5-ui` (Hearth) and `feat/sandboxes-panel` (Drive) into `main`, begin **Phase H6 — Abuse Policy, Hardening, Operations & Release** on branch `phase/h6-release`, starting with **`H050 — feat(abuse): add Hearth abuse policy handler consuming Strata abuse.suspect events`**.
