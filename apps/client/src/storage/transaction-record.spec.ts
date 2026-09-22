import { describe, expect, it } from "vitest";
import { createTransactionRecord, selectTransactions, summarizeTransactions } from "./transaction-record.js";

describe("local transaction records", () => {
  it("creates a validated local record", () => {
    const row = createTransactionRecord({
      kind: "expense",
      amountCents: 1800,
      category: "餐饮",
      occurredAt: "2026-09-21T12:00:00.000Z",
      idempotencyKey: "local-test-key"
    }, "2026-09-21T13:00:00.000Z");

    expect(row.amountCents).toBe(1800);
    expect(row.note).toBeNull();
    expect(row.deletedAt).toBeNull();
  });

  it("filters deleted and out-of-range records before summarizing", () => {
    const income = createTransactionRecord({
      kind: "income",
      amountCents: 10_000,
      category: "工资",
      occurredAt: "2026-09-21T08:00:00.000Z"
    });
    const expense = createTransactionRecord({
      kind: "expense",
      amountCents: 1800,
      category: "餐饮",
      occurredAt: "2026-09-21T12:00:00.000Z"
    });
    const deleted = { ...expense, id: crypto.randomUUID(), deletedAt: "2026-09-21T13:00:00.000Z" };

    const selected = selectTransactions([income, expense, deleted], {
      from: "2026-09-21T00:00:00.000Z",
      to: "2026-09-22T00:00:00.000Z",
      includeDeleted: false
    });

    expect(selected).toHaveLength(2);
    expect(summarizeTransactions(selected)).toEqual({
      incomeCents: 10_000,
      expenseCents: 1800,
      balanceCents: 8200
    });
  });
});
