import { Capacitor, registerPlugin } from "@capacitor/core";

export type BackupFile = {
  fileName: string;
  mimeType: string;
  contents: string;
};

export type BackupFileSaveResult =
  | { status: "saved"; uri: string | null }
  | { status: "cancelled" };

export interface BackupFileSaver {
  save(file: BackupFile): Promise<BackupFileSaveResult>;
}

interface NativeBackupFilePlugin {
  save(options: BackupFile): Promise<{ uri: string }>;
}

const NativeBackupFile = registerPlugin<NativeBackupFilePlugin>("BackupFile");

export const backupFileSaver: BackupFileSaver = {
  async save(file) {
    if (Capacitor.isNativePlatform()) {
      try {
        const result = await NativeBackupFile.save(file);
        return { status: "saved", uri: result.uri };
      } catch (error) {
        if (isCancellation(error)) return { status: "cancelled" };
        throw error;
      }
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
    return { status: "saved", uri: null };
  }
};

function isCancellation(error: unknown): boolean {
  return typeof error === "object" && error !== null &&
    "code" in error && error.code === "USER_CANCELLED";
}
