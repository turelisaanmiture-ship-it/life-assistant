import { describe, expect, it } from "vitest";
import { CreateTransactionInputSchema, TransactionListQuerySchema } from "../src/index.js";

describe("transaction contracts", () => {
  it("normalizes nullable fields", () => {
    const value = CreateTransactionInputSchema.parse({
      kind: "expense",
      amountCents: 1800,
      category: "餐饮",
      occurredAt: "2026-09-17T12:00:00+08:00"
    });

    expect(value.note).toBeNull();
    expect(value.idempotencyKey).toBeNull();
    expect(value.createdBy).toBe("user");
  });

  it("rejects non-positive money values", () => {
    const result = CreateTransactionInputSchema.safeParse({
      kind: "expense",
      amountCents: 0,
      category: "餐饮",
      occurredAt: "2026-09-17T12:00:00+08:00"
    });

    expect(result.success).toBe(false);
  });

  it("rejects an inverted date range", () => {
    const result = TransactionListQuerySchema.safeParse({
      from: "2026-09-18T00:00:00+08:00",
      to: "2026-09-17T00:00:00+08:00"
    });

    expect(result.success).toBe(false);
  });
});
