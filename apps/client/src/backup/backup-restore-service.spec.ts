import type { BackupSnapshotV1 } from "@life-assistant/contracts";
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

async function harness(options?: { safetyCancelled?: boolean; restoreFails?: boolean }) {
  const contents = await encryptBackup(snapshot(), PASSWORD);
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
