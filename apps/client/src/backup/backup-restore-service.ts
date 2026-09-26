import type { BackupSnapshot, TrashRetentionDays } from "@life-assistant/contracts";
import type { BackupRepositorySnapshot } from "../domain/transactions-repository.js";
import { writeTrashRetentionDays } from "../domain/trash-retention.js";
import type { BackupFileReader } from "./backup-file-reader.js";
import type { SelectedBackupFile } from "./backup-file-reader.js";
import type { BackupCreationResult } from "./backup-service.js";
import { decryptBackup, inspectBackup, type BackupInspection } from "./encrypted-backup.js";

export type PreparedBackup = {
  status: "prepared";
  fileName: string;
  mimeType: string | null;
  sizeBytes: number;
  sha256: string;
  inspection: BackupInspection;
  contents: string;
};

export type BackupPreparationResult = PreparedBackup | { status: "cancelled" };

export type UnlockedBackup = {
  prepared: PreparedBackup;
  snapshot: BackupSnapshot;
  preview: {
    appVersion: string;
    createdAt: string;
    activeCount: number;
    trashCount: number;
    noteCount: number;
    taskCount: number;
    weightCount: number;
    auditCount: number;
    trashRetentionDays: TrashRetentionDays;
  };
};

export type BackupRestoreResult =
  | { status: "cancelled" }
  | {
      status: "restored";
      transactionCount: number;
      noteCount: number;
      taskCount: number;
      weightCount: number;
      auditCount: number;
      safetyBackup: Extract<BackupCreationResult, { status: "saved" }>;
    };

export interface BackupRestoreTarget {
  restoreBackupSnapshot(snapshot: BackupRepositorySnapshot): Promise<void>;
}

export interface SafetyBackupCreator {
  createPreRestoreBackup(
    password: string,
    trashRetentionDays: TrashRetentionDays
  ): Promise<BackupCreationResult>;
}

export class BackupRestoreService {
  constructor(
    private readonly reader: BackupFileReader,
    private readonly target: BackupRestoreTarget,
    private readonly backupService: SafetyBackupCreator,
    private readonly writeSetting: (days: TrashRetentionDays) => boolean = writeTrashRetentionDays
  ) {}

  async pickAndInspect(): Promise<BackupPreparationResult> {
    const picked = await this.reader.pick();
    if (picked.status === "cancelled") return picked;
    return this.inspectSelected(picked);
  }

  async inspectSelected(picked: SelectedBackupFile): Promise<PreparedBackup> {
    const bytes = new TextEncoder().encode(picked.contents);
    const digest = await crypto.subtle.digest("SHA-256", bytes);
    return {
      status: "prepared",
      fileName: picked.fileName,
      mimeType: picked.mimeType,
      sizeBytes: bytes.byteLength,
      sha256: bytesToHex(new Uint8Array(digest)),
      inspection: inspectBackup(picked.contents),
      contents: picked.contents
    };
  }

  async unlock(prepared: PreparedBackup, password: string): Promise<UnlockedBackup> {
    const snapshot = await decryptBackup(prepared.contents, password);
    const activeCount = snapshot.data.transactions.filter((row) => !row.deletedAt).length;
    const noteCount = snapshot.schemaVersion === 2 || snapshot.schemaVersion === 3 || snapshot.schemaVersion === 4
      ? snapshot.data.notes.length : 0;
    const taskCount = snapshot.schemaVersion === 3 || snapshot.schemaVersion === 4 ? snapshot.data.tasks.length : 0;
    const weightCount = snapshot.schemaVersion === 4 ? snapshot.data.weights.length : 0;
    const deletedNotes = snapshot.schemaVersion === 2 || snapshot.schemaVersion === 3 || snapshot.schemaVersion === 4
      ? snapshot.data.notes.filter((row) => row.deletedAt).length : 0;
    const deletedTasks = snapshot.schemaVersion === 3 || snapshot.schemaVersion === 4
      ? snapshot.data.tasks.filter((row) => row.deletedAt).length : 0;
    const deletedWeights = snapshot.schemaVersion === 4
      ? snapshot.data.weights.filter((row) => row.deletedAt).length : 0;
    return {
      prepared,
      snapshot,
      preview: {
        appVersion: snapshot.app.version,
        createdAt: snapshot.createdAt,
        activeCount,
        trashCount: snapshot.data.transactions.length - activeCount + deletedNotes + deletedTasks + deletedWeights,
        noteCount,
        taskCount,
        weightCount,
        auditCount: snapshot.data.auditLogs.length,
        trashRetentionDays: snapshot.data.settings.trashRetentionDays
      }
    };
  }

  async restore(
    unlocked: UnlockedBackup,
    password: string,
    currentTrashRetentionDays: TrashRetentionDays
  ): Promise<BackupRestoreResult> {
    const safetyBackup = await this.backupService.createPreRestoreBackup(
      password,
      currentTrashRetentionDays
    );
    if (safetyBackup.status === "cancelled") return safetyBackup;

    const nextSetting = unlocked.snapshot.data.settings.trashRetentionDays;
    if (!this.writeSetting(nextSetting)) {
      throw new Error("无法保存备份中的自动清理设置，尚未修改现有数据库");
    }
    try {
      const repositorySnapshot: BackupRepositorySnapshot = unlocked.snapshot.schemaVersion === 4
        ? {
            databaseVersion: 4,
            transactions: unlocked.snapshot.data.transactions,
            notes: unlocked.snapshot.data.notes,
            tasks: unlocked.snapshot.data.tasks,
            weights: unlocked.snapshot.data.weights,
            auditLogs: unlocked.snapshot.data.auditLogs
          }
        : unlocked.snapshot.schemaVersion === 3
        ? {
            databaseVersion: 3,
            transactions: unlocked.snapshot.data.transactions,
            notes: unlocked.snapshot.data.notes,
            tasks: unlocked.snapshot.data.tasks,
            auditLogs: unlocked.snapshot.data.auditLogs
          }
        : unlocked.snapshot.schemaVersion === 2
        ? {
            databaseVersion: 2,
            transactions: unlocked.snapshot.data.transactions,
            notes: unlocked.snapshot.data.notes,
            auditLogs: unlocked.snapshot.data.auditLogs
          }
        : {
            databaseVersion: 1,
            transactions: unlocked.snapshot.data.transactions,
            auditLogs: unlocked.snapshot.data.auditLogs
          };
      await this.target.restoreBackupSnapshot(repositorySnapshot);
    } catch (error) {
      if (!this.writeSetting(currentTrashRetentionDays)) {
        throw new Error("恢复事务已回滚，但无法恢复原自动清理设置", { cause: error });
      }
      throw error;
    }
    return {
      status: "restored",
      transactionCount: unlocked.snapshot.data.transactions.length,
      noteCount: unlocked.snapshot.schemaVersion === 2 || unlocked.snapshot.schemaVersion === 3 || unlocked.snapshot.schemaVersion === 4
        ? unlocked.snapshot.data.notes.length : 0,
      taskCount: unlocked.snapshot.schemaVersion === 3 || unlocked.snapshot.schemaVersion === 4 ? unlocked.snapshot.data.tasks.length : 0,
      weightCount: unlocked.snapshot.schemaVersion === 4 ? unlocked.snapshot.data.weights.length : 0,
      auditCount: unlocked.snapshot.data.auditLogs.length,
      safetyBackup
    };
  }
}

function bytesToHex(bytes: Uint8Array): string {
  return Array.from(bytes, (byte) => byte.toString(16).padStart(2, "0")).join("");
}
