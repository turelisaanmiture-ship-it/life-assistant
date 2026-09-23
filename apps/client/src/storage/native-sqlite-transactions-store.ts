import {
  BackupAuditLogSchema,
  LifeNoteSchema,
  TransactionSchema,
  UpdateLifeNoteInputSchema,
  type BackupAuditLog,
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
  CapacitorSQLite,
  SQLiteConnection,
  type SQLiteDBConnection
} from "@capacitor-community/sqlite";
import {
  createTransactionRecord,
  LOCAL_USER_ID,
  summarizeTransactions
} from "./transaction-record.js";
import { createLifeNoteRecord } from "./note-record.js";
import type { TransactionsStore } from "./transactions-store.js";
import type { BackupRepositorySnapshot } from "../domain/transactions-repository.js";

const DATABASE_NAME = "life_assistant";
const DATABASE_VERSION = 2;

type TransactionRow = {
  id: string;
  kind: "expense" | "income";
  amount_cents: number | string;
  category: string;
  note: string | null;
  occurred_at: string;
  created_by: "user" | "agent";
  idempotency_key: string | null;
  created_at: string;
  updated_at: string;
  deleted_at: string | null;
};

type AuditRow = {
  id: string;
  action: "create" | "update" | "soft_delete" | "restore";
  target_type: "transaction" | "note";
  target_id: string;
  before_json: string | null;
  after_json: string | null;
  created_at: string;
};

type NoteRow = {
  id: string;
  kind: "life" | "diary" | "work" | "memo";
  content: string;
  tags_json: string;
  occurred_at: string;
  created_by: "user" | "agent";
  idempotency_key: string | null;
  created_at: string;
  updated_at: string;
  deleted_at: string | null;
};
type AuditedRecord = Transaction | LifeNote;

const CREATE_V1_AUDIT_TABLE = `CREATE TABLE IF NOT EXISTS audit_logs (
  id TEXT PRIMARY KEY NOT NULL,
  action TEXT NOT NULL CHECK (action IN ('create', 'soft_delete', 'restore')),
  target_type TEXT NOT NULL,
  target_id TEXT NOT NULL,
  before_json TEXT,
  after_json TEXT,
  created_at TEXT NOT NULL
)`;

const CREATE_NOTES_TABLE = `CREATE TABLE IF NOT EXISTS notes (
  id TEXT PRIMARY KEY NOT NULL,
  kind TEXT NOT NULL CHECK (kind IN ('life', 'diary', 'work', 'memo')),
  content TEXT NOT NULL CHECK (length(content) BETWEEN 1 AND 5000),
  tags_json TEXT NOT NULL,
  occurred_at TEXT NOT NULL,
  created_by TEXT NOT NULL CHECK (created_by IN ('user', 'agent')),
  idempotency_key TEXT UNIQUE,
  created_at TEXT NOT NULL,
  updated_at TEXT NOT NULL,
  deleted_at TEXT
)`;

const CREATE_AUDIT_TABLE = `CREATE TABLE IF NOT EXISTS audit_logs (
  id TEXT PRIMARY KEY NOT NULL,
  action TEXT NOT NULL CHECK (action IN ('create', 'update', 'soft_delete', 'restore')),
  target_type TEXT NOT NULL CHECK (target_type IN ('transaction', 'note')),
  target_id TEXT NOT NULL,
  before_json TEXT,
  after_json TEXT,
  created_at TEXT NOT NULL
)`;

const UPGRADE_TO_V2 = [
  CREATE_NOTES_TABLE,
  "CREATE INDEX IF NOT EXISTS notes_occurred_at_idx ON notes(occurred_at DESC) WHERE deleted_at IS NULL",
  CREATE_V1_AUDIT_TABLE,
  "ALTER TABLE audit_logs RENAME TO audit_logs_v1",
  CREATE_AUDIT_TABLE,
  `INSERT INTO audit_logs (id, action, target_type, target_id, before_json, after_json, created_at)
   SELECT id, action, target_type, target_id, before_json, after_json, created_at FROM audit_logs_v1`,
  "DROP TABLE audit_logs_v1"
];

