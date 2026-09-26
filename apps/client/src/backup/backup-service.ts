import {
  BackupSnapshotSchema,
  type BackupSnapshot,
  type TrashRetentionDays
} from "@life-assistant/contracts";
import type { BackupRepositorySnapshot } from "../domain/transactions-repository.js";
import {
  BACKUP_FILE_EXTENSION,
  BACKUP_MIME_TYPE,
  encryptBackup
} from "./encrypted-backup.js";
import type { BackupFileSaver } from "./backup-file-saver.js";

export interface BackupSnapshotSource {
  readBackupSnapshot(): Promise<BackupRepositorySnapshot>;
}

export type BackupCreationResult =
  | { status: "cancelled" }
  | {
      status: "saved";
      fileName: string;
      createdAt: string;
      sizeBytes: number;
      sha256: string;
      transactionCount: number;
      noteCount: number;
      taskCount: number;
      weightCount: number;
      auditCount: number;
      uri: string | null;
    };

export class BackupService {
  constructor(
    private readonly source: BackupSnapshotSource,
    private readonly fileSaver: BackupFileSaver,
    private readonly appVersion: string,
    private readonly now: () => Date = () => new Date()
  ) {}

  async createEncryptedBackup(
    password: string,
    trashRetentionDays: TrashRetentionDays
  ): Promise<BackupCreationResult> {
    return this.create(password, trashRetentionDays, "backup");
  }

  async createPreRestoreBackup(
    password: string,
    trashRetentionDays: TrashRetentionDays
  ): Promise<BackupCreationResult> {
    return this.create(password, trashRetentionDays, "pre-restore");
  }

  private async create(
    password: string,
    trashRetentionDays: TrashRetentionDays,
    purpose: "backup" | "pre-restore"
  ): Promise<BackupCreationResult> {
    const source = await this.source.readBackupSnapshot();
    const now = this.now();
    const createdAt = now.toISOString();
    const snapshot: BackupSnapshot = BackupSnapshotSchema.parse({
      schemaVersion: source.databaseVersion,
      createdAt,
      app: { id: "life-assistant", version: this.appVersion },
      databaseVersion: source.databaseVersion,
      data: {
        transactions: source.transactions,
        ...(source.databaseVersion === 2 || source.databaseVersion === 3 || source.databaseVersion === 4 ? { notes: source.notes } : {}),
        ...(source.databaseVersion === 3 || source.databaseVersion === 4 ? { tasks: source.tasks } : {}),
        ...(source.databaseVersion === 4 ? { weights: source.weights } : {}),
        auditLogs: source.auditLogs,
        settings: { trashRetentionDays }
      }
    });
    const contents = await encryptBackup(snapshot, password);
    const contentsBytes = new TextEncoder().encode(contents);
    const digest = await crypto.subtle.digest("SHA-256", contentsBytes);
    const fileName = backupFileName(now, purpose);
    const saved = await this.fileSaver.save({
      fileName,
      mimeType: BACKUP_MIME_TYPE,
      contents
    });
    if (saved.status === "cancelled") return saved;
    return {
      status: "saved",
      fileName: saved.fileName ?? fileName,
      createdAt,
      sizeBytes: contentsBytes.byteLength,
      sha256: bytesToHex(new Uint8Array(digest)),
      transactionCount: snapshot.data.transactions.length,
      noteCount: snapshot.schemaVersion === 2 || snapshot.schemaVersion === 3 || snapshot.schemaVersion === 4 ? snapshot.data.notes.length : 0,
      taskCount: snapshot.schemaVersion === 3 || snapshot.schemaVersion === 4 ? snapshot.data.tasks.length : 0,
      weightCount: snapshot.schemaVersion === 4 ? snapshot.data.weights.length : 0,
      auditCount: snapshot.data.auditLogs.length,
      uri: saved.uri
    };
  }
}

function backupFileName(createdAt: Date, purpose: "backup" | "pre-restore"): string {
  const stamp = [
    createdAt.getFullYear(),
    pad(createdAt.getMonth() + 1),
    pad(createdAt.getDate())
  ].join("-") + "_" + [
    pad(createdAt.getHours()),
    pad(createdAt.getMinutes()),
    pad(createdAt.getSeconds())
  ].join("-");
  const label = purpose === "pre-restore" ? "restore-point" : "backup";
  return `life-assistant-${label}-${stamp}${BACKUP_FILE_EXTENSION}`;
}

function pad(value: number): string {
  return String(value).padStart(2, "0");
}

function bytesToHex(bytes: Uint8Array): string {
  return Array.from(bytes, (byte) => byte.toString(16).padStart(2, "0")).join("");
}
