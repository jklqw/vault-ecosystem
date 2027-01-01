-- CreateEnum
CREATE TYPE "QuotaState" AS ENUM ('ok', 'warn_80', 'warn_95', 'blocked_100');

-- CreateEnum
CREATE TYPE "AbuseIncidentStatus" AS ENUM ('open', 'warned', 'suspended', 'resolved');

-- CreateTable
CREATE TABLE "plans" (
    "id" TEXT NOT NULL,
    "slug" TEXT NOT NULL,
    "name" TEXT NOT NULL,
    "max_running" INTEGER NOT NULL,
    "max_stored" INTEGER NOT NULL,
    "drive_quota_bytes" BIGINT NOT NULL,
    "ram_mb" INTEGER NOT NULL,
    "cpu_millis" INTEGER NOT NULL,
    "cpu_burst_millis" INTEGER NOT NULL,
    "idle_stop_seconds" INTEGER NOT NULL,
    "allow_always_on" BOOLEAN NOT NULL DEFAULT false,
    "created_at" TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    "updated_at" TIMESTAMP(3) NOT NULL,

    CONSTRAINT "plans_pkey" PRIMARY KEY ("id")
);

-- CreateTable
CREATE TABLE "user_entitlements" (
    "id" TEXT NOT NULL,
    "user_id" TEXT NOT NULL,
    "plan_id" TEXT NOT NULL,
    "override_json" JSONB,
    "quota_state" "QuotaState" NOT NULL DEFAULT 'ok',
    "created_at" TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    "updated_at" TIMESTAMP(3) NOT NULL,

    CONSTRAINT "user_entitlements_pkey" PRIMARY KEY ("id")
);

-- CreateTable
CREATE TABLE "sandbox_records" (
    "id" TEXT NOT NULL,
    "owner_id" TEXT NOT NULL,
    "strata_sandbox_id" TEXT NOT NULL,
    "name" TEXT NOT NULL,
    "username" TEXT NOT NULL,
    "image" TEXT NOT NULL,
    "toolchains_json" JSONB NOT NULL DEFAULT '[]',
    "state" TEXT NOT NULL DEFAULT 'creating',
    "last_activity_at" TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    "drive_folder_id" TEXT,
    "keep_alive" BOOLEAN NOT NULL DEFAULT false,
    "deleted_at" TIMESTAMP(3),
    "created_at" TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    "updated_at" TIMESTAMP(3) NOT NULL,

    CONSTRAINT "sandbox_records_pkey" PRIMARY KEY ("id")
);

-- CreateTable
CREATE TABLE "ssh_public_keys" (
    "id" TEXT NOT NULL,
    "user_id" TEXT NOT NULL,
    "name" TEXT NOT NULL,
    "algorithm" TEXT NOT NULL,
    "public_key" TEXT NOT NULL,
    "fingerprint" TEXT NOT NULL,
    "last_used_at" TIMESTAMP(3),
    "created_at" TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT "ssh_public_keys_pkey" PRIMARY KEY ("id")
);

-- CreateTable
CREATE TABLE "port_routes" (
    "id" TEXT NOT NULL,
    "sandbox_id" TEXT NOT NULL,
    "port" INTEGER NOT NULL,
    "subdomain" TEXT NOT NULL,
    "is_public" BOOLEAN NOT NULL DEFAULT false,
    "created_at" TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT "port_routes_pkey" PRIMARY KEY ("id")
);

-- CreateTable
CREATE TABLE "home_sync_states" (
    "id" TEXT NOT NULL,
    "sandbox_id" TEXT NOT NULL,
    "drive_base_version" TEXT NOT NULL DEFAULT '0',
    "last_hydrated_at" TIMESTAMP(3),
    "last_flushed_at" TIMESTAMP(3),
    "status" TEXT NOT NULL DEFAULT 'idle',
    "last_error" TEXT,
    "updated_at" TIMESTAMP(3) NOT NULL,

    CONSTRAINT "home_sync_states_pkey" PRIMARY KEY ("id")
);

-- CreateTable
CREATE TABLE "quota_alerts" (
    "id" TEXT NOT NULL,
    "user_id" TEXT NOT NULL,
    "threshold_pct" INTEGER NOT NULL,
    "used_bytes" BIGINT NOT NULL,
    "quota_bytes" BIGINT NOT NULL,
    "acknowledged_at" TIMESTAMP(3),
    "created_at" TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT "quota_alerts_pkey" PRIMARY KEY ("id")
);

-- CreateTable
CREATE TABLE "abuse_incidents" (
    "id" TEXT NOT NULL,
    "user_id" TEXT NOT NULL,
    "sandbox_id" TEXT,
    "signal" TEXT NOT NULL,
    "evidence_json" JSONB NOT NULL,
    "throttled" BOOLEAN NOT NULL DEFAULT false,
    "status" "AbuseIncidentStatus" NOT NULL DEFAULT 'open',
    "created_at" TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    "resolved_at" TIMESTAMP(3),

    CONSTRAINT "abuse_incidents_pkey" PRIMARY KEY ("id")
);

