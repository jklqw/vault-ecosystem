# Hearth Progress Checklist (`H001`–`H069`)

Updated in every commit alongside the matching `Plan-Commit: Hxxx` footer.

## Phase H0 — Foundation & Strata Client Wiring (`phase/h0-foundation`)
- [x] **H001** — `chore(memory): bootstrap Hearth agent memory and copy AGENTS.hearth.md` *(22518fa)*
- [x] **H002** — `chore(repo): fork WIDE layout, preserve .npmrc mirror and add Hearth workspace packages` *(c3634eb)*
- [x] **H003** — `feat(db): extend Prisma schema with plans, entitlements, sandboxes, ssh keys and sync state` *(dc6badc)*
- [x] **H004** — `feat(plans): seed Start, Plus, Pro and Max plans with entitlement evaluator` *(d98de3b)*
- [x] **H005** — `feat(strata): add typed Strata client wrapper, health probe and SSE event consumer` *(c2e5a67)*
- [x] **H006** — `test(contract): verify Hearth Strata client against real stratad or fake-Strata harness` *(1fb8384)*
- [x] **H007** — `docs(arch): document Hearth architecture and Strata boundary` *(51aa6a7)*

## Phase H1 — Drive Sandbox Namespaces (`Drive` repo `feat/sandbox-namespaces`, tag `phase-h1-done`)
- [x] **H008** — `feat(drive): add opaque sandbox_blobs namespace and per-owner storage accounting` *(Drive `24772e2`)*
- [x] **H009** — `security(drive): enforce per-owner isolation and constant-time service auth on sandbox_blobs` *(Drive `5bec775`)*
- [x] **H010** — `feat(drive): add sandbox_home root folder kind with 409 locked_by_sandbox guard` *(Drive `fdbe180`)*
- [x] **H011** — `feat(drive): add separate sandbox_home file policy allowing source code and dotfiles` *(Drive `3863c65`)*
- [x] **H012** — `feat(drive): add Home Sync API with atomic base_version commits and change feed` *(Drive `4e2da39`)*
- [x] **H013** — `feat(drive): add KeyProvider derivation endpoint for Hearth A.2 contract` *(Drive `7257c1d`)*
- [x] **H014** — `test(drive): add Drive sandbox_blobs, sandbox_home lock and policy regression tests` *(Drive `2dd3994`)*
- [x] **H015** — `docs(drive): document sandbox_blobs and sandbox_home APIs` *(Drive `d6720f9`)*

## Phase H2 — Hearth Contract Server & Sandbox Lifecycle API (`phase/h2-lifecycle`)
- [x] **H016** — `feat(contract): implement A.1 BlobStore HTTP bridge in apps/api backed by Drive` *(ae1b232)*
- [x] **H017** — `feat(contract): implement A.2 KeyProvider HTTP bridge in apps/api` *(9cf3337)*
- [x] **H018** — `security(hooks): implement A.3 signed pre_start and post_stop hook receiver with replay guard` *(5937222)*
- [x] **H019** — `feat(sandboxes): add sandbox CRUD API enforcing plan entitlements and username parity` *(0ba34bb)*
- [x] **H020** — `feat(sandboxes): add lifecycle actions (start, stop, restart, pause, resume, evict, hydrate)` *(e85b523)*
- [x] **H021** — `feat(sandboxes): add wake-on-use orchestrator (cold -> hydrate -> start -> ready)` *(aaecfb7)*
- [x] **H022** — `feat(checkpoints): expose checkpoint create, list, restore, clone, diff and delete APIs` *(c84be47)*
- [x] **H023** — `feat(usage): add unified user storage & live stats API aggregating Drive + Strata` *(a816434)*
- [x] **H024** — `feat(quota): implement 80/95/100% quota ladder alerts and soft-block enforcement` *(a6565a8)*
- [x] **H025** — `test(lifecycle): add integration tests for plans, wake-on-use, quota ladder and contract A.1-A.3` *(773f25c)*

## Phase H3 — Two-Way Home Sync (`phase/h3-sync`)
- [x] **H026** — `feat(sync): scaffold apps/sync-worker with per-sandbox lock and state tracking` *(d22a2b9)*
- [x] **H027** — `feat(sync): implement pre_start hydration (Drive sandbox_home -> Strata Home API)` *(e626147)*
- [x] **H028** — `feat(sync): implement post_stop flush (Strata Home API -> Drive sandbox_home)` *(013c241)*
- [x] **H029** — `feat(sync): add live incremental sync watching Strata /home/events SSE + Drive change feed` *(67ae054)*
- [x] **H030** — `feat(sync): add conflict resolution policy (conflict copy, never silent overwrite)` *(1e3a939)*
- [x] **H031** — `security(sync): enforce symlink non-following, path validation and size/quota caps in sync` *(ba617f2)*
- [x] **H032** — `test(sync): add two-way sync, conflict, overflow-resync and post_stop durability tests` *(fa6d8dc)*

## Phase H4 — Access Channels: Terminal, SSH Gateway & Port Proxy (`phase/h4-access`)
- [x] **H033** — `feat(terminal): add wake-on-use WebSocket terminal proxy to Strata PTY` *(bf86507)*
- [x] **H034** — `feat(ssh): add user SSH public key management API (ed25519/rsa allowlist, fingerprints)` *(b568e45)*
- [x] **H035** — `feat(ssh): build apps/ssh-gateway (pubkey-only SSH -> wake-on-use -> Strata PTY)` *(90361fa)*
- [x] **H036** — `security(ssh): hard-disable password auth, remote/local/agent/X11 forwarding and brute-force rate limit` *(3302e7a)*
- [x] **H037** — `feat(ports): add port discovery & route management API (private by default, explicit public toggle)` *(bd87317)*
- [x] **H038** — `feat(proxy): build apps/port-proxy routing HTTPS/WS to Strata TCP tunnel` *(1af08e4)*
- [x] **H039** — `security(proxy): enforce host-header validation, SSRF/origin guards, cookie isolation and rate limits` *(4e4a7ff)*
- [x] **H040** — `test(access): add E2E tests for wake-on-use terminal, SSH gateway restrictions and private/public port proxy` *(7a1aafa)*

