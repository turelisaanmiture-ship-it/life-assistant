import {
  CreateTransactionInputSchema,
  TransactionSchema,
  type CreateTransactionInput,
  type Transaction,
  type TransactionListQuery,
  type TransactionSummary
} from "@life-assistant/contracts";

export const LOCAL_USER_ID = "00000000-0000-4000-8000-000000000001";

export function createTransactionRecord(
  input: CreateTransactionInput,
  now = new Date().toISOString()
): Transaction {
  const parsed = CreateTransactionInputSchema.parse(input);
  return TransactionSchema.parse({
    id: crypto.randomUUID(),
    userId: LOCAL_USER_ID,
    ...parsed,
    createdAt: now,
    updatedAt: now,
    deletedAt: null
  });
}

export function selectTransactions(
  rows: Transaction[],
  query: TransactionListQuery
): Transaction[] {
  return rows
    .filter((row) => query.includeDeleted || row.deletedAt === null)
    .filter((row) => !query.from || row.occurredAt >= query.from)
    .filter((row) => !query.to || row.occurredAt < query.to)
    .sort((left, right) => right.occurredAt.localeCompare(left.occurredAt));
}

export function summarizeTransactions(rows: Transaction[]): TransactionSummary {
  const summary = rows.reduce<TransactionSummary>(
    (current, row) => {
      if (row.kind === "income") current.incomeCents += row.amountCents;
      else current.expenseCents += row.amountCents;
      current.balanceCents = current.incomeCents - current.expenseCents;
      return current;
    },
    { incomeCents: 0, expenseCents: 0, balanceCents: 0 }
  );
  return summary;
}
