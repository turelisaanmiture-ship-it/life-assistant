import type { ParsedCreateTransactionInput, Transaction, TransactionListQuery, UpdateTransactionInput } from "@life-assistant/contracts";

export const TRANSACTIONS_REPOSITORY = Symbol("TRANSACTIONS_REPOSITORY");

export interface TransactionsRepository {
  create(userId: string, input: ParsedCreateTransactionInput): Promise<Transaction>;
  findById(userId: string, id: string): Promise<Transaction | null>;
  findByIdempotencyKey(userId: string, key: string): Promise<Transaction | null>;
  list(userId: string, query: TransactionListQuery): Promise<Transaction[]>;
  update(userId: string, id: string, input: UpdateTransactionInput): Promise<Transaction | null>;
  softDelete(userId: string, id: string): Promise<Transaction | null>;
  restore(userId: string, id: string): Promise<Transaction | null>;
}
