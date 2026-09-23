import { Capacitor } from "@capacitor/core";
import { NativeBackupFile } from "./backup-native-plugin.js";

export type BackupFile = {
  fileName: string;
  mimeType: string;
  contents: string;
};

export type BackupFileSaveResult =
  | { status: "saved"; uri: string | null; fileName?: string }
  | { status: "cancelled" };

export interface BackupFileSaver {
  save(file: BackupFile): Promise<BackupFileSaveResult>;
}

export const backupFileSaver: BackupFileSaver = {
  async save(file) {
    if (Capacitor.isNativePlatform()) {
      const result = await NativeBackupFile.saveToDirectory(file);
      return { status: "saved", uri: result.uri, fileName: result.fileName };
    }

    const url = URL.createObjectURL(new Blob([file.contents], { type: file.mimeType }));
    const link = document.createElement("a");
    link.href = url;
    link.download = file.fileName;
    link.hidden = true;
    document.body.append(link);
    link.click();
    link.remove();
    window.setTimeout(() => URL.revokeObjectURL(url), 30_000);
    return { status: "saved", uri: null, fileName: file.fileName };
  }
};
