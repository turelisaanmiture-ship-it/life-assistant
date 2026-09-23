import {
  BackupAuditLogSchema,
  LifeNoteSchema,
  TransactionSchema,
  UpdateLifeNoteInputSchema,
  type CreateLifeNoteInput,
  type CreateTransactionInput,
  type LifeNote,
  type LifeNoteListQuery,
  type Transaction,
  type TransactionListQuery,
  type TransactionSummary,
  type UpdateLifeNoteInput
} from "@life-assistant/contracts";
import {
  createTransactionRecord,
  selectTransactions,
  summarizeTransactions
} from "./transaction-record.js";
import { createLifeNoteRecord, selectLifeNotes } from "./note-record.js";
import type { TransactionsStore } from "./transactions-store.js";
import type { BackupRepositorySnapshot } from "../domain/transactions-repository.js";

const DATABASE_NAME = "life-assistant";
const DATABASE_VERSION = 2;
const TRANSACTIONS_STORE = "transactions";
const NOTES_STORE = "notes";
const AUDIT_STORE = "audit_logs";

type AuditAction = "create" | "update" | "soft_delete" | "restore";
type AuditedRecord = Transaction | LifeNote;

function requestResult<T>(request: IDBRequest<T>): Promise<T> {
  return new Promise((resolve, reject) => {
    request.onsuccess = () => resolve(request.result);
    request.onerror = () => reject(request.error ?? new Error("本地数据库操作失败"));
  });
}

function transactionDone(transaction: IDBTransaction): Promise<void> {
  return new Promise((resolve, reject) => {
    transaction.oncomplete = () => resolve();
    transaction.onerror = () => reject(transaction.error ?? new Error("本地数据库事务失败"));
    transaction.onabort = () => reject(transaction.error ?? new Error("本地数据库事务已取消"));
  });
}

export class IndexedDbTransactionsStore implements TransactionsStore {
  private database?: IDBDatabase;

  async initialize(): Promise<void> {
    if (this.database) return;
    const request = indexedDB.open(DATABASE_NAME, DATABASE_VERSION);
    request.onupgradeneeded = () => {
      const database = request.result;
      if (!database.objectStoreNames.contains(TRANSACTIONS_STORE)) {
        const store = database.createObjectStore(TRANSACTIONS_STORE, { keyPath: "id" });
        store.createIndex("idempotency_key", "idempotencyKey", { unique: true });
        store.createIndex("occurred_at", "occurredAt");
      }
      if (!database.objectStoreNames.contains(AUDIT_STORE)) {
        database.createObjectStore(AUDIT_STORE, { keyPath: "id" });
      }
      if (!database.objectStoreNames.contains(NOTES_STORE)) {
        const store = database.createObjectStore(NOTES_STORE, { keyPath: "id" });
        store.createIndex("idempotency_key", "idempotencyKey", { unique: true });
        store.createIndex("occurred_at", "occurredAt");
      }
    };
    this.database = await requestResult(request);
  }

  async list(query: TransactionListQuery = { includeDeleted: false }): Promise<Transaction[]> {
    const database = this.getDatabase();
    const transaction = database.transaction(TRANSACTIONS_STORE, "readonly");
    const rows = await requestResult(transaction.objectStore(TRANSACTIONS_STORE).getAll());
    await transactionDone(transaction);
    return selectTransactions(rows.map((row) => TransactionSchema.parse(row)), query);
  }

  async summary(query: TransactionListQuery): Promise<TransactionSummary> {
    return summarizeTransactions(await this.list(query));
  }

  async create(input: CreateTransactionInput): Promise<Transaction> {
    const database = this.getDatabase();
    const transaction = database.transaction([TRANSACTIONS_STORE, AUDIT_STORE], "readwrite");
    const records = transaction.objectStore(TRANSACTIONS_STORE);
    const parsed = createTransactionRecord(input);

    if (parsed.idempotencyKey) {
      const existing = await requestResult(records.index("idempotency_key").get(parsed.idempotencyKey));
      if (existing) {
        transaction.abort();
        return TransactionSchema.parse(existing);
      }
    }

    await requestResult(records.add(parsed));
    await requestResult(transaction.objectStore(AUDIT_STORE).add(this.audit("create", parsed, null)));
    await transactionDone(transaction);
    return parsed;
  }

  async softDelete(id: string): Promise<Transaction> {
    return this.changeDeletedAt(id, "soft_delete", new Date().toISOString());
  }

  async restore(id: string): Promise<Transaction> {
    return this.changeDeletedAt(id, "restore", null);
  }

  async hardDelete(id: string): Promise<void> {
    const database = this.getDatabase();
    const transaction = database.transaction([TRANSACTIONS_STORE, AUDIT_STORE], "readwrite");
    const records = transaction.objectStore(TRANSACTIONS_STORE);
    const currentValue = await requestResult(records.get(id));
    if (!currentValue) {
      transaction.abort();
      throw new Error("记录不存在");
    }
    const current = TransactionSchema.parse(currentValue);
    if (!current.deletedAt) {
      transaction.abort();
      throw new Error("只能彻底删除回收站中的记录");
    }
    await requestResult(records.delete(id));
    await this.deleteAudits(transaction.objectStore(AUDIT_STORE), new Set([id]));
    await transactionDone(transaction);
  }

