import { describe, expect, it } from "vitest";
import {
  BackupEnvelopeV1Schema,
  BackupSnapshotV1Schema,
  BackupSnapshotV2Schema,
  BackupSnapshotV3Schema,
  BackupSnapshotV4Schema,
  CreateLifeNoteInputSchema,
  CreateLifeTaskInputSchema,
  CreateTransactionInputSchema,
  CreateWeightRecordInputSchema,
  TransactionListQuerySchema
} from "../src/index.js";

describe("transaction contracts", () => {
  it("normalizes nullable fields", () => {
    const value = CreateTransactionInputSchema.parse({
      kind: "expense",
      amountCents: 1800,
      category: "餐饮",
      occurredAt: "2026-09-17T12:00:00+08:00"
    });

    expect(value.note).toBeNull();
    expect(value.idempotencyKey).toBeNull();
    expect(value.createdBy).toBe("user");
  });

  it("rejects non-positive money values", () => {
    const result = CreateTransactionInputSchema.safeParse({
      kind: "expense",
      amountCents: 0,
      category: "餐饮",
      occurredAt: "2026-09-17T12:00:00+08:00"
    });

    expect(result.success).toBe(false);
  });

  it("validates and normalizes a life note command", () => {
    const value = CreateLifeNoteInputSchema.parse({
      kind: "diary",
      content: " 今天值得记录 ",
      tags: ["生活", "重要"],
      occurredAt: "2026-09-23T12:00:00+08:00"
    });
    expect(value).toMatchObject({
      kind: "diary",
      content: "今天值得记录",
      tags: ["生活", "重要"],
      createdBy: "user",
      idempotencyKey: null
    });
    expect(CreateLifeNoteInputSchema.safeParse({ ...value, tags: ["重复", "重复"] }).success).toBe(false);
  });

  it("validates and normalizes a task or long-term goal command", () => {
    expect(CreateLifeTaskInputSchema.parse({
      kind: "goal",
      title: " 完成第一次半程马拉松 ",
      details: "循序渐进训练",
      dueAt: null
    })).toMatchObject({
      kind: "goal",
      title: "完成第一次半程马拉松",
      priority: "medium",
      dueAt: null,
      createdBy: "user",
      idempotencyKey: null
    });
  });

  it("validates weight in exact grams", () => {
    expect(CreateWeightRecordInputSchema.parse({
      weightGrams: 68_125,
      measuredAt: "2026-09-24T06:30:00+08:00"
    })).toMatchObject({
      weightGrams: 68_125,
      note: null,
      createdBy: "user",
      idempotencyKey: null
    });
    expect(CreateWeightRecordInputSchema.safeParse({
      weightGrams: 500_001,
      measuredAt: "2026-09-24T06:30:00+08:00"
    }).success).toBe(false);
  });

  it("rejects an inverted date range", () => {
    const result = TransactionListQuerySchema.safeParse({
      from: "2026-09-18T00:00:00+08:00",
      to: "2026-09-17T00:00:00+08:00"
    });

    expect(result.success).toBe(false);
  });

  it("validates the versioned backup snapshot", () => {
    const transaction = {
      id: "63e4ba30-848c-48b3-9ce3-00d7f86a9ea5",
      userId: "1afaa1d0-9b9c-45a0-a431-b2b001422fca",
      kind: "expense",
      amountCents: 1800,
      category: "餐饮",
      note: "午饭",
      occurredAt: "2026-09-22T12:00:00+08:00",
      createdBy: "user",
      idempotencyKey: "backup-test-1",
      createdAt: "2026-09-22T12:00:00+08:00",
      updatedAt: "2026-09-22T12:00:00+08:00",
      deletedAt: null
    } as const;

    expect(BackupSnapshotV1Schema.safeParse({
      schemaVersion: 1,
      createdAt: "2026-09-22T13:00:00+08:00",
      app: { id: "life-assistant", version: "0.3.0" },
      databaseVersion: 1,
      data: {
        transactions: [transaction],
        auditLogs: [{
          id: "b4783a6a-eae6-49a1-84fe-37c33b7a30bb",
          action: "create",
          targetType: "transaction",
          targetId: transaction.id,
          before: null,
          after: transaction,
          createdAt: "2026-09-22T12:00:00+08:00"
        }],
        settings: { trashRetentionDays: 30 }
      }
    }).success).toBe(true);
  });

  it("rejects unsafe backup crypto parameters", () => {
    const result = BackupEnvelopeV1Schema.safeParse({
      format: "life-assistant-encrypted-backup",
      version: 1,
      createdAt: "2026-09-22T13:00:00+08:00",
      crypto: {
        kdf: {
          algorithm: "PBKDF2",
          hash: "SHA-256",
          iterations: 1,
          salt: "AA=="
        },
        cipher: {
          algorithm: "AES-GCM",
          keyLength: 256,
          iv: "AA==",
          tagLength: 128
        }
      },
      payload: { encoding: "base64", ciphertext: "AA==" }
    });

    expect(result.success).toBe(false);
  });

  it("validates version-2 backups containing notes and typed audit records", () => {
    const note = {
      id: "29522c3f-84b8-4334-8c02-5a455d64a68c",
      userId: "1afaa1d0-9b9c-45a0-a431-b2b001422fca",
      kind: "memo",
      content: "记得验证备份恢复",
      tags: ["测试"],
      occurredAt: "2026-09-23T12:00:00+08:00",
      createdBy: "user",
      idempotencyKey: "contract-note-test",
      createdAt: "2026-09-23T12:00:00+08:00",
      updatedAt: "2026-09-23T12:00:00+08:00",
      deletedAt: null
    } as const;
    const snapshot = {
      schemaVersion: 2,
      createdAt: "2026-09-23T13:00:00+08:00",
      app: { id: "life-assistant", version: "0.6.0-alpha.1" },
      databaseVersion: 2,
      data: {
        transactions: [],
        notes: [note],
        auditLogs: [{
          id: "1c78c76e-8ca2-4fcf-badc-67ba776a6605",
          action: "create",
          targetType: "note",
          targetId: note.id,
          before: null,
          after: note,
          createdAt: note.createdAt
        }],
        settings: { trashRetentionDays: 30 }
      }
    };
    expect(BackupSnapshotV2Schema.safeParse(snapshot).success).toBe(true);
    expect(BackupSnapshotV2Schema.safeParse({
      ...snapshot,
      data: { ...snapshot.data, notes: [] }
    }).success).toBe(false);
  });

  it("rejects orphaned backup audit records", () => {
    const orphan = {
      id: "63e4ba30-848c-48b3-9ce3-00d7f86a9ea5",
      userId: "1afaa1d0-9b9c-45a0-a431-b2b001422fca",
      kind: "expense",
      amountCents: 1800,
      category: "餐饮",
      note: null,
      occurredAt: "2026-09-22T12:00:00+08:00",
      createdBy: "user",
      idempotencyKey: "backup-test-2",
      createdAt: "2026-09-22T12:00:00+08:00",
      updatedAt: "2026-09-22T12:00:00+08:00",
      deletedAt: null
    };
    const result = BackupSnapshotV1Schema.safeParse({
      schemaVersion: 1,
      createdAt: "2026-09-22T13:00:00+08:00",
      app: { id: "life-assistant", version: "0.3.0" },
      databaseVersion: 1,
      data: {
        transactions: [],
        auditLogs: [{
          id: "b4783a6a-eae6-49a1-84fe-37c33b7a30bb",
          action: "create",
          targetType: "transaction",
          targetId: orphan.id,
          before: null,
          after: orphan,
          createdAt: "2026-09-22T12:00:00+08:00"
        }],
        settings: { trashRetentionDays: null }
      }
    });

    expect(result.success).toBe(false);
  });

  it("validates version-3 backups containing tasks and task audit records", () => {
    const task = {
      id: "6411b4b1-f817-4053-a959-e101b4c78d25",
      userId: "1afaa1d0-9b9c-45a0-a431-b2b001422fca",
      kind: "task",
      title: "预约年度体检",
      details: null,
      priority: "high",
      dueAt: "2026-10-01T08:00:00+08:00",
      completedAt: null,
      createdBy: "user",
      idempotencyKey: "contract-task-test",
      createdAt: "2026-09-24T12:00:00+08:00",
      updatedAt: "2026-09-24T12:00:00+08:00",
      deletedAt: null
    } as const;
    expect(BackupSnapshotV3Schema.safeParse({
      schemaVersion: 3,
      createdAt: "2026-09-24T13:00:00+08:00",
      app: { id: "life-assistant", version: "0.7.0-alpha.1" },
      databaseVersion: 3,
      data: {
        transactions: [], notes: [], tasks: [task],
        auditLogs: [{
          id: "cb55ead2-e153-454a-872c-313c9c9125a1",
          action: "create", targetType: "task", targetId: task.id,
          before: null, after: task, createdAt: task.createdAt
        }],
        settings: { trashRetentionDays: 30 }
      }
    }).success).toBe(true);
  });

  it("validates version-4 backups containing weight and typed audit records", () => {
    const weight = {
      id: "918d49f0-bb7c-4239-86ae-9d4bed46cf40",
      userId: "1afaa1d0-9b9c-45a0-a431-b2b001422fca",
      weightGrams: 68_500,
      note: "晨起空腹",
      measuredAt: "2026-09-24T06:30:00+08:00",
      createdBy: "user",
      idempotencyKey: "contract-weight-test",
      createdAt: "2026-09-24T06:30:00+08:00",
      updatedAt: "2026-09-24T06:30:00+08:00",
      deletedAt: null
    } as const;
    expect(BackupSnapshotV4Schema.safeParse({
      schemaVersion: 4,
      createdAt: "2026-09-24T13:00:00+08:00",
      app: { id: "life-assistant", version: "0.8.0-alpha.1" },
      databaseVersion: 4,
      data: {
        transactions: [], notes: [], tasks: [], weights: [weight],
        auditLogs: [{
          id: "31520465-9070-4fd0-8dc2-027c6468d0bd",
          action: "create", targetType: "weight", targetId: weight.id,
          before: null, after: weight, createdAt: weight.createdAt
        }],
        settings: { trashRetentionDays: 30 }
      }
    }).success).toBe(true);
  });
});
