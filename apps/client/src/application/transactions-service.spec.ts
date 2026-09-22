import { describe, expect, it, vi } from "vitest";
import { TransactionsService } from "./transactions-service.js";
import type { TransactionsRepository } from "../domain/transactions-repository.js";
import type { Transaction } from "@life-assistant/contracts";

const draft = { kind: "expense" as const, amount: "0.29", category: " 餐饮 ", note: " 午饭 " };
function repository() {
  return {
    list: vi.fn(async () => []),
    summary: vi.fn(),
    create: vi.fn(async (input) => input as Transaction),
    softDelete: vi.fn(),
    restore: vi.fn(),
    hardDelete: vi.fn(async () => undefined),
    emptyTrash: vi.fn(async () => 0),
    purgeDeletedBefore: vi.fn(async () => 0)
  } satisfies TransactionsRepository;
}

describe("TransactionsService", () => {
  it("validates and normalizes manual commands at the application boundary", async () => {
    const store = repository();
    const service = new TransactionsService(store, () => new Date("2026-09-22T12:00:00Z"));
    await service.create(draft, "test-command-key");
    expect(store.create).toHaveBeenCalledWith({
      kind: "expense", amountCents: 29, category: "餐饮", note: "午饭",
      occurredAt: "2026-09-22T12:00:00.000Z", createdBy: "user", idempotencyKey: "test-command-key"
    });
    expect(() => service.create({ ...draft, amount: "1.001" }, "test-command-key")).toThrow();
    expect(() => service.create({ ...draft, category: " " }, "test-command-key")).toThrow();
    expect(store.create).toHaveBeenCalledTimes(1);
  });

  it("serializes writes and allows the next command after a failed one", async () => {
    const store = repository();
    let release!: () => void;
    const pending = new Promise<void>((resolve) => { release = resolve; });
    store.softDelete.mockImplementation(async () => { await pending; throw new Error("write failed"); });
    store.restore.mockResolvedValue({ id: "restored" });
    const service = new TransactionsService(store);
    const first = service.remove("first").catch((error: Error) => error.message);
    const second = service.restore("second");
    await Promise.resolve();
    expect(store.restore).not.toHaveBeenCalled();
    release();
    expect(await first).toBe("write failed");
    await second;
    expect(store.restore).toHaveBeenCalledWith("second");
  });

  it("waits for queued writes and lists deleted records in the same snapshot", async () => {
    const store = repository();
    const service = new TransactionsService(store);
    const write = service.create(draft, "test-command-key");
    const read = service.list();
    await write;
    await read;
    expect(store.list).toHaveBeenCalledWith({ includeDeleted: true });
    expect(store.summary).not.toHaveBeenCalled();
  });

  it("uses one serialized boundary for irreversible deletion and timed cleanup", async () => {
    const store = repository();
    store.emptyTrash.mockResolvedValue(3);
    store.purgeDeletedBefore.mockResolvedValue(2);
    const service = new TransactionsService(store, () => new Date("2026-09-22T12:00:00.000Z"));
    await service.hardDelete("deleted-row");
    expect(store.hardDelete).toHaveBeenCalledWith("deleted-row");
    await expect(service.emptyTrash()).resolves.toBe(3);
    await expect(service.purgeExpired(30)).resolves.toBe(2);
    expect(store.purgeDeletedBefore).toHaveBeenCalledWith("2026-08-23T12:00:00.000Z");
    await expect(service.purgeExpired(null)).resolves.toBe(0);
    expect(store.purgeDeletedBefore).toHaveBeenCalledTimes(1);
  });
});
