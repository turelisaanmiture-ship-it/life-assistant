import type { BackupAuditLog, Transaction } from "@life-assistant/contracts";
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

describe("BackupService", () => {
  it("encrypts a complete repository snapshot before saving it", async () => {
    const createdAt = new Date(2026, 8, 22, 13, 14, 15);
    const source = {
      readBackupSnapshot: vi.fn(async () => ({
        databaseVersion: 1 as const,
        transactions: [transaction],
        auditLogs: [audit]
      }))
    };
    const save = vi.fn(async (_file: BackupFile) => ({
      status: "saved" as const,
      uri: "content://backup"
    }));
    const service = new BackupService(
      source,
      { save },
      "0.4.0-alpha.1",
      () => createdAt
    );

    const result = await service.createEncryptedBackup("正确马电池订书钉-2026", 30);

    expect(result).toMatchObject({
      status: "saved",
      fileName: "life-assistant-backup-2026-09-22_13-14-15.labackup",
      createdAt: createdAt.toISOString(),
      transactionCount: 1,
      auditCount: 1,
      uri: "content://backup"
    });
    const file = save.mock.calls[0]![0];
    expect(file.mimeType).toBe("application/vnd.life-assistant.backup+json");
    expect(file.contents).not.toContain("午饭");
    await expect(decryptBackup(file.contents, "正确马电池订书钉-2026")).resolves.toMatchObject({
      app: { version: "0.4.0-alpha.1" },
      data: { settings: { trashRetentionDays: 30 }, transactions: [transaction] }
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