  async emptyTrash(): Promise<number> {
    return this.purge((row) => row.deletedAt !== null);
  }

  async purgeDeletedBefore(cutoff: string): Promise<number> {
    return this.purge((row) => row.deletedAt !== null && row.deletedAt <= cutoff);
  }

  async listNotes(query: LifeNoteListQuery = { includeDeleted: false }): Promise<LifeNote[]> {
    const database = this.getDatabase();
    const transaction = database.transaction(NOTES_STORE, "readonly");
    const rows = await requestResult(transaction.objectStore(NOTES_STORE).getAll());
    await transactionDone(transaction);
    return selectLifeNotes(rows.map((row) => LifeNoteSchema.parse(row)), query);
  }

  async createNote(input: CreateLifeNoteInput): Promise<LifeNote> {
    const database = this.getDatabase();
    const transaction = database.transaction([NOTES_STORE, AUDIT_STORE], "readwrite");
    const records = transaction.objectStore(NOTES_STORE);
    const parsed = createLifeNoteRecord(input);
    if (parsed.idempotencyKey) {
      const existing = await requestResult(records.index("idempotency_key").get(parsed.idempotencyKey));
      if (existing) {
        transaction.abort();
        return LifeNoteSchema.parse(existing);
      }
    }
    await requestResult(records.add(parsed));
    await requestResult(transaction.objectStore(AUDIT_STORE).add(this.audit("create", parsed, null)));
    await transactionDone(transaction);
    return parsed;
  }

  async updateNote(id: string, input: UpdateLifeNoteInput): Promise<LifeNote> {
    const parsed = UpdateLifeNoteInputSchema.parse(input);
    const database = this.getDatabase();
    const transaction = database.transaction([NOTES_STORE, AUDIT_STORE], "readwrite");
    const records = transaction.objectStore(NOTES_STORE);
    const currentValue = await requestResult(records.get(id));
    if (!currentValue) {
      transaction.abort();
      throw new Error("随手记不存在");
    }
    const before = LifeNoteSchema.parse(currentValue);
    if (before.deletedAt) {
      transaction.abort();
      throw new Error("回收站中的随手记不能编辑");
    }
    const after = LifeNoteSchema.parse({ ...before, ...parsed, updatedAt: new Date().toISOString() });
    await requestResult(records.put(after));
    await requestResult(transaction.objectStore(AUDIT_STORE).add(this.audit("update", after, before)));
    await transactionDone(transaction);
    return after;
  }

  async softDeleteNote(id: string): Promise<LifeNote> {
    return this.changeNoteDeletedAt(id, "soft_delete", new Date().toISOString());
  }

  async restoreNote(id: string): Promise<LifeNote> {
    return this.changeNoteDeletedAt(id, "restore", null);
  }

  async hardDeleteNote(id: string): Promise<void> {
    const database = this.getDatabase();
    const transaction = database.transaction([NOTES_STORE, AUDIT_STORE], "readwrite");
    const records = transaction.objectStore(NOTES_STORE);
    const currentValue = await requestResult(records.get(id));
    if (!currentValue) {
      transaction.abort();
      throw new Error("随手记不存在");
    }
    const current = LifeNoteSchema.parse(currentValue);
    if (!current.deletedAt) {
      transaction.abort();
      throw new Error("只能彻底删除回收站中的随手记");
    }
    await requestResult(records.delete(id));
    await this.deleteAudits(transaction.objectStore(AUDIT_STORE), new Set([id]));
    await transactionDone(transaction);
  }

  async readBackupSnapshot(): Promise<BackupRepositorySnapshot> {
    const database = this.getDatabase();
    const transaction = database.transaction([TRANSACTIONS_STORE, NOTES_STORE, AUDIT_STORE], "readonly");
    const transactionRequest = transaction.objectStore(TRANSACTIONS_STORE).getAll();
    const noteRequest = transaction.objectStore(NOTES_STORE).getAll();
    const auditRequest = transaction.objectStore(AUDIT_STORE).getAll();
    const [transactionRows, noteRows, auditRows] = await Promise.all([
      requestResult(transactionRequest),
      requestResult(noteRequest),
      requestResult(auditRequest)
    ]);
    await transactionDone(transaction);
    return {
      databaseVersion: 2,
      transactions: transactionRows.map((row) => TransactionSchema.parse(row)),
      notes: noteRows.map((row) => LifeNoteSchema.parse(row)),
      auditLogs: auditRows.map((row) => BackupAuditLogSchema.parse(row))
    };
  }