## Phase H5 — Web UI, IDE Integration & Drive Sandboxes Panel (`phase/h5-ui`)
- [x] **H041** — `feat(web): add Sandboxes Dashboard (create, plan/quota bars, status badges, wake/stop/evict)` *(db6cfa8)*
- [x] **H042** — `feat(web): add Sandbox Detail view (live CPU/RAM sparklines, storage breakdown, OOM & abuse alerts)` *(c43e846)*
- [x] **H043** — `feat(web): wire WIDE Monaco Workbench to Strata Home API (browse, edit, autosave, conflict modal)` *(c0252fc)*
- [x] **H044** — `feat(web): wire xterm.js terminal and Exec/Output panel to Strata sandbox (keeping WIDE runner for ephemeral Run)` *(bfea607)*
- [x] **H045** — `feat(web): add Checkpoints, Clone, Diff and Restore UI with typed destructive confirmations` *(df6140a)*
- [x] **H046** — `feat(web): add Ports panel (live discovered ports, private/public toggle, copy URL) and SSH Keys settings` *(6f0c5c3)*
- [x] **H047** — `feat(web): add Quota 80/95/100% banners and Capacity Exceeded stop-candidate modal` *(c8f2e32)*
- [x] **H048** — `feat(drive-ui): add live Sandboxes panel inside Drive UI (RAM/CPU + Home/System/Checkpoints breakdown)` *(Drive `feat/sandboxes-panel` `bf8fc22`)*
- [x] **H049** — `test(e2e): add Playwright E2E suite for full Hearth user journey (create -> IDE -> sync -> terminal -> port -> checkpoint)` *(6ff114d)*

## Phase H6 — Abuse Policy, Hardening, Operations & Release (`phase/h6-release`)
- [x] **H050** — `feat(abuse): add Hearth abuse policy handler consuming Strata abuse.suspect events` *(9f44cf0)*
- [x] **H051** — `security(audit): add comprehensive security audit log and redaction verification across Hearth services` *(a659375)*
- [x] **H052** — `security(web): update CSP, preview-origin isolation, CSRF and rate limits for all new Hearth endpoints` *(3b46278)*
- [x] **H053** — `feat(ops): add Prometheus metrics, structured logs and health/readiness probes for all Hearth services` *(ed8c29f)*
- [x] **H054** — `feat(deploy): add production Docker Compose / systemd deployment and reverse-proxy config` *(b80dbfd)*
- [x] **H055** — `test(security): run full cross-tenant, SSH-escape, port-proxy cookie-isolation and sync-traversal suite` *(dee869d)*
- [x] **H056** — `docs: write Hearth README, operator guide, troubleshooting and user guide` *(0c98235)*
- [x] **H057** — `chore(release): prepare Hearth v0.1.0 release notes, CHANGELOG and phase-h6 report` *(8299f0b)*

## Phase H7 — Admin RBAC, Telemetry & Fleet Control (`phase/h7-admin`)
- [x] **H058** — `feat(admin): add OWNER/ADMIN RBAC guard, bootstrap config and audited admin plugin` *(9a70291)*
- [x] **H059** — `feat(admin): add host resource telemetry and service health/metrics aggregator` *(d4aa7ec)*
- [x] **H060** — `feat(admin): add fleet monitor, top consumers, abuse overview and safe control endpoints` *(41e64b0)*
- [x] **H061** — `security(admin): harden admin endpoints with rate limiting, IP allowlist support, Caddy rules and security tests` *(3bb85a1)*
- [x] **H062** — `feat(web): add Admin Monitoring Dashboard (/admin) for host telemetry, service health, fleet control and audit logs` *(fa847e6)*
- [x] **H063** — `test(admin): add Phase H7 admin dashboard E2E tests, vitest timeout hardening and phase-h7.md report` *(35e566d)*

## Phase H8 — Template Studio (`phase/h8-templates` & Strata `feat/template-commit`)
- [x] **H064** — `feat(templates): add scrubbed immutable template commit endpoint and base image catalog` *(Strata `feat/template-commit` `cb86e33`)*
- [x] **H065** — `feat(templates): add Template, TemplateVersion and TemplateBuildSession schema, contracts and Strata client methods` *(81d56a3)*
- [x] **H066** — `feat(template-builder): scaffold standalone apps/template-builder service with owner_only default and build/seal workflow` *(c8d9870)*
- [x] **H067** — `security(templates): enforce owner-only boundaries, scrub/slug validation, build TTL quotas and Caddy isolation` *(4b6b48c)*
- [x] **H068** — `feat(web): add isolated Template Studio UI (/template-studio) with live build terminal and version sealing` *(f2f7718)*
- [x] **H069** — `feat(web): integrate published templates into Hearth Create Sandbox modal and Sandbox Detail view` *(f1d68ab)*
- [x] **H070** — `feat(deploy): add standalone entrypoint, Docker Compose service, systemd unit and env docs for template-builder` *(2a51ec8)*
- [x] **H071** — `test(templates): add Template Studio Playwright E2E tests and phase-h8.md report` *(8fc595a)*
