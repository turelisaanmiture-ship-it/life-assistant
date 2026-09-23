import {
  BackupAuditLogSchema,
  TransactionSchema,
  type CreateTransactionInput,
  type Transaction,
  type TransactionListQuery,
  type TransactionSummary
} from "@life-assistant/contracts";
import {
  createTransactionRecord,
  selectTransactions,
  summarizeTransactions
} from "./transaction-record.js";
import type { TransactionsStore } from "./transactions-store.js";
import type { BackupRepositorySnapshot } from "../domain/transactions-repository.js";

const DATABASE_NAME = "life-assistant";
const DATABASE_VERSION = 1;
const TRANSACTIONS_STORE = "transactions";
const AUDIT_STORE = "audit_logs";

type AuditAction = "create" | "soft_delete" | "restore";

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

  async readBackupSnapshot(): Promise<BackupRepositorySnapshot> {
    const database = this.getDatabase();
    const transaction = database.transaction([TRANSACTIONS_STORE, AUDIT_STORE], "readonly");
    const transactionRequest = transaction.objectStore(TRANSACTIONS_STORE).getAll();
    const auditRequest = transaction.objectStore(AUDIT_STORE).getAll();
    const [transactionRows, auditRows] = await Promise.all([
      requestResult(transactionRequest),
      requestResult(auditRequest)
    ]);
    await transactionDone(transaction);
    return {
      databaseVersion: 1,
      transactions: transactionRows.map((row) => TransactionSchema.parse(row)),
      auditLogs: auditRows.map((row) => BackupAuditLogSchema.parse(row))
    };
  }

  async restoreBackupSnapshot(snapshot: BackupRepositorySnapshot): Promise<void> {
    if (snapshot.databaseVersion !== DATABASE_VERSION) {
      throw new Error("当前版本无法恢复这个数据库版本");
    }
    const transactions = snapshot.transactions.map((row) => TransactionSchema.parse(row));
    const audits = snapshot.auditLogs.map((row) => BackupAuditLogSchema.parse(row));
    const database = this.getDatabase();
    const transaction = database.transaction([TRANSACTIONS_STORE, AUDIT_STORE], "readwrite");
    const records = transaction.objectStore(TRANSACTIONS_STORE);
    const auditStore = transaction.objectStore(AUDIT_STORE);
    const requests: IDBRequest[] = [records.clear(), auditStore.clear()];
    for (const row of transactions) requests.push(records.add(row));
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
    action: Exclude<AuditAction, "create">,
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

  private audit(action: AuditAction, after: Transaction, before: Transaction | null) {
    return {
      id: crypto.randomUUID(),
      action,
      targetType: "transaction",
      targetId: after.id,
      before,
      after,
      createdAt: new Date().toISOString()
    };
  }

  private async purge(matches: (row: Transaction) => boolean): Promise<number> {
    const database = this.getDatabase();
    const transaction = database.transaction([TRANSACTIONS_STORE, AUDIT_STORE], "readwrite");
    const records = transaction.objectStore(TRANSACTIONS_STORE);
    const rows = (await requestResult(records.getAll())).map((row) => TransactionSchema.parse(row));
    const ids = new Set(rows.filter(matches).map((row) => row.id));
    for (const id of ids) await requestResult(records.delete(id));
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