  async restoreBackupSnapshot(snapshot: BackupRepositorySnapshot): Promise<void> {
    if (snapshot.databaseVersion !== 1 && snapshot.databaseVersion !== DATABASE_VERSION) {
      throw new Error("当前版本无法恢复这个数据库版本");
    }
    const transactions = snapshot.transactions.map((row) => TransactionSchema.parse(row));
    const notes = (snapshot.databaseVersion === 2 ? snapshot.notes : [])
      .map((row) => LifeNoteSchema.parse(row));
    const audits = snapshot.auditLogs.map((row) => BackupAuditLogSchema.parse(row));
    const database = this.getDatabase();
    const transaction = database.transaction([TRANSACTIONS_STORE, NOTES_STORE, AUDIT_STORE], "readwrite");
    const records = transaction.objectStore(TRANSACTIONS_STORE);
    const notesStore = transaction.objectStore(NOTES_STORE);
    const auditStore = transaction.objectStore(AUDIT_STORE);
    const requests: IDBRequest[] = [records.clear(), notesStore.clear(), auditStore.clear()];
    for (const row of transactions) requests.push(records.add(row));
    for (const row of notes) requests.push(notesStore.add(row));
    for (const row of audits) requests.push(auditStore.add(row));
    const done = transactionDone(transaction);
    try {
      await Promise.all(requests.map((request) => requestResult(request)));
      await done;
    } catch (error) {
      await done.catch(() => undefined);
      throw error;
    }
  }

  private async changeDeletedAt(
    id: string,
    action: "soft_delete" | "restore",
    deletedAt: string | null
  ): Promise<Transaction> {
    const database = this.getDatabase();
    const transaction = database.transaction([TRANSACTIONS_STORE, AUDIT_STORE], "readwrite");
    const records = transaction.objectStore(TRANSACTIONS_STORE);
    const currentValue = await requestResult(records.get(id));
    if (!currentValue) {
      transaction.abort();
      throw new Error("记录不存在");
    }

    const before = TransactionSchema.parse(currentValue);
    if ((action === "soft_delete" && before.deletedAt) || (action === "restore" && !before.deletedAt)) {
      transaction.abort();
      throw new Error(action === "soft_delete" ? "记录已经删除" : "记录不在回收站");
    }

    const after = TransactionSchema.parse({
      ...before,
      deletedAt,
      updatedAt: new Date().toISOString()
    });
    await requestResult(records.put(after));
    await requestResult(transaction.objectStore(AUDIT_STORE).add(this.audit(action, after, before)));
    await transactionDone(transaction);
    return after;
  }

  private async changeNoteDeletedAt(
    id: string,
    action: "soft_delete" | "restore",
    deletedAt: string | null
  ): Promise<LifeNote> {
    const database = this.getDatabase();
    const transaction = database.transaction([NOTES_STORE, AUDIT_STORE], "readwrite");
    const records = transaction.objectStore(NOTES_STORE);
    const currentValue = await requestResult(records.get(id));
    if (!currentValue) {
      transaction.abort();
      throw new Error("随手记不存在");
    }
    const before = LifeNoteSchema.parse(currentValue);
    if ((action === "soft_delete" && before.deletedAt) || (action === "restore" && !before.deletedAt)) {
      transaction.abort();
      throw new Error(action === "soft_delete" ? "随手记已经删除" : "随手记不在回收站");
    }
    const after = LifeNoteSchema.parse({ ...before, deletedAt, updatedAt: new Date().toISOString() });
    await requestResult(records.put(after));
    await requestResult(transaction.objectStore(AUDIT_STORE).add(this.audit(action, after, before)));
    await transactionDone(transaction);
    return after;
  }

  private audit(action: AuditAction, after: AuditedRecord, before: AuditedRecord | null) {
    return {
      id: crypto.randomUUID(),
      action,
      targetType: "amountCents" in after ? "transaction" : "note",
      targetId: after.id,
      before,
      after,
      createdAt: new Date().toISOString()
    };
  }

  private async purge(matches: (row: { deletedAt: string | null }) => boolean): Promise<number> {
    const database = this.getDatabase();
    const transaction = database.transaction([TRANSACTIONS_STORE, NOTES_STORE, AUDIT_STORE], "readwrite");
    const records = transaction.objectStore(TRANSACTIONS_STORE);
    const notes = transaction.objectStore(NOTES_STORE);
    const rows = (await requestResult(records.getAll())).map((row) => TransactionSchema.parse(row));
    const noteRows = (await requestResult(notes.getAll())).map((row) => LifeNoteSchema.parse(row));
    const transactionIds = new Set(rows.filter(matches).map((row) => row.id));
    const noteIds = new Set(noteRows.filter(matches).map((row) => row.id));
    const ids = new Set([...transactionIds, ...noteIds]);
    for (const id of transactionIds) await requestResult(records.delete(id));
    for (const id of noteIds) await requestResult(notes.delete(id));
    await this.deleteAudits(transaction.objectStore(AUDIT_STORE), ids);
    await transactionDone(transaction);
    return ids.size;
  }

  private async deleteAudits(audits: IDBObjectStore, targetIds: Set<string>): Promise<void> {
    if (!targetIds.size) return;
    const rows = await requestResult(audits.getAll());
    for (const row of rows as Array<{ id: string; targetId?: string }>) {
      if (row.targetId && targetIds.has(row.targetId)) await requestResult(audits.delete(row.id));
    }
  }

  private getDatabase(): IDBDatabase {
    if (!this.database) throw new Error("本地数据库尚未初始化");
    return this.database;
  }
}
