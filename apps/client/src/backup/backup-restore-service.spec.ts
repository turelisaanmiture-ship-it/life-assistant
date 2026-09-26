import type { BackupSnapshot, BackupSnapshotV1, BackupSnapshotV2, BackupSnapshotV3, BackupSnapshotV4, LifeNote, LifeTask, WeightRecord } from "@life-assistant/contracts";
import { describe, expect, it, vi } from "vitest";
import { BackupRestoreService } from "./backup-restore-service.js";
import { encryptBackup } from "./encrypted-backup.js";

const PASSWORD = "正确马电池订书钉-2026";
const transaction = {
  id: "63e4ba30-848c-48b3-9ce3-00d7f86a9ea5",
  userId: "1afaa1d0-9b9c-45a0-a431-b2b001422fca",
  kind: "expense" as const,
  amountCents: 1800,
  category: "餐饮",
  note: "恢复预览",
  occurredAt: "2026-09-22T12:00:00+08:00",
  createdBy: "user" as const,
  idempotencyKey: "restore-service-test",
  createdAt: "2026-09-22T12:00:00+08:00",
  updatedAt: "2026-09-22T12:00:00+08:00",
  deletedAt: null
};

function snapshot(): BackupSnapshotV1 {
  return {
    schemaVersion: 1,
    createdAt: "2026-09-23T08:00:00.000Z",
    app: { id: "life-assistant", version: "0.4.0-alpha.1" },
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
        createdAt: transaction.createdAt
      }],
      settings: { trashRetentionDays: 30 }
    }
  };
}

const note: LifeNote = {
  id: "29522c3f-84b8-4334-8c02-5a455d64a68c",
  userId: transaction.userId,
  kind: "memo",
  content: "从 v2 备份恢复的随手记",
  tags: ["恢复"],
  occurredAt: "2026-09-23T08:30:00.000Z",
  createdBy: "user",
  idempotencyKey: "restore-note-test",
  createdAt: "2026-09-23T08:30:00.000Z",
  updatedAt: "2026-09-23T08:30:00.000Z",
  deletedAt: null
};

function snapshotV2(): BackupSnapshotV2 {
  return {
    schemaVersion: 2,
    createdAt: "2026-09-23T09:00:00.000Z",
    app: { id: "life-assistant", version: "0.6.0-alpha.1" },
    databaseVersion: 2,
    data: {
      transactions: [transaction],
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
      settings: { trashRetentionDays: 7 }
    }
  };
}

const task: LifeTask = {
  id: "6411b4b1-f817-4053-a959-e101b4c78d25",
  userId: transaction.userId,
  kind: "task",
  title: "从 v3 备份恢复的待办",
  details: null,
  priority: "high",
  dueAt: "2026-10-01T08:00:00.000Z",
  completedAt: null,
  createdBy: "user",
  idempotencyKey: "restore-task-test",
  createdAt: "2026-09-24T08:30:00.000Z",
  updatedAt: "2026-09-24T08:30:00.000Z",
  deletedAt: null
};

function snapshotV3(): BackupSnapshotV3 {
  return {
    schemaVersion: 3,
    createdAt: "2026-09-24T09:00:00.000Z",
    app: { id: "life-assistant", version: "0.7.0-alpha.1" },
    databaseVersion: 3,
    data: {
      transactions: [transaction],
      notes: [note],
      tasks: [task],
      auditLogs: [{
        id: "cb55ead2-e153-454a-872c-313c9c9125a1",
        action: "create",
        targetType: "task",
        targetId: task.id,
        before: null,
        after: task,
        createdAt: task.createdAt
      }],
      settings: { trashRetentionDays: 30 }
    }
  };
}

const weight: WeightRecord = {
  id: "918d49f0-bb7c-4239-86ae-9d4bed46cf40",
  userId: transaction.userId,
  weightGrams: 68_500,
  note: "晨起空腹",
  measuredAt: "2026-09-24T06:30:00.000Z",
  createdBy: "user",
  idempotencyKey: "restore-weight-test",
  createdAt: "2026-09-24T06:30:00.000Z",
  updatedAt: "2026-09-24T06:30:00.000Z",
  deletedAt: null
};

