import { beforeEach, describe, expect, it } from "vitest";
import { AuditService } from "../audit/audit.service.js";
import { InMemoryTransactionsRepository } from "./in-memory-transactions.repository.js";
import { TransactionsService } from "./transactions.service.js";

const userId = "00000000-0000-4000-8000-000000000001";
const otherUserId = "00000000-0000-4000-8000-000000000002";

describe("TransactionsService", () => {
  let repository: InMemoryTransactionsRepository;
  let audit: AuditService;
  let service: TransactionsService;

  beforeEach(() => {
    repository = new InMemoryTransactionsRepository();
    audit = new AuditService();
    service = new TransactionsService(repository, audit);
  });

  it("creates once for the same idempotency key", async () => {
    const input = {
      kind: "expense",
      amountCents: 1800,
      category: "餐饮",
      occurredAt: "2026-09-17T12:00:00+08:00",
      idempotencyKey: "lunch-20260917"
    };
    const first = await service.create(userId, input);
    const second = await service.create(userId, input);

    expect(second.id).toBe(first.id);
    expect(audit.listForUser(userId)).toHaveLength(1);
  });

  it("calculates a date-range summary", async () => {
    await service.create(userId, { kind: "income", amountCents: 10000, category: "其他", occurredAt: "2026-09-17T09:00:00+08:00" });
    await service.create(userId, { kind: "expense", amountCents: 1800, category: "餐饮", occurredAt: "2026-09-17T12:00:00+08:00" });

    await expect(service.summary(userId, {
      from: "2026-09-17T00:00:00+08:00",
      to: "2026-09-18T00:00:00+08:00"
    })).resolves.toEqual({ incomeCents: 10000, expenseCents: 1800, balanceCents: 8200 });
  });

  it("soft deletes and restores without exposing another user's data", async () => {
    const created = await service.create(userId, { kind: "expense", amountCents: 500, category: "交通", occurredAt: "2026-09-17T08:00:00+08:00" });
    await service.softDelete(userId, created.id);

    await expect(service.list(userId, {})).resolves.toHaveLength(0);
    await expect(service.list(otherUserId, { includeDeleted: true })).resolves.toHaveLength(0);

    await service.restore(userId, created.id);
    await expect(service.list(userId, {})).resolves.toHaveLength(1);
  });
});
