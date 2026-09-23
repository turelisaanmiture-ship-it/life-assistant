import { registerPlugin } from "@capacitor/core";

export type NativeBackupDirectoryFile = {
  documentId: string;
  fileName: string;
  mimeType?: string | null;
  sizeBytes: number;
  modifiedAt: number | null;
};

export type NativeBackupDirectoryStatus = {
  configured: boolean;
  displayPath?: string | null;
  files?: NativeBackupDirectoryFile[];
};

export interface NativeBackupFilePlugin {
  pick(): Promise<{
    fileName: string;
    mimeType?: string | null;
    contents: string;
    uri: string;
  }>;
  save(options: {
    fileName: string;
    mimeType: string;
    contents: string;
  }): Promise<{ uri: string }>;
  directoryStatus(): Promise<NativeBackupDirectoryStatus>;
  configureDirectory(): Promise<NativeBackupDirectoryStatus>;
  saveToDirectory(options: {
    fileName: string;
    mimeType: string;
    contents: string;
  }): Promise<{ uri: string; fileName: string }>;
  readDirectoryFile(options: { documentId: string }): Promise<{
    fileName: string;
    mimeType?: string | null;
    contents: string;
    uri: string;
  }>;
}

export const NativeBackupFile = registerPlugin<NativeBackupFilePlugin>("BackupFile");

export function isNativeCancellation(error: unknown): boolean {
  return typeof error === "object" && error !== null &&
    "code" in error && error.code === "USER_CANCELLED";
}
