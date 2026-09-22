import "fake-indexeddb/auto";
import { describe, expect, it } from "vitest";
import { IndexedDbTransactionsStore } from "./indexeddb-transactions-store.js";

describe("IndexedDbTransactionsStore", () => {
  it("persists, deduplicates, summarizes, deletes and restores locally", async () => {
    const store = new IndexedDbTransactionsStore();
    await store.initialize();

    const input = {
      kind: "expense" as const,
      amountCents: 1800,
      category: "餐饮",
      note: "离线测试",
      occurredAt: "2026-09-21T12:00:00.000Z",
      createdBy: "user" as const,
      idempotencyKey: "indexeddb-test-key"
    };
    const created = await store.create(input);
    const duplicate = await store.create(input);

    expect(duplicate.id).toBe(created.id);
    expect(await store.summary({
      from: "2026-09-21T00:00:00.000Z",
      to: "2026-09-22T00:00:00.000Z",
      includeDeleted: false
    })).toEqual({ incomeCents: 0, expenseCents: 1800, balanceCents: -1800 });

    await store.softDelete(created.id);
    expect(await store.list()).toHaveLength(0);

    await store.restore(created.id);
    const reopened = new IndexedDbTransactionsStore();
    await reopened.initialize();
    expect(await reopened.list()).toHaveLength(1);
  });
});