const SCHEMA = `
  CREATE TABLE IF NOT EXISTS transactions (
    id TEXT PRIMARY KEY NOT NULL,
    kind TEXT NOT NULL CHECK (kind IN ('expense', 'income')),
    amount_cents INTEGER NOT NULL CHECK (amount_cents > 0),
    category TEXT NOT NULL CHECK (length(category) BETWEEN 1 AND 40),
    note TEXT CHECK (note IS NULL OR length(note) <= 500),
    occurred_at TEXT NOT NULL,
    created_by TEXT NOT NULL CHECK (created_by IN ('user', 'agent')),
    idempotency_key TEXT UNIQUE,
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL,
    deleted_at TEXT
  );
  CREATE INDEX IF NOT EXISTS transactions_occurred_at_idx
    ON transactions(occurred_at DESC) WHERE deleted_at IS NULL;
  ${CREATE_NOTES_TABLE};
  CREATE INDEX IF NOT EXISTS notes_occurred_at_idx
    ON notes(occurred_at DESC) WHERE deleted_at IS NULL;
  ${CREATE_AUDIT_TABLE};
  PRAGMA user_version = 2;
`;

export class NativeSqliteTransactionsStore implements TransactionsStore {
  private connection?: SQLiteDBConnection;

  async initialize(): Promise<void> {
    if (this.connection) return;
    const sqlite = new SQLiteConnection(CapacitorSQLite);
    const secret = await sqlite.isSecretStored();
    if (!secret.result) await sqlite.setEncryptionSecret(crypto.randomUUID());
    await sqlite.addUpgradeStatement(DATABASE_NAME, [{ toVersion: 2, statements: UPGRADE_TO_V2 }]);

    const existing = await sqlite.isConnection(DATABASE_NAME, false);
    const database = existing.result
      ? await sqlite.retrieveConnection(DATABASE_NAME, false)
      : await sqlite.createConnection(DATABASE_NAME, true, "secret", DATABASE_VERSION, false);
    const open = await database.isDBOpen();
    if (!open.result) await database.open();
    await database.execute(SCHEMA, true);
    this.connection = database;
  }

  async list(query: TransactionListQuery = { includeDeleted: false }): Promise<Transaction[]> {
    const clauses: string[] = [];
    const values: string[] = [];
    if (!query.includeDeleted) clauses.push("deleted_at IS NULL");
    if (query.from) {
      clauses.push("occurred_at >= ?");
      values.push(query.from);
    }
    if (query.to) {
      clauses.push("occurred_at < ?");
      values.push(query.to);
    }
    const where = clauses.length ? ` WHERE ${clauses.join(" AND ")}` : "";
    const result = await this.getDatabase().query(
      `SELECT * FROM transactions${where} ORDER BY occurred_at DESC`,
      values
    );
    return ((result.values ?? []) as TransactionRow[]).map((row) => this.toTransaction(row));
  }

  async summary(query: TransactionListQuery): Promise<TransactionSummary> {
    return summarizeTransactions(await this.list(query));
  }

