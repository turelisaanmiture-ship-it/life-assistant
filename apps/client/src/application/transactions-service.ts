import { CreateTransactionInputSchema } from "@life-assistant/contracts";
import { parseAmountCents, type TransactionDraft } from "../domain/ledger.js";
import type { TransactionsRepository } from "../domain/transactions-repository.js";

export class TransactionsService {
  private writes: Promise<unknown> = Promise.resolve();

  constructor(
    private readonly repository: TransactionsRepository,
    private readonly now: () => Date = () => new Date()
  ) {}

  async list() {
    // Wait for pending writes before taking one coherent snapshot.
    await this.writes;
    return this.repository.list({ includeDeleted: true });
  }

  create(draft: TransactionDraft, idempotencyKey: string) {
    const input = CreateTransactionInputSchema.safeParse({
      kind: draft.kind,
      amountCents: parseAmountCents(draft.amount),
      category: draft.category,
      note: draft.note.trim() || null,
      occurredAt: this.now().toISOString(),
      createdBy: "user",
      idempotencyKey
    });
    if (!input.success) throw new Error("请检查分类（1–40 字）和备注（最多 500 字）");
    return this.enqueue(() => this.repository.create(input.data));
  }

  remove(id: string) {
    return this.enqueue(() => this.repository.softDelete(id));
  }

  restore(id: string) {
    return this.enqueue(() => this.repository.restore(id));
  }

  private enqueue<T>(operation: () => Promise<T>): Promise<T> {
    // Native SQLite cannot run overlapping transactions on one connection.
    const result = this.writes.then(operation);
    this.writes = result.catch(() => undefined);
    return result;
  }
}
