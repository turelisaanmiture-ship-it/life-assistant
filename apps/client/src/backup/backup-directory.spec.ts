import { describe, expect, it, vi } from "vitest";
import { BackupDirectoryService, EMPTY_BACKUP_DIRECTORY } from "./backup-directory.js";
import type { NativeBackupFilePlugin } from "./backup-native-plugin.js";

function gateway(overrides: Partial<NativeBackupFilePlugin> = {}): NativeBackupFilePlugin {
  return {
    pick: vi.fn(),
    save: vi.fn(),
    directoryStatus: vi.fn(async () => ({ configured: false, files: [] })),
    configureDirectory: vi.fn(async () => ({ configured: false, files: [] })),
    saveToDirectory: vi.fn(),
    readDirectoryFile: vi.fn(),
    ...overrides
  };
}

describe("BackupDirectoryService", () => {
  it("does not call the native bridge in a browser", async () => {
    const native = gateway();
    const service = new BackupDirectoryService(native, () => false);

    await expect(service.status()).resolves.toEqual(EMPTY_BACKUP_DIRECTORY);
    expect(native.directoryStatus).not.toHaveBeenCalled();
  });

  it("normalizes the configured folder and sorts discovered backups newest first", async () => {
    const service = new BackupDirectoryService(gateway({
      directoryStatus: vi.fn(async () => ({
        configured: true,
        displayPath: "一刻相册 > 生活小助手备份",
        files: [
          { documentId: "old", fileName: "old.labackup", sizeBytes: 12, modifiedAt: 1 },
          { documentId: "new", fileName: "new.labackup", sizeBytes: 34, modifiedAt: 2 }
        ]
      }))
    }), () => true);

    await expect(service.status()).resolves.toMatchObject({
      supported: true,
      configured: true,
      displayPath: "一刻相册 > 生活小助手备份",
      files: [{ documentId: "new" }, { documentId: "old" }]
    });
  });

  it("treats cancelling the one-time folder picker as a normal result", async () => {
    const service = new BackupDirectoryService(gateway({
      configureDirectory: vi.fn(async () => {
        throw Object.assign(new Error("cancelled"), { code: "USER_CANCELLED" });
      })
    }), () => true);

    await expect(service.configure()).resolves.toEqual({ status: "cancelled" });
  });

  it("reads only a discovered document through the native directory bridge", async () => {
    const readDirectoryFile = vi.fn(async () => ({
      fileName: "life-assistant-backup-2026-09-23_12-00-00.labackup",
      mimeType: "application/vnd.life-assistant.backup+json",
      contents: "{}",
      uri: "content://backup/new"
    }));
    const service = new BackupDirectoryService(gateway({ readDirectoryFile }), () => true);

    await expect(service.read({
      documentId: "new",
      fileName: "life-assistant-backup-2026-09-23_12-00-00.labackup",
      mimeType: null,
      sizeBytes: 2,
      modifiedAt: 2
    })).resolves.toMatchObject({ status: "selected", contents: "{}" });
    expect(readDirectoryFile).toHaveBeenCalledWith({ documentId: "new" });
  });
});
