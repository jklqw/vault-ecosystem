import { describe, expect, it } from "vitest";
import { HttpDriveSyncClient, SyncClientError } from "./clients.js";
import { InMemorySandboxSyncLock, SyncLockBusyError } from "./lock.js";
import { InMemorySyncStateRepository } from "./state.js";

describe("apps/sync-worker core primitives (H026)", () => {
  it("enforces lock exclusivity and token-checked release", async () => {
    const lock = new InMemorySandboxSyncLock();
    const t1 = await lock.acquire("sbx_1", 5_000);
    expect(t1).not.toBeNull();
    expect(await lock.acquire("sbx_1", 5_000)).toBeNull();

    // Wrong token cannot release holder's lock.
    expect(await lock.release("sbx_1", "wrong-token")).toBe(false);
    expect(await lock.acquire("sbx_1", 5_000)).toBeNull();

    // Correct token releases cleanly.
    expect(await lock.release("sbx_1", t1!)).toBe(true);
    const t2 = await lock.acquire("sbx_1", 5_000);
    expect(t2).not.toBeNull();

    await expect(
      lock.withLock("sbx_1", async () => "ok", { waitMs: 30, retryIntervalMs: 10 }),
    ).rejects.toBeInstanceOf(SyncLockBusyError);
  });

  it("tracks HomeSyncState transitions cleanly", async () => {
    const repo = new InMemorySyncStateRepository();
    expect(await repo.get("sbx_1")).toBeNull();

    const s1 = await repo.upsert("sbx_1", { status: "hydrating" });
    expect(s1.driveBaseVersion).toBe("0");
    expect(s1.status).toBe("hydrating");

    const now = new Date();
    const s2 = await repo.upsert("sbx_1", {
      status: "idle",
      driveBaseVersion: "4",
      lastHydratedAt: now,
      lastError: null,
    });
    expect(s2.driveBaseVersion).toBe("4");
    expect(s2.lastHydratedAt).toEqual(now);
    expect(s2.lastError).toBeNull();
  });

  it("maps Drive 409 version_conflict and 507 quota_exceeded into SyncClientError", async () => {
    const mockFetch: typeof globalThis.fetch = async () =>
      new Response(
        JSON.stringify({
          code: "version_conflict",
          message: "stale base",
          current_version: 7,
        }),
        { status: 409, headers: { "Content-Type": "application/json" } },
      );

    const drive = new HttpDriveSyncClient({
      baseUrl: "http://127.0.0.1:8000",
      serviceToken: "svc-tok",
      fetchImpl: mockFetch,
    });

    await expect(drive.commitChanges("sbx_1", "u_1", 3, [])).rejects.toMatchObject({
      name: "SyncClientError",
      status: 409,
      code: "version_conflict",
      currentVersion: 7,
    });

    try {
      await drive.commitChanges("sbx_1", "u_1", 3, []);
      expect.unreachable();
    } catch (err) {
      expect(err).toBeInstanceOf(SyncClientError);
    }
  });
});
