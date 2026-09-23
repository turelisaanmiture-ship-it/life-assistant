import { Capacitor, registerPlugin } from "@capacitor/core";
import {
  BACKUP_FILE_EXTENSION,
  BACKUP_MIME_TYPE,
  BackupError,
  MAX_BACKUP_FILE_BYTES
} from "./encrypted-backup.js";

export type SelectedBackupFile = {
  status: "selected";
  fileName: string;
  mimeType: string | null;
  contents: string;
  uri: string | null;
};

export type BackupFilePickResult = SelectedBackupFile | { status: "cancelled" };

export interface BackupFileReader {
  pick(): Promise<BackupFilePickResult>;
}

interface NativeBackupFilePlugin {
  pick(): Promise<{
    fileName: string;
    mimeType?: string | null;
    contents: string;
    uri: string;
  }>;
}

const NativeBackupFile = registerPlugin<NativeBackupFilePlugin>("BackupFile");

export const backupFileReader: BackupFileReader = {
  async pick() {
    if (Capacitor.isNativePlatform()) {
      try {
        const result = await NativeBackupFile.pick();
        validateBackupFile(result.fileName, result.contents);
        return {
          status: "selected",
          fileName: result.fileName,
          mimeType: result.mimeType ?? null,
          contents: result.contents,
          uri: result.uri
        };
      } catch (error) {
        if (isCancellation(error)) return { status: "cancelled" };
        throw error;
      }
    }

    return pickBrowserFile();
  }
};

function pickBrowserFile(): Promise<BackupFilePickResult> {
  return new Promise((resolve, reject) => {
    const input = document.createElement("input");
    input.type = "file";
    input.accept = `${BACKUP_FILE_EXTENSION},${BACKUP_MIME_TYPE},application/json`;
    input.hidden = true;
    document.body.append(input);
    let settled = false;

    const finish = (result: BackupFilePickResult) => {
      if (settled) return;
      settled = true;
      window.removeEventListener("focus", onFocus);
      input.remove();
      resolve(result);
    };
    const fail = (error: unknown) => {
      if (settled) return;
      settled = true;
      window.removeEventListener("focus", onFocus);
      input.remove();
      reject(error);
    };
    const onFocus = () => {
      window.setTimeout(() => {
        if (!settled && !input.files?.length) finish({ status: "cancelled" });
      }, 300);
    };

    input.addEventListener("cancel", () => finish({ status: "cancelled" }));
    input.addEventListener("change", () => {
      const file = input.files?.[0];
      if (!file) {
        finish({ status: "cancelled" });
        return;
      }
      if (file.size > MAX_BACKUP_FILE_BYTES) {
        fail(new BackupError("invalid_format", "备份文件超过当前版本支持的大小"));
        return;
      }
      void file.text().then((contents) => {
        validateBackupFile(file.name, contents);
        finish({
          status: "selected",
          fileName: file.name,
          mimeType: file.type || null,
          contents,
          uri: null
        });
      }).catch(fail);
    });
    window.addEventListener("focus", onFocus);
    input.click();
  });
}

function validateBackupFile(fileName: string, contents: string): void {
  if (!fileName.toLowerCase().endsWith(BACKUP_FILE_EXTENSION)) {
    throw new BackupError("invalid_format", "请选择 .labackup 备份文件");
  }
  if (!contents || new TextEncoder().encode(contents).byteLength > MAX_BACKUP_FILE_BYTES) {
    throw new BackupError("invalid_format", "备份文件为空或超过当前版本支持的大小");
  }
}

function isCancellation(error: unknown): boolean {
  return typeof error === "object" && error !== null &&
    "code" in error && error.code === "USER_CANCELLED";
}
