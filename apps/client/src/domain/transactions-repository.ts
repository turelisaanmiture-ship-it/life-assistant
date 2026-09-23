import type {
  BackupAuditLog,
  CreateTransactionInput,
  Transaction,
  TransactionListQuery,
  TransactionSummary
} from "@life-assistant/contracts";

export interface BackupRepositorySnapshot {
  databaseVersion: 1;
  transactions: Transaction[];
  auditLogs: BackupAuditLog[];
}

/** Persistence port. UI and application code never depend on SQLite or IndexedDB. */
export interface TransactionsRepository {
  list(query?: TransactionListQuery): Promise<Transaction[]>;
  summary(query: TransactionListQuery): Promise<TransactionSummary>;
  create(input: CreateTransactionInput): Promise<Transaction>;
  softDelete(id: string): Promise<Transaction>;
  restore(id: string): Promise<Transaction>;
  hardDelete(id: string): Promise<void>;
  emptyTrash(): Promise<number>;
  purgeDeletedBefore(cutoff: string): Promise<number>;
  readBackupSnapshot(): Promise<BackupRepositorySnapshot>;
  restoreBackupSnapshot(snapshot: BackupRepositorySnapshot): Promise<void>;
}