  async create(input: CreateTransactionInput): Promise<Transaction> {
    const record = createTransactionRecord(input);
    if (record.idempotencyKey) {
      const existing = await this.findByIdempotencyKey(record.idempotencyKey);
      if (existing) return existing;
    }

    await this.inTransaction(async (database) => {
      await database.run(
        `INSERT INTO transactions (
          id, kind, amount_cents, category, note, occurred_at, created_by,
          idempotency_key, created_at, updated_at, deleted_at
        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
        [
          record.id,
          record.kind,
          record.amountCents,
          record.category,
          record.note,
          record.occurredAt,
          record.createdBy,
          record.idempotencyKey,
          record.createdAt,
          record.updatedAt,
          record.deletedAt
        ],
        false
      );
      await this.writeAudit(database, "create", record, null);
    });
    return record;
  }

  async softDelete(id: string): Promise<Transaction> {
    return this.changeDeletedAt(id, "soft_delete", new Date().toISOString());
  }

  async restore(id: string): Promise<Transaction> {
    return this.changeDeletedAt(id, "restore", null);
  }

  async hardDelete(id: string): Promise<void> {
    const existing = await this.findById(id);
    if (!existing) throw new Error("记录不存在");
    if (!existing.deletedAt) throw new Error("只能彻底删除回收站中的记录");
    await this.purge("id = ? AND deleted_at IS NOT NULL", [id]);
  }

  async emptyTrash(): Promise<number> {
    return this.purge("deleted_at IS NOT NULL", []);
  }

  async purgeDeletedBefore(cutoff: string): Promise<number> {
    return this.purge("deleted_at IS NOT NULL AND deleted_at <= ?", [cutoff]);
  }

  async listNotes(query: LifeNoteListQuery = { includeDeleted: false }): Promise<LifeNote[]> {
    const where = query.includeDeleted ? "" : " WHERE deleted_at IS NULL";
    const result = await this.getDatabase().query(
      `SELECT * FROM notes${where} ORDER BY occurred_at DESC`,
      []
    );
    return ((result.values ?? []) as NoteRow[]).map((row) => this.toLifeNote(row));
  }

  async createNote(input: CreateLifeNoteInput): Promise<LifeNote> {
    const record = createLifeNoteRecord(input);
    if (record.idempotencyKey) {
      const existing = await this.findNoteByIdempotencyKey(record.idempotencyKey);
      if (existing) return existing;
    }
    await this.inTransaction(async (database) => {
      await this.insertNote(database, record);
      await this.writeAudit(database, "create", record, null);
    });
    return record;
  }

  async updateNote(
    id: string,
    input: UpdateLifeNoteInput
  ): Promise<LifeNote> {
    const parsed = UpdateLifeNoteInputSchema.parse(input);
    const before = await this.findNoteById(id);
    if (!before) throw new Error("随手记不存在");
    if (before.deletedAt) throw new Error("回收站中的随手记不能编辑");
    const after = LifeNoteSchema.parse({ ...before, ...parsed, updatedAt: new Date().toISOString() });
    await this.inTransaction(async (database) => {
      await database.run(
        `UPDATE notes SET kind = ?, content = ?, tags_json = ?, occurred_at = ?, updated_at = ?
         WHERE id = ?`,
        [after.kind, after.content, JSON.stringify(after.tags), after.occurredAt, after.updatedAt, id],
        false
      );
      await this.writeAudit(database, "update", after, before);
    });
    return after;
  }

  async softDeleteNote(id: string): Promise<LifeNote> {
    return this.changeNoteDeletedAt(id, "soft_delete", new Date().toISOString());
  }

  async restoreNote(id: string): Promise<LifeNote> {
    return this.changeNoteDeletedAt(id, "restore", null);
  }

  async hardDeleteNote(id: string): Promise<void> {
    const existing = await this.findNoteById(id);
    if (!existing) throw new Error("随手记不存在");
    if (!existing.deletedAt) throw new Error("只能彻底删除回收站中的随手记");
    await this.inTransaction(async (database) => {
      await database.run("DELETE FROM audit_logs WHERE target_type = 'note' AND target_id = ?", [id], false);
      await database.run("DELETE FROM notes WHERE id = ? AND deleted_at IS NOT NULL", [id], false);
    });
  }

  async readBackupSnapshot(): Promise<BackupRepositorySnapshot> {
    const database = this.getDatabase();
    await database.beginTransaction();
    try {
      const transactionResult = await database.query(
        "SELECT * FROM transactions ORDER BY id",
        []
      );
      const auditResult = await database.query(
        "SELECT * FROM audit_logs ORDER BY id",
        []
      );
      const noteResult = await database.query(
        "SELECT * FROM notes ORDER BY id",
        []
      );
      const snapshot = {
        databaseVersion: 2 as const,
        transactions: ((transactionResult.values ?? []) as TransactionRow[])
          .map((row) => this.toTransaction(row)),
        notes: ((noteResult.values ?? []) as NoteRow[])
          .map((row) => this.toLifeNote(row)),
        auditLogs: ((auditResult.values ?? []) as AuditRow[])
          .map((row) => this.toBackupAudit(row))
      };
      await database.commitTransaction();
      return snapshot;
    } catch (error) {
      await database.rollbackTransaction();
      throw error;
    }
  }

  async restoreBackupSnapshot(snapshot: BackupRepositorySnapshot): Promise<void> {
    if (snapshot.databaseVersion !== 1 && snapshot.databaseVersion !== DATABASE_VERSION) {
      throw new Error("当前版本无法恢复这个数据库版本");
    }
    const transactions = snapshot.transactions.map((row) => TransactionSchema.parse(row));
    const notes = (snapshot.databaseVersion === 2 ? snapshot.notes : [])
      .map((row) => LifeNoteSchema.parse(row));
    const audits = snapshot.auditLogs.map((row) => BackupAuditLogSchema.parse(row));
    await this.inTransaction(async (database) => {
      await database.run("DELETE FROM audit_logs", [], false);
      await database.run("DELETE FROM notes", [], false);
      await database.run("DELETE FROM transactions", [], false);
      for (const row of transactions) {
        await database.run(
          `INSERT INTO transactions (
            id, kind, amount_cents, category, note, occurred_at, created_by,
            idempotency_key, created_at, updated_at, deleted_at
          ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
          [
            row.id,
            row.kind,
            row.amountCents,
            row.category,
            row.note,
            row.occurredAt,
            row.createdBy,
            row.idempotencyKey,
            row.createdAt,
            row.updatedAt,
            row.deletedAt
          ],
          false
        );
      }
      for (const row of notes) await this.insertNote(database, row);
      for (const row of audits) {
        await database.run(
          `INSERT INTO audit_logs (
            id, action, target_type, target_id, before_json, after_json, created_at
          ) VALUES (?, ?, ?, ?, ?, ?, ?)`,
          [
            row.id,
            row.action,
            row.targetType,
            row.targetId,
            row.before ? JSON.stringify(row.before) : null,
            row.after ? JSON.stringify(row.after) : null,
            row.createdAt
          ],
          false
        );
      }
    });
  }

