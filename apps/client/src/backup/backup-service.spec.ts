import type { BackupAuditLog, LifeNote, LifeTask, Transaction, WeightRecord } from "@life-assistant/contracts";
import { describe, expect, it, vi } from "vitest";
import { decryptBackup } from "./encrypted-backup.js";
import { BackupService } from "./backup-service.js";
import type { BackupFile } from "./backup-file-saver.js";

const transaction: Transaction = {
  id: "63e4ba30-848c-48b3-9ce3-00d7f86a9ea5",
  userId: "1afaa1d0-9b9c-45a0-a431-b2b001422fca",
  kind: "expense",
  amountCents: 1800,
  category: "餐饮",
  note: "午饭",
  occurredAt: "2026-09-22T12:00:00+08:00",
  createdBy: "user",
  idempotencyKey: "backup-service-test",
  createdAt: "2026-09-22T12:00:00+08:00",
  updatedAt: "2026-09-22T12:00:00+08:00",
  deletedAt: null
};

const audit: BackupAuditLog = {
  id: "b4783a6a-eae6-49a1-84fe-37c33b7a30bb",
  action: "create",
  targetType: "transaction",
  targetId: transaction.id,
  before: null,
  after: transaction,
  createdAt: "2026-09-22T12:00:00+08:00"
};

const note: LifeNote = {
  id: "29522c3f-84b8-4334-8c02-5a455d64a68c",
  userId: transaction.userId,
  kind: "diary",
  content: "阶段三备份测试",
  tags: ["开发", "备份"],
  occurredAt: "2026-09-22T13:00:00+08:00",
  createdBy: "user",
  idempotencyKey: "backup-note-test",
  createdAt: "2026-09-22T13:00:00+08:00",
  updatedAt: "2026-09-22T13:00:00+08:00",
  deletedAt: null
};

const noteAudit: BackupAuditLog = {
  id: "1c78c76e-8ca2-4fcf-badc-67ba776a6605",
  action: "create",
  targetType: "note",
  targetId: note.id,
  before: null,
  after: note,
  createdAt: note.createdAt
};

const task: LifeTask = {
  id: "6411b4b1-f817-4053-a959-e101b4c78d25",
  userId: transaction.userId,
  kind: "goal",
  title: "完成半程马拉松",
  details: "每周训练",
  priority: "high",
  dueAt: null,
  completedAt: null,
  createdBy: "user",
  idempotencyKey: "backup-task-test",
  createdAt: "2026-09-22T14:00:00+08:00",
  updatedAt: "2026-09-22T14:00:00+08:00",
  deletedAt: null
};

const taskAudit: BackupAuditLog = {
  id: "cb55ead2-e153-454a-872c-313c9c9125a1",
  action: "create",
  targetType: "task",
  targetId: task.id,
  before: null,
  after: task,
  createdAt: task.createdAt
};

const weight: WeightRecord = {
  id: "918d49f0-bb7c-4239-86ae-9d4bed46cf40",
  userId: transaction.userId,
  weightGrams: 68_500,
  note: "晨起空腹",
  measuredAt: "2026-09-24T06:30:00+08:00",
  createdBy: "user",
  idempotencyKey: "backup-weight-test",
  createdAt: "2026-09-24T06:30:00+08:00",
  updatedAt: "2026-09-24T06:30:00+08:00",
  deletedAt: null
};

const weightAudit: BackupAuditLog = {
  id: "31520465-9070-4fd0-8dc2-027c6468d0bd",
  action: "create",
  targetType: "weight",
  targetId: weight.id,
  before: null,
  after: weight,
  createdAt: weight.createdAt
};

describe("BackupService", () => {
  it("encrypts a complete repository snapshot before saving it", async () => {
    const createdAt = new Date(2026, 8, 22, 13, 14, 15);
    const source = {
      readBackupSnapshot: vi.fn(async () => ({
        databaseVersion: 4 as const,
        transactions: [transaction],
        notes: [note],
        tasks: [task],
        weights: [weight],
        auditLogs: [audit, noteAudit, taskAudit, weightAudit]
      }))
    };
    const save = vi.fn(async (_file: BackupFile) => ({
      status: "saved" as const,
      uri: "content://backup"
    }));
    const service = new BackupService(
      source,
      { save },
      "0.8.0-alpha.1",
      () => createdAt
    );

    const result = await service.createEncryptedBackup("正确马电池订书钉-2026", 30);

    expect(result).toMatchObject({
      status: "saved",
      fileName: "life-assistant-backup-2026-09-22_13-14-15.labackup",
      createdAt: createdAt.toISOString(),
      transactionCount: 1,
      noteCount: 1,
      taskCount: 1,
      weightCount: 1,
      auditCount: 4,
      uri: "content://backup"
    });
    const file = save.mock.calls[0]![0];
    expect(file.mimeType).toBe("application/vnd.life-assistant.backup+json");
    expect(file.contents).not.toContain("午饭");
    await expect(decryptBackup(file.contents, "正确马电池订书钉-2026")).resolves.toMatchObject({
      app: { version: "0.8.0-alpha.1" },
      schemaVersion: 4,
      data: { settings: { trashRetentionDays: 30 }, transactions: [transaction], notes: [note], tasks: [task], weights: [weight] }
    });
    expect(result.status === "saved" && result.sha256).toMatch(/^[0-9a-f]{64}$/);
  });

  it("reports a cancelled system picker without pretending the file was saved", async () => {
    const service = new BackupService(
      { readBackupSnapshot: async () => ({ databaseVersion: 1, transactions: [], auditLogs: [] }) },
      { save: async () => ({ status: "cancelled" }) },
      "0.4.0-alpha.1"
    );

    await expect(service.createEncryptedBackup("正确马电池订书钉-2026", null))
      .resolves.toEqual({ status: "cancelled" });
  });

  it("marks the mandatory pre-restore safety copy in its file name", async () => {
    const createdAt = new Date(2026, 8, 23, 8, 9, 10);
    const save = vi.fn(async (_file: BackupFile) => ({
      status: "saved" as const,
      uri: "content://safety-copy"
    }));
    const service = new BackupService(
      { readBackupSnapshot: async () => ({ databaseVersion: 1, transactions: [], auditLogs: [] }) },
      { save },
      "0.5.0-alpha.1",
      () => createdAt
    );

    await service.createPreRestoreBackup("正确马电池订书钉-2026", null);

    expect(save.mock.calls[0]![0].fileName)
      .toBe("life-assistant-restore-point-2026-09-23_08-09-10.labackup");
  });
});
