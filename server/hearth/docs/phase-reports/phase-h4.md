# Phase H4 Report — Access Channels (Terminal, SSH Gateway & Port Proxy)

- **Branch:** `phase/h4-access` (branched from `main` at `f2e6b00`, tag `phase-h3-done`)
- **Plan IDs:** `H033`–`H040`
- **Date:** 2026-12-25
- **Status:** Complete (ready for review & merge approval into `main`)

## 1. What Shipped

| Plan ID | Commit | Summary |
|---|---|---|
| **H033** | `bf86507` | Added cached `ws@8.23.0` (`+3` lockfile lines), `terminalConnectURL`/`getTerminalAuthHeaders`, and `apps/api/src/routes/sandbox-terminals.ts` (wake-on-use, 30s single-use Lua Redis ticket, session cookie check, early-frame buffering, UTF-8/base64 Strata `/v1/sandboxes/{id}/terminal` WS proxy). |
| **H034** | `b568e45` | Added browser-safe `packages/contracts/src/ssh-keys.ts` (`ssh-ed25519` & `ssh-rsa` ≥ 2048-bit wire parser, rejecting DSA/ECDSA/weak-RSA/private keys/options) and `apps/api/src/routes/ssh-keys.ts` (`GET`/`POST`/`DELETE /api/v1/ssh-keys`, SHA-256 fingerprint, 25-key cap, `409` duplicate, `404` cross-tenant delete). |
| **H035** | `90361fa` | Added cached `ssh2@1.17.0`, `ws@8.23.0`, `@types/ssh2@1.15.6` (`+13/-1` lockfile lines) and built `apps/ssh-gateway/src/server.ts` (no `sshd` in sandboxes: `<sandbox>`/`<username>.<sandbox>` logins, cryptographic signature verification, wake-on-use, PTY I/O + `window-change` resize bridge). |
| **H036** | `3302e7a` | Dedicated security commit (R2): `apps/ssh-gateway/src/security.ts` (`InMemorySshAuthRateLimiter`, `RedisSshAuthRateLimiter` with fallback, secret-free audit events) + explicit hard rejection of `password`/`keyboard-interactive`/`none`/`hostbased`, `direct-tcpip`, `tcpip-forward`, `x11-req`, `auth-agent-req@openssh.com`, `sftp`, and `exec`. |
| Closeout | `0edb9e8` | Recorded Session H9 SHAs and `234/234` live Postgres/Redis test run. |
| **H037** | `bd87317` | Added `packages/contracts/src/ports.ts` (port allowlist `80, 443, 1024..65535`, private-by-default schemas, deterministic subdomain builder), `listSandboxPorts` in `@hearth/strata-client`/`HearthStrataClient`, `PREVIEW_DOMAIN` env var, and `apps/api/src/routes/ports.ts`. |
| **H038** | `1af08e4` | Added cached `ws@8.23.0` (`+6/-1` lockfile lines) and built `apps/port-proxy/src/server.ts` routing HTTP/1.1 (`Duplex` + `http.request`) and WebSocket upgrades over Strata's binary TCP-over-WS tunnel (private by default, explicit public toggle, wake-on-use hook). |
| **H039** | `4e4a7ff` | Dedicated security commit (R2): `apps/port-proxy/src/security.ts` (strict `Host` validation, duplicate-Host & IP rejection, request cookie stripping, `Set-Cookie` `Domain=`/fixation isolation, SSRF port guard, private WS `Origin` guard, and InMemory/Redis rate limiters with fallback) enabled ON by default. |
| **H040** | *(this commit)* | Added `apps/ssh-gateway/src/security.test.ts` `auth-agent-req@openssh.com` verification, `apps/port-proxy/src/phase-h4-proxy.test.ts`, `apps/api/src/routes/phase-h4-access.test.ts`, and this report. |

## 2. Phase H4 Acceptance Checklist (`AGENTS.hearth.md` §8)

- [x] Wake-on-use WebSocket terminal proxy (`cold -> hydrate -> start -> ready`), single-use 30s Redis ticket, session check, replay rejection (`4401`), and UTF-8 ↔ base64 Strata frame translation.
- [x] SSH key management API allows only `ssh-ed25519` and `ssh-rsa` ≥ 2048 bits, computes canonical OpenSSH SHA-256 fingerprints, enforces duplicate `409` and cross-tenant `404`.
- [x] Pubkey-only `apps/ssh-gateway` (no `sshd` in sandboxes) bridges authenticated PTY I/O + resize to Strata WS and hard-disables `password`, `keyboard-interactive`, `none`, `hostbased`, local/remote forwarding, `x11-req`, `auth-agent-req@openssh.com`, `sftp`, and `exec`, with per-IP/per-fingerprint rate limiting.
- [x] Port discovery merges live Strata ports with persisted `PortRoute` records (private by default, explicit `isPublic` toggle with `port.visibility.changed` audit event).
- [x] `apps/port-proxy` routes HTTP + WS over Strata's binary TCP-over-WS tunnel with strict `Host` validation, Hearth cookie stripping, `Set-Cookie` isolation, SSRF port guard, private WS `Origin` check, and `429` rate limiting.
- [x] `apps/runner` untouched (`git diff main..HEAD -- apps/runner` is empty).
- [x] `apps/api`, `apps/ssh-gateway`, `apps/port-proxy`, and `apps/sync-worker` have zero `dockerode` dependency.
- [x] `.npmrc` remains pinned to `registry=https://registry.npmmirror.com`.
- [x] Full `pnpm build`, `pnpm typecheck`, `pnpm lint`, and `pnpm test` pass on live PostgreSQL 16 & Redis 7.

## 3. Open Notes & Next Phase

- Untracked legacy `docs/program/` (`B002`) remains untouched.
- **Exact next phase:** After human review & merge of `phase/h4-access` into `main`, begin **Phase H5 — Web UI, IDE Integration & Drive Sandboxes Panel** on branch `phase/h5-ui`, starting with **`H041 — feat(web): add Sandboxes Dashboard (create, plan/quota bars, status badges, wake/stop/evict)`**.
