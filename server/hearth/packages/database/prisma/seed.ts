// Idempotent seed: ensures the 4 canonical Hearth plans (Start, Plus, Pro, Max)
// and the local demonstration user (with default Start entitlement) exist.
import { randomBytes } from "node:crypto";
import { createRequire } from "node:module";
import { PrismaClient } from "@prisma/client";

const require = createRequire(import.meta.url);
const argon2 = require("../../../apps/api/node_modules/argon2") as {
  argon2id: number;
  hash: (
    plain: string,
    opts: { type: number; memoryCost: number; timeCost: number; parallelism: number },
  ) => Promise<string>;
};

async function hashSeedPassword(password: string): Promise<string> {
  return argon2.hash(password, {
    type: argon2.argon2id,
    memoryCost: 65536,
    timeCost: 3,
    parallelism: 1,
  });
}

const GIB = 1024n * 1024n * 1024n;

export const SEED_PLANS = [
  {
    slug: "start",
    name: "Start",
    maxRunning: 1,
    maxStored: 3,
    driveQuotaBytes: 2n * GIB,
    ramMb: 1024,
    cpuMillis: 500,
    cpuBurstMillis: 1000,
    idleStopSeconds: 1800,
    allowAlwaysOn: false,
  },
  {
    slug: "plus",
    name: "Plus",
    maxRunning: 2,
    maxStored: 6,
    driveQuotaBytes: 10n * GIB,
    ramMb: 2048,
    cpuMillis: 1000,
    cpuBurstMillis: 2000,
    idleStopSeconds: 7200,
    allowAlwaysOn: false,
  },
  {
    slug: "pro",
    name: "Pro",
    maxRunning: 4,
    maxStored: 15,
    driveQuotaBytes: 50n * GIB,
    ramMb: 4096,
    cpuMillis: 2000,
    cpuBurstMillis: 4000,
    idleStopSeconds: 28800,
    allowAlwaysOn: false,
  },
  {
    slug: "max",
    name: "Max",
    maxRunning: 10,
    maxStored: 50,
    driveQuotaBytes: 250n * GIB,
    ramMb: 8192,
    cpuMillis: 4000,
    cpuBurstMillis: 8000,
    idleStopSeconds: 0,
    allowAlwaysOn: true,
  },
] as const;

const prisma = new PrismaClient();

async function main() {
  let startPlanId = "";
  for (const plan of SEED_PLANS) {
    const saved = await prisma.plan.upsert({
      where: { slug: plan.slug },
      update: {
        name: plan.name,
        maxRunning: plan.maxRunning,
        maxStored: plan.maxStored,
        driveQuotaBytes: plan.driveQuotaBytes,
        ramMb: plan.ramMb,
        cpuMillis: plan.cpuMillis,
        cpuBurstMillis: plan.cpuBurstMillis,
        idleStopSeconds: plan.idleStopSeconds,
        allowAlwaysOn: plan.allowAlwaysOn,
      },
      create: { ...plan },
    });
    if (saved.slug === "start") {
      startPlanId = saved.id;
    }
  }
  console.log(`seeded ${SEED_PLANS.length} plans (start/plus/pro/max)`);

  const email = "demo@webide.local";
  const emailNorm = email.toLowerCase();
  // Generate a valid Argon2id hash (never store placeholder "!locked").
  // Uses HEARTH_DEMO_PASSWORD when provided for local dev, otherwise random 48B entropy.
  const demoPasswordHash = await hashSeedPassword(
    process.env.HEARTH_DEMO_PASSWORD?.trim() || randomBytes(48).toString("base64url"),
  );
  const demoUser = await prisma.user.upsert({
    where: { emailNorm },
    update: {},
    create: {
      email,
      emailNorm,
      passwordHash: demoPasswordHash,
      displayName: "Demo User",
    },
  });

  await prisma.userEntitlement.upsert({
    where: { userId: demoUser.id },
    update: {},
    create: {
      userId: demoUser.id,
      planId: startPlanId,
      quotaState: "ok",
    },
  });
  console.log("ensured demo user has default start entitlement");

  // Optional owner bootstrap via HEARTH_OWNER_EMAIL (never hardcode credentials).
  let catalogOwnerId = demoUser.id;
  const ownerEmailRaw = process.env.HEARTH_OWNER_EMAIL?.trim() ?? "";
  if (ownerEmailRaw) {
    const ownerEmailNorm = ownerEmailRaw.toLowerCase();
    const ownerPasswordHash = await hashSeedPassword(
      process.env.HEARTH_OWNER_PASSWORD?.trim() || randomBytes(48).toString("base64url"),
    );
    const ownerUser = await prisma.user.upsert({
      where: { emailNorm: ownerEmailNorm },
      update: { role: "OWNER" },
      create: {
        email: ownerEmailRaw,
        emailNorm: ownerEmailNorm,
        passwordHash: ownerPasswordHash,
        displayName: "Platform Owner",
        role: "OWNER",
      },
    });
    catalogOwnerId = ownerUser.id;
    await prisma.userEntitlement.upsert({
      where: { userId: ownerUser.id },
      update: {},
      create: {
        userId: ownerUser.id,
        planId: startPlanId,
        quotaState: "ok",
      },
    });
    console.log(`bootstrapped OWNER role for ${ownerEmailNorm}`);
  }

  // Idempotently seed built-in Base OS catalog metadata (H065).
  const baseTemplate = await prisma.template.upsert({
    where: { slug: "ubuntu-24-04" },
    update: {
      name: "Ubuntu 24.04 LTS",
      baseOs: "ubuntu-24.04",
      visibility: "GLOBAL",
      status: "PUBLISHED",
    },
    create: {
      slug: "ubuntu-24-04",
      name: "Ubuntu 24.04 LTS",
      description: "Official Hearth base OS image built on Ubuntu 24.04 LTS (noble).",
      baseOs: "ubuntu-24.04",
      ownerId: catalogOwnerId,
      visibility: "GLOBAL",
      status: "PUBLISHED",
    },
  });
  await prisma.templateVersion.upsert({
    where: {
      templateId_version: {
        templateId: baseTemplate.id,
        version: "1.0.1",
      },
    },
    update: {
      strataImageRef: "ubuntu-24.04@1.0.1",
      status: "PUBLISHED",
    },
    create: {
      templateId: baseTemplate.id,
      version: "1.0.1",
      strataImageId: "builtin_ubuntu_24_04_1_0_1",
      strataImageRef: "ubuntu-24.04@1.0.1",
      digestSha256: "sha256:builtin-ubuntu-24.04-1.0.1",
      sizeBytes: 0n,
      changelog: "Built-in Ubuntu 24.04 LTS base image.",
      status: "PUBLISHED",
      createdById: catalogOwnerId,
    },
  });
  console.log("ensured built-in base OS template catalog (ubuntu-24-04@1.0.1)");
}

main()
  .catch((e) => {
    console.error(e);
    process.exit(1);
  })
  .finally(() => prisma.$disconnect());