  private async changeDeletedAt(
    id: string,
    action: "soft_delete" | "restore",
    deletedAt: string | null
  ): Promise<Transaction> {
    const before = await this.findById(id);
    if (!before) throw new Error("记录不存在");
    if ((action === "soft_delete" && before.deletedAt) || (action === "restore" && !before.deletedAt)) {
      throw new Error(action === "soft_delete" ? "记录已经删除" : "记录不在回收站");
    }

    const after = TransactionSchema.parse({
      ...before,
      deletedAt,
      updatedAt: new Date().toISOString()
    });
    await this.inTransaction(async (database) => {
      await database.run(
        "UPDATE transactions SET deleted_at = ?, updated_at = ? WHERE id = ?",
        [after.deletedAt, after.updatedAt, id],
        false
      );
      await this.writeAudit(database, action, after, before);
    });
    return after;
  }

  private async findById(id: string): Promise<Transaction | null> {
    const result = await this.getDatabase().query("SELECT * FROM transactions WHERE id = ?", [id]);
    const row = (result.values?.[0] as TransactionRow | undefined);
    return row ? this.toTransaction(row) : null;
  }

  private async findByIdempotencyKey(key: string): Promise<Transaction | null> {
    const result = await this.getDatabase().query(
      "SELECT * FROM transactions WHERE idempotency_key = ?",
      [key]
    );
    const row = (result.values?.[0] as TransactionRow | undefined);
    return row ? this.toTransaction(row) : null;
  }

  private async changeNoteDeletedAt(
    id: string,
    action: "soft_delete" | "restore",
    deletedAt: string | null
  ): Promise<LifeNote> {
    const before = await this.findNoteById(id);
    if (!before) throw new Error("随手记不存在");
    if ((action === "soft_delete" && before.deletedAt) || (action === "restore" && !before.deletedAt)) {
      throw new Error(action === "soft_delete" ? "随手记已经删除" : "随手记不在回收站");
    }
    const after = LifeNoteSchema.parse({ ...before, deletedAt, updatedAt: new Date().toISOString() });
    await this.inTransaction(async (database) => {
      await database.run(
        "UPDATE notes SET deleted_at = ?, updated_at = ? WHERE id = ?",
        [after.deletedAt, after.updatedAt, id],
        false
      );
      await this.writeAudit(database, action, after, before);
    });
    return after;
  }

  private async findNoteById(id: string): Promise<LifeNote | null> {
    const result = await this.getDatabase().query("SELECT * FROM notes WHERE id = ?", [id]);
    const row = result.values?.[0] as NoteRow | undefined;
    return row ? this.toLifeNote(row) : null;
  }

  private async findNoteByIdempotencyKey(key: string): Promise<LifeNote | null> {
    const result = await this.getDatabase().query(
      "SELECT * FROM notes WHERE idempotency_key = ?",
      [key]
    );
    const row = result.values?.[0] as NoteRow | undefined;
    return row ? this.toLifeNote(row) : null;
  }