function snapshotV4(): BackupSnapshotV4 {
  return {
    schemaVersion: 4,
    createdAt: "2026-09-24T10:00:00.000Z",
    app: { id: "life-assistant", version: "0.8.0-alpha.1" },
    databaseVersion: 4,
    data: {
      transactions: [transaction],
      notes: [note],
      tasks: [task],
      weights: [weight],
      auditLogs: [{
        id: "31520465-9070-4fd0-8dc2-027c6468d0bd",
        action: "create",
        targetType: "weight",
        targetId: weight.id,
        before: null,
        after: weight,
        createdAt: weight.createdAt
      }],
      settings: { trashRetentionDays: 90 }
    }
  };
}

async function harness(
  options?: { safetyCancelled?: boolean; restoreFails?: boolean },
  source: BackupSnapshot = snapshot()
) {
  const contents = await encryptBackup(source, PASSWORD);
  const restoreBackupSnapshot = options?.restoreFails
    ? vi.fn(async () => { throw new Error("restore failed"); })
    : vi.fn(async () => undefined);
  const createPreRestoreBackup = vi.fn(async () => options?.safetyCancelled
    ? { status: "cancelled" as const }
    : {
        status: "saved" as const,
        fileName: "life-assistant-restore-point.labackup",
        createdAt: "2026-09-23T09:00:00.000Z",
        sizeBytes: 100,
        sha256: "a".repeat(64),
        transactionCount: 2,
        noteCount: 0,
        taskCount: 0,
        weightCount: 0,
        auditCount: 2,
        uri: "content://safety"
      });
  const writeSetting = vi.fn(() => true);
  const service = new BackupRestoreService(
    { pick: async () => ({
      status: "selected",
      fileName: "life-assistant-backup.labackup",
      mimeType: "application/vnd.life-assistant.backup+json",
      contents,
      uri: "content://source"
    }) },
    { restoreBackupSnapshot },
    { createPreRestoreBackup },
    writeSetting
  );
  return { service, restoreBackupSnapshot, createPreRestoreBackup, writeSetting };
}

