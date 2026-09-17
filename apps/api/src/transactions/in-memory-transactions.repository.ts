import { Injectable } from "@nestjs/common";
import { randomUUID } from "node:crypto";
import type { ParsedCreateTransactionInput, Transaction, TransactionListQuery, UpdateTransactionInput } from "@life-assistant/contracts";
import type { TransactionsRepository } from "./transactions.repository.js";

@Injectable()
export class InMemoryTransactionsRepository implements TransactionsRepository {
  private readonly rows = new Map<string, Transaction>();

  async create(userId: string, input: ParsedCreateTransactionInput): Promise<Transaction> {
    const now = new Date().toISOString();
    const row: Transaction = {
      id: randomUUID(),
      userId,
      kind: input.kind,
      amountCents: input.amountCents,
      category: input.category,
      note: input.note,
      occurredAt: input.occurredAt,
      createdBy: input.createdBy,
      idempotencyKey: input.idempotencyKey,
      createdAt: now,
      updatedAt: now,
      deletedAt: null
    };
    this.rows.set(row.id, row);
    return structuredClone(row);
  }

  async findById(userId: string, id: string): Promise<Transaction | null> {
    const row = this.rows.get(id);
    return row?.userId === userId ? structuredClone(row) : null;
  }

  async findByIdempotencyKey(userId: string, key: string): Promise<Transaction | null> {
    const row = [...this.rows.values()].find(
      (candidate) => candidate.userId === userId && candidate.idempotencyKey === key
    );
    return row ? structuredClone(row) : null;
  }

  async list(userId: string, query: TransactionListQuery): Promise<Transaction[]> {
    return [...this.rows.values()]
      .filter((row) => row.userId === userId)
      .filter((row) => query.includeDeleted || row.deletedAt === null)
      .filter((row) => !query.from || row.occurredAt >= query.from)
      .filter((row) => !query.to || row.occurredAt < query.to)
      .sort((left, right) => right.occurredAt.localeCompare(left.occurredAt))
      .map((row) => structuredClone(row));
  }

  async update(userId: string, id: string, input: UpdateTransactionInput): Promise<Transaction | null> {
    const existing = this.rows.get(id);
    if (!existing || existing.userId !== userId || existing.deletedAt !== null) return null;
    const updated: Transaction = {
      ...existing,
      kind: input.kind ?? existing.kind,
      amountCents: input.amountCents ?? existing.amountCents,
      category: input.category ?? existing.category,
      note: input.note !== undefined ? input.note : existing.note,
      occurredAt: input.occurredAt ?? existing.occurredAt,
      updatedAt: new Date().toISOString()
    };
    this.rows.set(id, updated);
    return structuredClone(updated);
  }

  async softDelete(userId: string, id: string): Promise<Transaction | null> {
    const existing = this.rows.get(id);
    if (!existing || existing.userId !== userId || existing.deletedAt !== null) return null;
    const now = new Date().toISOString();
    const updated = { ...existing, deletedAt: now, updatedAt: now };
    this.rows.set(id, updated);
    return structuredClone(updated);
  }

  async restore(userId: string, id: string): Promise<Transaction | null> {
    const existing = this.rows.get(id);
    if (!existing || existing.userId !== userId || existing.deletedAt === null) return null;
    const updated = { ...existing, deletedAt: null, updatedAt: new Date().toISOString() };
    this.rows.set(id, updated);
    return structuredClone(updated);
  }
}