  private async purge(where: string, values: string[]): Promise<number> {
    const database = this.getDatabase();
    const transactionResult = await database.query(
      `SELECT COUNT(*) AS count FROM transactions WHERE ${where}`,
      values
    );
    const noteResult = await database.query(`SELECT COUNT(*) AS count FROM notes WHERE ${where}`, values);
    const transactionCount = Number(transactionResult.values?.[0]?.count ?? 0);
    const noteCount = Number(noteResult.values?.[0]?.count ?? 0);
    const count = transactionCount + noteCount;
    if (!count) return 0;
    await this.inTransaction(async (connection) => {
      await connection.run(
        `DELETE FROM audit_logs
         WHERE target_type = 'transaction'
           AND target_id IN (SELECT id FROM transactions WHERE ${where})`,
        values,
        false
      );
      await connection.run(
        `DELETE FROM audit_logs
         WHERE target_type = 'note'
           AND target_id IN (SELECT id FROM notes WHERE ${where})`,
        values,
        false
      );
      await connection.run(`DELETE FROM transactions WHERE ${where}`, values, false);
      await connection.run(`DELETE FROM notes WHERE ${where}`, values, false);
    });
    return count;
  }

  private async writeAudit(
    database: SQLiteDBConnection,
    action: "create" | "update" | "soft_delete" | "restore",
    after: AuditedRecord,
    before: AuditedRecord | null
  ): Promise<void> {
    const targetType = "amountCents" in after ? "transaction" : "note";
    await database.run(
      `INSERT INTO audit_logs (
        id, action, target_type, target_id, before_json, after_json, created_at
      ) VALUES (?, ?, ?, ?, ?, ?, ?)`,
      [
        crypto.randomUUID(),
        action,
        targetType,
        after.id,
        before ? JSON.stringify(before) : null,
        JSON.stringify(after),
        new Date().toISOString()
      ],
      false
    );
  }

  private async insertNote(database: SQLiteDBConnection, row: LifeNote): Promise<void> {
    await database.run(
      `INSERT INTO notes (
        id, kind, content, tags_json, occurred_at, created_by,
        idempotency_key, created_at, updated_at, deleted_at
      ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
      [
        row.id,
        row.kind,
        row.content,
        JSON.stringify(row.tags),
        row.occurredAt,
        row.createdBy,
        row.idempotencyKey,
        row.createdAt,
        row.updatedAt,
        row.deletedAt
      ],
      false
    );
  }

  private async inTransaction(work: (database: SQLiteDBConnection) => Promise<void>): Promise<void> {
    const database = this.getDatabase();
    await database.beginTransaction();
    try {
      await work(database);
      await database.commitTransaction();
    } catch (error) {
      await database.rollbackTransaction();
      throw error;
    }
  }

  private toTransaction(row: TransactionRow): Transaction {
    return TransactionSchema.parse({
      id: row.id,
      userId: LOCAL_USER_ID,
      kind: row.kind,
      amountCents: Number(row.amount_cents),
      category: row.category,
      note: row.note,
      occurredAt: row.occurred_at,
      createdBy: row.created_by,
      idempotencyKey: row.idempotency_key,
      createdAt: row.created_at,
      updatedAt: row.updated_at,
      deletedAt: row.deleted_at
    });
  }

  private toLifeNote(row: NoteRow): LifeNote {
    return LifeNoteSchema.parse({
      id: row.id,
      userId: LOCAL_USER_ID,
      kind: row.kind,
      content: row.content,
      tags: JSON.parse(row.tags_json),
      occurredAt: row.occurred_at,
      createdBy: row.created_by,
      idempotencyKey: row.idempotency_key,
      createdAt: row.created_at,
      updatedAt: row.updated_at,
      deletedAt: row.deleted_at
    });
  }

  private toBackupAudit(row: AuditRow): BackupAuditLog {
    return BackupAuditLogSchema.parse({
      id: row.id,
      action: row.action,
      targetType: row.target_type,
      targetId: row.target_id,
      before: row.before_json ? JSON.parse(row.before_json) : null,
      after: row.after_json ? JSON.parse(row.after_json) : null,
      createdAt: row.created_at
    });
  }

  private getDatabase(): SQLiteDBConnection {
    if (!this.connection) throw new Error("本地加密数据库尚未初始化");
    return this.connection;
  }
}