describe("BackupRestoreService", () => {
  it("preflights, authenticates and previews an encrypted file before restore", async () => {
    const { service } = await harness();

    const prepared = await service.pickAndInspect();
    expect(prepared).toMatchObject({
      status: "prepared",
      fileName: "life-assistant-backup.labackup",
      inspection: { version: 1, cipher: "AES-256-GCM" }
    });
    expect(prepared.status === "prepared" && prepared.sha256).toMatch(/^[0-9a-f]{64}$/);
    if (prepared.status !== "prepared") throw new Error("expected prepared backup");
    const unlocked = await service.unlock(prepared, PASSWORD);
    expect(unlocked.preview).toEqual({
      appVersion: "0.4.0-alpha.1",
      createdAt: "2026-09-23T08:00:00.000Z",
      activeCount: 1,
      trashCount: 0,
      noteCount: 0,
      taskCount: 0,
      weightCount: 0,
      auditCount: 1,
      trashRetentionDays: 30
    });
  });

  it("saves the current database before applying the restored snapshot", async () => {
    const { service, createPreRestoreBackup, restoreBackupSnapshot, writeSetting } = await harness();
    const prepared = await service.pickAndInspect();
    if (prepared.status !== "prepared") throw new Error("expected prepared backup");
    const unlocked = await service.unlock(prepared, PASSWORD);

    await expect(service.restore(unlocked, PASSWORD, 7)).resolves.toMatchObject({
      status: "restored",
      transactionCount: 1,
      auditCount: 1
    });
    expect(createPreRestoreBackup).toHaveBeenCalledWith(PASSWORD, 7);
    expect(writeSetting).toHaveBeenCalledWith(30);
    expect(restoreBackupSnapshot).toHaveBeenCalledWith({
      databaseVersion: 1,
      transactions: [transaction],
      auditLogs: unlocked.snapshot.data.auditLogs
    });
    expect(createPreRestoreBackup.mock.invocationCallOrder[0])
      .toBeLessThan(restoreBackupSnapshot.mock.invocationCallOrder[0]!);
  });

  it("previews and restores version-2 notes with the same safety-copy gate", async () => {
    const { service, restoreBackupSnapshot } = await harness(undefined, snapshotV2());
    const prepared = await service.pickAndInspect();
    if (prepared.status !== "prepared") throw new Error("expected prepared backup");
    const unlocked = await service.unlock(prepared, PASSWORD);
    expect(unlocked.preview).toMatchObject({ appVersion: "0.6.0-alpha.1", noteCount: 1 });
    await expect(service.restore(unlocked, PASSWORD, null)).resolves.toMatchObject({
      status: "restored",
      transactionCount: 1,
      noteCount: 1,
      auditCount: 1
    });
    expect(restoreBackupSnapshot).toHaveBeenCalledWith({
      databaseVersion: 2,
      transactions: [transaction],
      notes: [note],
      auditLogs: snapshotV2().data.auditLogs
    });
  });

  it("previews and restores version-3 tasks with older records", async () => {
    const { service, restoreBackupSnapshot } = await harness(undefined, snapshotV3());
    const prepared = await service.pickAndInspect();
    if (prepared.status !== "prepared") throw new Error("expected prepared backup");
    const unlocked = await service.unlock(prepared, PASSWORD);
    expect(unlocked.preview).toMatchObject({
      appVersion: "0.7.0-alpha.1",
      noteCount: 1,
      taskCount: 1,
      trashCount: 0
    });
    await expect(service.restore(unlocked, PASSWORD, null)).resolves.toMatchObject({
      status: "restored",
      transactionCount: 1,
      noteCount: 1,
      taskCount: 1,
      auditCount: 1
    });
    expect(restoreBackupSnapshot).toHaveBeenCalledWith({
      databaseVersion: 3,
      transactions: [transaction],
      notes: [note],
      tasks: [task],
      auditLogs: snapshotV3().data.auditLogs
    });
  });

  it("previews and restores version-4 weight records", async () => {
    const { service, restoreBackupSnapshot } = await harness(undefined, snapshotV4());
    const prepared = await service.pickAndInspect();
    if (prepared.status !== "prepared") throw new Error("expected prepared backup");
    const unlocked = await service.unlock(prepared, PASSWORD);
    expect(unlocked.preview).toMatchObject({
      appVersion: "0.8.0-alpha.1",
      noteCount: 1,
      taskCount: 1,
      weightCount: 1,
      trashCount: 0,
      trashRetentionDays: 90
    });
    await expect(service.restore(unlocked, PASSWORD, null)).resolves.toMatchObject({
      status: "restored",
      transactionCount: 1,
      noteCount: 1,
      taskCount: 1,
      weightCount: 1,
      auditCount: 1
    });
    expect(restoreBackupSnapshot).toHaveBeenCalledWith({
      databaseVersion: 4,
      transactions: [transaction],
      notes: [note],
      tasks: [task],
      weights: [weight],
      auditLogs: snapshotV4().data.auditLogs
    });
  });

  it("does not touch settings or data when safety-copy saving is cancelled", async () => {
    const { service, restoreBackupSnapshot, writeSetting } = await harness({ safetyCancelled: true });
    const prepared = await service.pickAndInspect();
    if (prepared.status !== "prepared") throw new Error("expected prepared backup");
    const unlocked = await service.unlock(prepared, PASSWORD);

    await expect(service.restore(unlocked, PASSWORD, null)).resolves.toEqual({ status: "cancelled" });
    expect(writeSetting).not.toHaveBeenCalled();
    expect(restoreBackupSnapshot).not.toHaveBeenCalled();
  });

  it("restores the old setting when the database transaction fails", async () => {
    const { service, writeSetting } = await harness({ restoreFails: true });
    const prepared = await service.pickAndInspect();
    if (prepared.status !== "prepared") throw new Error("expected prepared backup");
    const unlocked = await service.unlock(prepared, PASSWORD);

    await expect(service.restore(unlocked, PASSWORD, 90)).rejects.toThrow("restore failed");
    expect(writeSetting.mock.calls).toEqual([[30], [90]]);
  });
});
