import { describe, expect, it } from "vitest";
import type { Transaction } from "@life-assistant/contracts";
import { ledgerView, localDayRange, parseAmountCents, searchTransactions } from "./ledger.js";

describe("parseAmountCents", () => {
  it.each([["0.01", 1], ["18", 1800], ["1.1", 110], ["0.29", 29], [" 12.34 ", 1234], ["999999999.99", 99999999999]])(
    "converts %s to exact integer cents", (input, cents) => expect(parseAmountCents(input as string)).toBe(cents)
  );
  it.each(["", "0", "0.00", "-1", "1.001", "1e3", "Infinity", "NaN", "1,000", "1000000000", "abc"])(
    "rejects invalid amount %s", (input) => expect(() => parseAmountCents(input)).toThrow()
  );
});

function row(overrides: Partial<Transaction> = {}): Transaction {
  return {
    id: "00000000-0000-4000-8000-000000000001", userId: "00000000-0000-4000-8000-000000000002",
    kind: "expense", amountCents: 100, category: "餐饮", note: "Coffee",
    occurredAt: new Date(2026, 8, 22, 12).toISOString(), createdBy: "user", idempotencyKey: null,
    createdAt: "2026-09-22T00:00:00Z", updatedAt: "2026-09-22T00:00:00Z", deletedAt: null,
    ...overrides
  };
}

describe("ledgerView", () => {
  it("uses local midnight and excludes the next midnight and soft-deleted records", () => {
    const now = new Date(2026, 8, 22, 23, 59);
    const range = localDayRange(now);
    const view = ledgerView([
      row({ occurredAt: range.from }),
      row({ amountCents: 250, kind: "income" }),
      row({ occurredAt: range.to }),
      row({ deletedAt: now.toISOString() })
    ], now);
    expect(view.summary).toEqual({ incomeCents: 250, expenseCents: 100, balanceCents: 150 });
    expect(view.active).toHaveLength(3);
    expect(view.deleted).toHaveLength(1);
    expect(ledgerView([row({ occurredAt: range.to })], new Date(2026, 8, 23)).today).toHaveLength(1);
  });

  it("ends at the next calendar midnight, including DST transition days", () => {
    for (const day of [new Date(2026, 2, 8, 12), new Date(2026, 10, 1, 12)]) {
      const range = localDayRange(day);
      const start = new Date(range.from);
      const end = new Date(range.to);
      expect(start.getHours()).toBe(0);
      expect(end.getHours()).toBe(0);
      expect(end.getDate()).toBe(start.getDate() + 1);
      expect(end.getTime() - start.getTime()).toBe(
        86_400_000 + (end.getTimezoneOffset() - start.getTimezoneOffset()) * 60_000
      );
    }
  });

  it("searches categories and notes, without exposing unrelated fields", () => {
    const rows = [row(), row({ category: "交通", note: null })];
    expect(searchTransactions(rows, " coffee ")).toEqual([rows[0]]);
    expect(searchTransactions(rows, "交通")).toEqual([rows[1]]);
    expect(searchTransactions(rows, "00000000")).toEqual([]);
    expect(searchTransactions(rows, "")).toEqual(rows);
  });
});
