import { describe, expect, it, vi } from "vitest";
import { StrataClient, type StrataEvent } from "@hearth/strata-client";
import {
  StrataEventConsumer,
  computeBackoffMs,
  dispatchStrataEvent,
  type StrataEventPublisher,
  type StrataEventRepository,
} from "./strata-events.js";

function createMockRepo(): StrataEventRepository {
  return {
    updateSandboxState: vi.fn(async () => {}),
    recordOOMEvent: vi.fn(async () => {}),
    recordQuotaThreshold: vi.fn(async () => {}),
    createAbuseIncident: vi.fn(async () => {}),
  };
}

function createMockPublisher(): StrataEventPublisher {
  return {
    publish: vi.fn(async () => {}),
  };
}

describe("computeBackoffMs", () => {
  it("grows exponentially, caps at maxMs, and applies bounded jitter", () => {
    expect(computeBackoffMs(0, 100, 1000, () => 0)).toBe(50);
    expect(computeBackoffMs(0, 100, 1000, () => 1)).toBe(100);
    expect(computeBackoffMs(2, 100, 1000, () => 1)).toBe(400);
    expect(computeBackoffMs(10, 100, 1000, () => 1)).toBe(1000);
    expect(computeBackoffMs(10, 100, 1000, () => 0)).toBe(500);
  });
});

describe("dispatchStrataEvent", () => {
  it("dispatches all 4 Hearth-tracked Strata event types", async () => {
    const repo = createMockRepo();
    const pub = createMockPublisher();

    await dispatchStrataEvent(
      {
        id: "ev-1",
        type: "sandbox.state_changed",
        sandbox_id: "sbx_1",
        payload: { state: "running" },
      },
      repo,
      pub,
    );
    expect(repo.updateSandboxState).toHaveBeenCalledWith(
      "sbx_1",
      "running",
      expect.objectContaining({ id: "ev-1" }),
    );
    expect(pub.publish).toHaveBeenCalledWith("sandbox:sbx_1", expect.stringContaining("running"));

    await dispatchStrataEvent(
      {
        id: "ev-2",
        type: "sandbox.oom",
        sandbox_id: "sbx_1",
        payload: { oom_kill_count: 1 },
      },
      repo,
      pub,
    );
    expect(repo.recordOOMEvent).toHaveBeenCalledWith("sbx_1", expect.objectContaining({ id: "ev-2" }));

    await dispatchStrataEvent(
      {
        id: "ev-3",
        type: "quota.disk_threshold",
        owner_id: "user_1",
        payload: { threshold_pct: 95 },
      },
      repo,
      pub,
    );
    expect(repo.recordQuotaThreshold).toHaveBeenCalledWith(
      "user_1",
      expect.objectContaining({ id: "ev-3" }),
    );
    expect(pub.publish).toHaveBeenCalledWith("quota:user_1", expect.stringContaining("95"));

    await dispatchStrataEvent(
      {
        id: "ev-4",
        type: "abuse.suspect",
        owner_id: "user_1",
        sandbox_id: "sbx_1",
        payload: { signal: "crypto_mining", throttled: true, evidence: { cpu_pct: 99 } },
      },
      repo,
      pub,
    );
    expect(repo.createAbuseIncident).toHaveBeenCalledWith({
      ownerId: "user_1",
      strataSandboxId: "sbx_1",
      signal: "crypto_mining",
      evidence: { cpu_pct: 99 },
      throttled: true,
    });
    expect(pub.publish).toHaveBeenCalledWith("abuse:user_1", expect.stringContaining("crypto_mining"));
  });
});

describe("StrataEventConsumer", () => {
  it("parses SSE id frames, resumes with Last-Event-ID, deduplicates, and stops cleanly on abort", async () => {
    const seenLastIds: Array<string | undefined> = [];
    let callCount = 0;

    const encoder = new TextEncoder();
    const mockFetch: typeof globalThis.fetch = async (_url, init) => {
      callCount += 1;
      const headers = (init?.headers ?? {}) as Record<string, string>;
      seenLastIds.push(headers["Last-Event-ID"]);

      if (callCount === 1) {
        const body = new ReadableStream<Uint8Array>({
          start(controller) {
            controller.enqueue(encoder.encode(": heartbeat\n\n"));
            controller.enqueue(
              encoder.encode(
                'id: 1\ndata: {"type":"sandbox.state_changed","sandbox_id":"sbx_1","payload":{"state":"starting"}}\n\n',
              ),
            );
            // Simulate dropped connection after event 1.
            controller.close();
          },
        });
        return new Response(body, { status: 200, headers: { "Content-Type": "text/event-stream" } });
      }

      const body = new ReadableStream<Uint8Array>({
        start(controller) {
          // Include duplicate id 1 plus new id 2.
          controller.enqueue(
            encoder.encode(
              'id: 1\ndata: {"type":"sandbox.state_changed","sandbox_id":"sbx_1","payload":{"state":"starting"}}\r\n\r\n',
            ),
          );
          controller.enqueue(
            encoder.encode(
              'id: 2\ndata: {"type":"sandbox.state_changed","sandbox_id":"sbx_1","payload":{"state":"running"}}\r\n\r\n',
            ),
          );
        },
        cancel() {
          // Cleanly cancelled on AbortSignal.
        },
      });
      return new Response(body, { status: 200, headers: { "Content-Type": "text/event-stream" } });
    };

    const client = new StrataClient({ baseUrl: "http://127.0.0.1:8080", fetch: mockFetch });
    const repo = createMockRepo();
    const pub = createMockPublisher();
    const persistedIds: string[] = [];

    const consumer = new StrataEventConsumer({
      client,
      repo,
      publisher: pub,
      backoffBaseMs: 5,
      backoffMaxMs: 20,
      jitterFn: () => 0.5,
      onEventId: (id) => {
        persistedIds.push(id);
      },
    });

    const controller = new AbortController();
    consumer.start(controller.signal);

    await vi.waitFor(
      () => {
        expect(persistedIds).toEqual(["1", "2"]);
      },
      { timeout: 2_000 },
    );

    controller.abort();
    await consumer.stop();

    expect(consumer.isRunning()).toBe(false);
    expect(seenLastIds).toEqual([undefined, "1"]);
    expect(repo.updateSandboxState).toHaveBeenCalledTimes(2);
    expect(consumer.getLastEventId()).toBe("2");
  });

  it("recovers from thrown stream errors and exits promptly when stopped during backoff", async () => {
    let attempts = 0;
    const client = {
      streamEvents(): AsyncGenerator<StrataEvent> {
        attempts += 1;
        return {
          async next() {
            throw new Error("network reset");
          },
          async return() {
            return { done: true as const, value: undefined };
          },
          async throw(err: unknown) {
            throw err;
          },
          [Symbol.asyncIterator]() {
            return this;
          },
        } as AsyncGenerator<StrataEvent>;
      },
    };

    const consumer = new StrataEventConsumer({
      client,
      repo: createMockRepo(),
      publisher: createMockPublisher(),
      backoffBaseMs: 10_000,
      backoffMaxMs: 10_000,
    });

    consumer.start();
    await vi.waitFor(() => expect(attempts).toBe(1), { timeout: 1_000 });

    const stopStart = Date.now();
    await consumer.stop();
    expect(Date.now() - stopStart).toBeLessThan(500);
    expect(consumer.isRunning()).toBe(false);
  });
});
