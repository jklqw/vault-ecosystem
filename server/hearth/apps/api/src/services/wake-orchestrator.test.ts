import { randomUUID } from "node:crypto";
import { describe, expect, it, vi } from "vitest";
import type { PrismaClient, SandboxRecord } from "@prisma/client";
import { PLAN_BY_SLUG } from "@ide/contracts";
import type { HearthStrataClient } from "./strata-client.js";
import { ensureSandboxRunning, type WakeLock } from "./wake-orchestrator.js";

function makeInMemoryLock(): WakeLock & { keys: Map<string, string>; published: string[] } {
  const keys = new Map<string, string>();
  const published: string[] = [];
  return {
    keys,
    published,
    async acquire(key: string) {
      if (keys.has(key)) return null;
      const tok = randomUUID();
      keys.set(key, tok);
      return tok;
    },
    async release(key: string, token: string) {
      if (keys.get(key) === token) {
        keys.delete(key);
      }
    },
    async publishReady(channel: string) {
      published.push(channel);
    },
  };
}

function makeRecord(overrides: Partial<SandboxRecord> = {}): SandboxRecord {
  const now = new Date();
  return {
    id: "rec_1",
    ownerId: "u_alice",
    strataSandboxId: "sbx_1",
    name: "dev-box",
    username: "alice",
    image: "ubuntu:24.04",
    toolchainsJson: [],
    state: "cold",
    lastActivityAt: now,
    driveFolderId: null,
    keepAlive: false,
    deletedAt: null,
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
}

function makePrisma(records: Map<string, SandboxRecord>): PrismaClient {
  return {
    sandboxRecord: {
      findFirst: vi.fn(async ({ where }: { where: { id: string; ownerId: string } }) => {
        const r = records.get(where.id);
        return r && r.ownerId === where.ownerId && r.deletedAt === null ? r : null;
      }),
      findMany: vi.fn(
        async ({
          where,
        }: {
          where: { ownerId: string; id?: { not?: string }; state?: { in?: string[] } };
        }) =>
          [...records.values()].filter(
            (r) =>
              r.ownerId === where.ownerId &&
              r.deletedAt === null &&
              (where.id?.not === undefined || r.id !== where.id.not) &&
              (where.state?.in === undefined || where.state.in.includes(r.state)),
          ),
      ),
      update: vi.fn(async ({ where, data }: { where: { id: string }; data: { state: string } }) => {
        const cur = records.get(where.id)!;
        const next = { ...cur, state: data.state, lastActivityAt: new Date(), updatedAt: new Date() };
        records.set(where.id, next);
        return next;
      }),
    },
    auditEvent: {
      create: vi.fn(async () => ({})),
    },
  } as unknown as PrismaClient;
}

describe("ensureSandboxRunning (H021 — wake-on-use orchestrator)", () => {
  it("wakes cold sandbox once across 5 concurrent callers (single-flight)", async () => {
    const records = new Map<string, SandboxRecord>([["rec_1", makeRecord({ state: "cold" })]]);
    const lock = makeInMemoryLock();
    const prisma = makePrisma(records);
    let remoteState = "cold";

    const hydrateSandbox = vi.fn(async () => {
      await new Promise((r) => setTimeout(r, 40));
      remoteState = "stopped";
      return { state: remoteState };
    });
    const startSandbox = vi.fn(async () => {
      await new Promise((r) => setTimeout(r, 40));
      remoteState = "running";
      return { state: remoteState };
    });
    const getSandbox = vi.fn(async () => ({ state: remoteState }));

    const strata = { hydrateSandbox, startSandbox, getSandbox } as unknown as HearthStrataClient;
    const deps = {
      prisma,
      strata,
      lock,
      loadEntitlement: async () => ({ plan: PLAN_BY_SLUG.start }),
      pollIntervalMs: 10,
      maxWaitMs: 3_000,
    };

    const results = await Promise.all(
      Array.from({ length: 5 }, () =>
        ensureSandboxRunning(deps, { userId: "u_alice", sandboxId: "rec_1" }),
      ),
    );

    expect(hydrateSandbox).toHaveBeenCalledTimes(1);
    expect(startSandbox).toHaveBeenCalledTimes(1);
    expect(results.every((r) => r.record.state === "running")).toBe(true);
    expect(results.filter((r) => r.role === "leader")).toHaveLength(1);
    expect(results.filter((r) => r.role === "follower")).toHaveLength(4);
    expect(lock.keys.size).toBe(0);
    expect(lock.published).toEqual(["sandbox:sbx_1"]);
  });

  it("resumes paused sandbox, short-circuits already running, and enforces maxRunning", async () => {
    const recPaused = makeRecord({ id: "rec_p", state: "paused" });
    const records = new Map<string, SandboxRecord>([["rec_p", recPaused]]);
    const lock = makeInMemoryLock();
    const resumeSandbox = vi.fn(async () => ({ state: "running" }));
    const strata = { resumeSandbox } as unknown as HearthStrataClient;

    const deps = {
      prisma: makePrisma(records),
      strata,
      lock,
      loadEntitlement: async () => ({ plan: PLAN_BY_SLUG.start }),
    };

    const res = await ensureSandboxRunning(deps, { userId: "u_alice", sandboxId: "rec_p" });
    expect(res.role).toBe("resumed");
    expect(res.record.state).toBe("running");
    expect(resumeSandbox).toHaveBeenCalledTimes(1);

    const again = await ensureSandboxRunning(deps, { userId: "u_alice", sandboxId: "rec_p" });
    expect(again.role).toBe("already_running");
    expect(resumeSandbox).toHaveBeenCalledTimes(1);

    // Another cold sandbox blocked by Start plan maxRunning=1.
    records.set("rec_2", makeRecord({ id: "rec_2", strataSandboxId: "sbx_2", state: "cold" }));
    await expect(
      ensureSandboxRunning(deps, { userId: "u_alice", sandboxId: "rec_2" }),
    ).rejects.toMatchObject({ statusCode: 403, code: "plan_limit_exceeded" });
  });

  it("releases lock cleanly on leader failure and returns 404 for foreign owner", async () => {
    const records = new Map<string, SandboxRecord>([["rec_1", makeRecord({ state: "cold" })]]);
    const lock = makeInMemoryLock();
    const strata = {
      hydrateSandbox: vi.fn(async () => {
        throw new Error("hydrate boom");
      }),
    } as unknown as HearthStrataClient;

    const deps = {
      prisma: makePrisma(records),
      strata,
      lock,
      loadEntitlement: async () => ({ plan: PLAN_BY_SLUG.start }),
    };

    await expect(
      ensureSandboxRunning(deps, { userId: "u_bob", sandboxId: "rec_1" }),
    ).rejects.toMatchObject({ statusCode: 404 });

    await expect(
      ensureSandboxRunning(deps, { userId: "u_alice", sandboxId: "rec_1" }),
    ).rejects.toThrow("hydrate boom");
    expect(lock.keys.size).toBe(0);
  });
});
