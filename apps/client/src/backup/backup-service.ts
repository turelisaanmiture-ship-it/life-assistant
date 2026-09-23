import {
  BackupSnapshotV1Schema,
  type BackupSnapshotV1,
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
    const createdAt = this.now().toISOString();
    const snapshot: BackupSnapshotV1 = BackupSnapshotV1Schema.parse({
      schemaVersion: 1,
      createdAt,
      app: { id: "life-assistant", version: this.appVersion },
      databaseVersion: source.databaseVersion,
      data: {
        transactions: source.transactions,
        auditLogs: source.auditLogs,
        settings: { trashRetentionDays }
      }
    });
    const contents = await encryptBackup(snapshot, password);
    const contentsBytes = new TextEncoder().encode(contents);
    const digest = await crypto.subtle.digest("SHA-256", contentsBytes);
    const fileName = backupFileName(createdAt, purpose);
    const saved = await this.fileSaver.save({
      fileName,
      mimeType: BACKUP_MIME_TYPE,
      contents
    });
    if (saved.status === "cancelled") return saved;
    return {
      status: "saved",
      fileName,
      createdAt,
      sizeBytes: contentsBytes.byteLength,
      sha256: bytesToHex(new Uint8Array(digest)),
      transactionCount: snapshot.data.transactions.length,
      auditCount: snapshot.data.auditLogs.length,
      uri: saved.uri
    };
  }
}

function backupFileName(createdAt: string, purpose: "backup" | "pre-restore"): string {
  const stamp = createdAt.replace(/[-:]/g, "").replace("T", "-").replace(/\.\d{3}Z$/, "Z");
  return `life-assistant-${purpose}-${stamp}${BACKUP_FILE_EXTENSION}`;
}

function bytesToHex(bytes: Uint8Array): string {
  return Array.from(bytes, (byte) => byte.toString(16).padStart(2, "0")).join("");
}
