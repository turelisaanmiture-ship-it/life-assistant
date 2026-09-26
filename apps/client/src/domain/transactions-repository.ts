import type {
  BackupAuditLog,
  CreateLifeNoteInput,
  CreateLifeTaskInput,
  CreateTransactionInput,
  CreateWeightRecordInput,
  LifeNote,
  LifeNoteListQuery,
  LifeTask,
  LifeTaskListQuery,
  Transaction,
  TransactionListQuery,
  TransactionSummary,
  UpdateLifeNoteInput,
  UpdateLifeTaskInput,
  UpdateWeightRecordInput,
  WeightRecord,
  WeightRecordListQuery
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
    }
  | {
      databaseVersion: 3;
      transactions: Transaction[];
      notes: LifeNote[];
      tasks: LifeTask[];
      auditLogs: BackupAuditLog[];
    }
  | {
      databaseVersion: 4;
      transactions: Transaction[];
      notes: LifeNote[];
      tasks: LifeTask[];
      weights: WeightRecord[];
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
  listTasks(query?: LifeTaskListQuery): Promise<LifeTask[]>;
  createTask(input: CreateLifeTaskInput): Promise<LifeTask>;
  updateTask(id: string, input: UpdateLifeTaskInput): Promise<LifeTask>;
  completeTask(id: string): Promise<LifeTask>;
  reopenTask(id: string): Promise<LifeTask>;
  softDeleteTask(id: string): Promise<LifeTask>;
  restoreTask(id: string): Promise<LifeTask>;
  hardDeleteTask(id: string): Promise<void>;
  listWeights(query?: WeightRecordListQuery): Promise<WeightRecord[]>;
  createWeight(input: CreateWeightRecordInput): Promise<WeightRecord>;
  updateWeight(id: string, input: UpdateWeightRecordInput): Promise<WeightRecord>;
  softDeleteWeight(id: string): Promise<WeightRecord>;
  restoreWeight(id: string): Promise<WeightRecord>;
  hardDeleteWeight(id: string): Promise<void>;
  readBackupSnapshot(): Promise<BackupRepositorySnapshot>;
  restoreBackupSnapshot(snapshot: BackupRepositorySnapshot): Promise<void>;
}
