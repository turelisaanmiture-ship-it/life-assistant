import { Capacitor } from "@capacitor/core";
import type { SelectedBackupFile } from "./backup-file-reader.js";
import { validateBackupFile } from "./backup-file-reader.js";
import {
  isNativeCancellation,
  NativeBackupFile,
  type NativeBackupDirectoryStatus,
  type NativeBackupFilePlugin
} from "./backup-native-plugin.js";

export type BackupDirectoryFile = {
  documentId: string;
  fileName: string;
  mimeType: string | null;
  sizeBytes: number;
  modifiedAt: number | null;
};

export type BackupDirectoryStatus = {
  supported: boolean;
  configured: boolean;
  displayPath: string | null;
  files: BackupDirectoryFile[];
};

export type BackupDirectoryConfigurationResult =
  | { status: "cancelled" }
  | { status: "configured"; directory: BackupDirectoryStatus };

export const EMPTY_BACKUP_DIRECTORY: BackupDirectoryStatus = {
  supported: false,
  configured: false,
  displayPath: null,
  files: []
};

export class BackupDirectoryService {
  constructor(
    private readonly gateway: NativeBackupFilePlugin = NativeBackupFile,
    private readonly isNative: () => boolean = () => Capacitor.isNativePlatform()
  ) {}

  async status(): Promise<BackupDirectoryStatus> {
    if (!this.isNative()) return EMPTY_BACKUP_DIRECTORY;
    return normalizeStatus(await this.gateway.directoryStatus());
  }

  async configure(): Promise<BackupDirectoryConfigurationResult> {
    if (!this.isNative()) return { status: "configured", directory: EMPTY_BACKUP_DIRECTORY };
    try {
      return {
        status: "configured",
        directory: normalizeStatus(await this.gateway.configureDirectory())
      };
    } catch (error) {
      if (isNativeCancellation(error)) return { status: "cancelled" };
      throw error;
    }
  }

  async read(file: BackupDirectoryFile): Promise<SelectedBackupFile> {
    if (!this.isNative()) throw new Error("当前平台不支持专属备份文件夹");
    const result = await this.gateway.readDirectoryFile({ documentId: file.documentId });
    validateBackupFile(result.fileName, result.contents);
    return {
      status: "selected",
      fileName: result.fileName,
      mimeType: result.mimeType ?? null,
      contents: result.contents,
      uri: result.uri
    };
  }
}

export const backupDirectoryService = new BackupDirectoryService();

function normalizeStatus(value: NativeBackupDirectoryStatus): BackupDirectoryStatus {
  if (!value.configured) {
    return { supported: true, configured: false, displayPath: null, files: [] };
  }
  if (typeof value.displayPath !== "string" || !value.displayPath.trim()) {
    throw new Error("系统没有返回有效的备份文件夹名称");
  }
  const files = (value.files ?? []).map((file) => {
    if (!file.documentId || !file.fileName || !Number.isSafeInteger(file.sizeBytes) || file.sizeBytes < 0) {
      throw new Error("系统返回了无效的备份文件信息");
    }
    return {
      documentId: file.documentId,
      fileName: file.fileName,
      mimeType: file.mimeType ?? null,
      sizeBytes: file.sizeBytes,
      modifiedAt: typeof file.modifiedAt === "number" && Number.isFinite(file.modifiedAt) && file.modifiedAt > 0
        ? file.modifiedAt
        : null
    };
  }).sort((left, right) => (right.modifiedAt ?? 0) - (left.modifiedAt ?? 0));
  return {
    supported: true,
    configured: true,
    displayPath: value.displayPath,
    files
  };
}
