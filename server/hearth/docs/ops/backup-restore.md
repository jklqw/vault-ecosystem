# Hearth Backup, Restore & Key Rotation Guide (`v0.1.0`)

## 1. What Must Be Backed Up Together

| Component | Data | Tool / Path | Notes |
|---|---|---|---|
| **PostgreSQL 16** | Users, sessions, plans, entitlements, `SandboxRecord`, `SshPublicKey`, `PortRoute`, `HomeSyncState`, `QuotaAlert`, `AbuseIncident`, `AuditEvent` | `pg_dump -Fc` | Source of truth for ownership, entitlements, and sync cursor versions. |
| **Drive DB + `sandbox_home`** | Folder metadata, `sandbox_home` locks, `SandboxHomeSyncVersion`, `SandboxHomeChange`, Home file contents | Drive DB dump + file storage snapshot | Must stay consistent with `HomeSyncState.driveBaseVersion` in Hearth DB. |
| **Drive `sandbox_blobs`** | Opaque encrypted Strata checkpoint/system-diff blobs | Object/filesystem snapshot of `sandbox_blobs/` | Encrypted at rest by Strata using keys derived via Contract A.2. |
| **Redis 7** | Transient wake/sync locks, terminal tickets, `hearth:hook-delivery:*` replay keys | AOF enabled (`--appendonly yes`) | Ephemeral operational state; loss after restart is recoverable, though a brief replay window opens for hook IDs. |
| **Secrets** | `DRIVE_KEY_DERIVATION_MASTER_KEY`, `SESSION_SECRET`, `STRATA_CONTRACT_TOKEN`, `STRATA_HOOK_SECRET`, `DRIVE_SERVICE_TOKEN` | External secret manager / offline encrypted vault | **Never** store in git or alongside unencrypted backups. |

## 2. Backup Procedure

1. **PostgreSQL (Hearth):**
   ```bash
   pg_dump --format=custom --no-owner --file="hearth-$(date -u +%Y%m%dT%H%M%SZ).dump" "$DATABASE_URL"
   ```
   Verify archive readability:
   ```bash
   pg_restore --list hearth-*.dump > /dev/null
   ```
2. **Drive (`sandbox_blobs` + `sandbox_home`):**
   - For consistent point-in-time backups, quiesce active `post_stop` flushes or snapshot Drive's storage volume together with Drive's database.
   - Replicate encrypted `sandbox_blobs/` off-host with checksum verification.
3. **Retention:** Keep daily snapshots for 30 days and monthly snapshots for 12 months. Periodically test restores in an isolated staging environment.

## 3. Restore Procedure

1. Stop `web`, `ssh-gateway`, `port-proxy`, `sync-worker`, and `api` to prevent writes during restore.
2. Restore PostgreSQL:
   ```bash
   pg_restore --clean --if-exists --no-owner --dbname="$DATABASE_URL" hearth-<timestamp>.dump
   ```
3. Restore Drive database, `sandbox_home/`, and `sandbox_blobs/` from the matching timestamp snapshot.
4. Run schema migrations (`pnpm db:migrate`) if restoring onto a newer release binary.
5. Start services in runbook order: `postgres/redis → stratad → Drive → api → web / sync-worker / ssh-gateway / port-proxy → Caddy`.
6. Verify:
   - `GET /readyz` returns `200` with `postgres: "ok"`, `redis: "ok"`, `strata: "ok"`.
   - `GET /api/v1/usage` returns accurate totals for a smoke-test user.
   - Wake a test sandbox (`pre_start` hydrate succeeds) and verify `sandbox_home` contents.

## 4. Key Rotation Notes

| Secret | Rotation Impact | Procedure |
|---|---|---|
| `DRIVE_KEY_DERIVATION_MASTER_KEY` | **HIGH — breaking for existing encrypted blobs if replaced in-place.** | Do **not** overwrite without versioning support (`key_version` bump) and re-encrypting or keeping prior master key versions accessible for decryption. Losing this key permanently destroys encrypted `sandbox_blobs`. |
| `SESSION_SECRET` | Invalidates existing CSRF tokens (users re-login or refresh CSRF). | Rotate during maintenance window and restart `api`. |
| `STRATA_CONTRACT_TOKEN` | Interrupts A.1/A.2 calls until both sides match. | Update `stratad` and `api` together; verify `GET /readyz` and a smoke checkpoint. |
| `STRATA_HOOK_SECRET` | Rejects A.3 hooks (`401`) until both sides match. | Update `stratad` and `api` together; test `pre_start`/`post_stop` delivery. |
| `DRIVE_SERVICE_TOKEN` | Interrupts Drive bridge and `sync-worker`. | Update Drive, `api`, and `sync-worker` together; verify `GET /v1/blobs:usage`. |
| `METRICS_TOKEN` | Causes `401` on Prometheus scrapes until updated. | Update Hearth services and Prometheus scrape config together. |

## 5. Disaster Recovery Checklist

- [ ] Latest Hearth PostgreSQL dump verified with `pg_restore --list`.
- [ ] Matching Drive DB + `sandbox_home` + `sandbox_blobs` snapshot located.
- [ ] `DRIVE_KEY_DERIVATION_MASTER_KEY` retrieved from offline secret store.
- [ ] Restore performed on isolated host; `/readyz` green across all 4 Hearth services.
- [ ] Cross-tenant, SSH key, and private-port checks pass before reopening public edge traffic.