-- CreateIndex
CREATE UNIQUE INDEX "plans_slug_key" ON "plans"("slug");

-- CreateIndex
CREATE UNIQUE INDEX "user_entitlements_user_id_key" ON "user_entitlements"("user_id");

-- CreateIndex
CREATE INDEX "user_entitlements_plan_id_idx" ON "user_entitlements"("plan_id");

-- CreateIndex
CREATE UNIQUE INDEX "sandbox_records_strata_sandbox_id_key" ON "sandbox_records"("strata_sandbox_id");

-- CreateIndex
CREATE INDEX "sandbox_records_owner_id_name_idx" ON "sandbox_records"("owner_id", "name");

-- CreateIndex
CREATE INDEX "sandbox_records_owner_id_state_idx" ON "sandbox_records"("owner_id", "state");

-- CreateIndex
CREATE INDEX "sandbox_records_deleted_at_idx" ON "sandbox_records"("deleted_at");

-- CreateIndex
CREATE UNIQUE INDEX "ssh_public_keys_fingerprint_key" ON "ssh_public_keys"("fingerprint");

-- CreateIndex
CREATE INDEX "ssh_public_keys_user_id_created_at_idx" ON "ssh_public_keys"("user_id", "created_at");

-- CreateIndex
CREATE UNIQUE INDEX "port_routes_subdomain_key" ON "port_routes"("subdomain");

-- CreateIndex
CREATE INDEX "port_routes_sandbox_id_created_at_idx" ON "port_routes"("sandbox_id", "created_at");

-- CreateIndex
CREATE UNIQUE INDEX "port_routes_sandbox_id_port_key" ON "port_routes"("sandbox_id", "port");

-- CreateIndex
CREATE UNIQUE INDEX "home_sync_states_sandbox_id_key" ON "home_sync_states"("sandbox_id");

-- CreateIndex
CREATE INDEX "quota_alerts_user_id_created_at_idx" ON "quota_alerts"("user_id", "created_at");

-- CreateIndex
CREATE INDEX "abuse_incidents_user_id_created_at_idx" ON "abuse_incidents"("user_id", "created_at");

-- CreateIndex
CREATE INDEX "abuse_incidents_sandbox_id_created_at_idx" ON "abuse_incidents"("sandbox_id", "created_at");

-- AddForeignKey
ALTER TABLE "user_entitlements" ADD CONSTRAINT "user_entitlements_user_id_fkey" FOREIGN KEY ("user_id") REFERENCES "users"("id") ON DELETE CASCADE ON UPDATE CASCADE;

-- AddForeignKey
ALTER TABLE "user_entitlements" ADD CONSTRAINT "user_entitlements_plan_id_fkey" FOREIGN KEY ("plan_id") REFERENCES "plans"("id") ON DELETE RESTRICT ON UPDATE CASCADE;

-- AddForeignKey
ALTER TABLE "sandbox_records" ADD CONSTRAINT "sandbox_records_owner_id_fkey" FOREIGN KEY ("owner_id") REFERENCES "users"("id") ON DELETE CASCADE ON UPDATE CASCADE;

-- AddForeignKey
ALTER TABLE "ssh_public_keys" ADD CONSTRAINT "ssh_public_keys_user_id_fkey" FOREIGN KEY ("user_id") REFERENCES "users"("id") ON DELETE CASCADE ON UPDATE CASCADE;

-- AddForeignKey
ALTER TABLE "port_routes" ADD CONSTRAINT "port_routes_sandbox_id_fkey" FOREIGN KEY ("sandbox_id") REFERENCES "sandbox_records"("id") ON DELETE CASCADE ON UPDATE CASCADE;

-- AddForeignKey
ALTER TABLE "home_sync_states" ADD CONSTRAINT "home_sync_states_sandbox_id_fkey" FOREIGN KEY ("sandbox_id") REFERENCES "sandbox_records"("id") ON DELETE CASCADE ON UPDATE CASCADE;

-- AddForeignKey
ALTER TABLE "quota_alerts" ADD CONSTRAINT "quota_alerts_user_id_fkey" FOREIGN KEY ("user_id") REFERENCES "users"("id") ON DELETE CASCADE ON UPDATE CASCADE;

-- AddForeignKey
ALTER TABLE "abuse_incidents" ADD CONSTRAINT "abuse_incidents_user_id_fkey" FOREIGN KEY ("user_id") REFERENCES "users"("id") ON DELETE CASCADE ON UPDATE CASCADE;

-- AddForeignKey
ALTER TABLE "abuse_incidents" ADD CONSTRAINT "abuse_incidents_sandbox_id_fkey" FOREIGN KEY ("sandbox_id") REFERENCES "sandbox_records"("id") ON DELETE SET NULL ON UPDATE CASCADE;


-- Enforce unique (owner_id, name) only for non-deleted sandboxes.
CREATE UNIQUE INDEX "sandbox_records_owner_id_name_active_key" ON "sandbox_records"("owner_id", "name") WHERE "deleted_at" IS NULL;
