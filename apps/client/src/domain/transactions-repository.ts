import type {
  BackupAuditLog,
  CreateLifeNoteInput,
  CreateTransactionInput,
  LifeNote,
  LifeNoteListQuery,
  Transaction,
  TransactionListQuery,
  TransactionSummary,
  UpdateLifeNoteInput
} from "@life-assistant/contracts";

export type BackupRepositorySnapshot =
  | {
      databaseVersion: 1;
      transactions: Transaction[];
      auditLogs: BackupAuditLog[];
    }
  | {
      databaseVersion: 2;
      transactions: Transaction[];
      notes: LifeNote[];
      auditLogs: BackupAuditLog[];
    };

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
  listNotes(query?: LifeNoteListQuery): Promise<LifeNote[]>;
  createNote(input: CreateLifeNoteInput): Promise<LifeNote>;
  updateNote(id: string, input: UpdateLifeNoteInput): Promise<LifeNote>;
  softDeleteNote(id: string): Promise<LifeNote>;
  restoreNote(id: string): Promise<LifeNote>;
  hardDeleteNote(id: string): Promise<void>;
  readBackupSnapshot(): Promise<BackupRepositorySnapshot>;
  restoreBackupSnapshot(snapshot: BackupRepositorySnapshot): Promise<void>;
}
