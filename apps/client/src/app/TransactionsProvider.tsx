import { createContext, useCallback, useContext, useEffect, useRef, useState, type ReactNode } from "react";
import { IonAlert, IonToast } from "@ionic/react";
import type { Transaction } from "@life-assistant/contracts";
import type { TransactionsService } from "../application/transactions-service.js";
import type { TransactionDraft } from "../domain/ledger.js";
import {
  readTrashRetentionDays,
  writeTrashRetentionDays,
  type TrashRetentionDays
} from "../domain/trash-retention.js";
import { friendlyError } from "../shared/format.js";
import type { BackupCreationResult, BackupService } from "../backup/backup-service.js";
import {
  EMPTY_BACKUP_DIRECTORY,
  type BackupDirectoryFile,
  type BackupDirectoryService,
  type BackupDirectoryStatus
} from "../backup/backup-directory.js";
import type {
  BackupPreparationResult,
  BackupRestoreResult,
  BackupRestoreService,
  PreparedBackup,
  UnlockedBackup
} from "../backup/backup-restore-service.js";

type PendingAction =
  | { kind: "soft-delete"; row: Transaction }
  | { kind: "hard-delete"; row: Transaction }
  | { kind: "empty-trash"; count: number };

interface LedgerContext {
  rows: Transaction[];
  now: Date;
  ready: boolean;
  loading: boolean;
  busy: boolean;
  error: string | null;
  reload: () => Promise<void>;
  create: (draft: TransactionDraft, key: string) => Promise<boolean>;
  requestDelete: (row: Transaction) => void;
  requestHardDelete: (row: Transaction) => void;
  requestEmptyTrash: (count: number) => void;
  restore: (row: Transaction) => Promise<boolean>;
  trashRetentionDays: TrashRetentionDays;
  setTrashRetentionDays: (days: TrashRetentionDays) => Promise<boolean>;
  backupDirectory: BackupDirectoryStatus;
  refreshBackupDirectory: () => Promise<void>;
  configureBackupDirectory: () => Promise<boolean>;
  createBackup: (password: string) => Promise<BackupCreationResult | null>;
  pickBackup: () => Promise<BackupPreparationResult | null>;
  prepareDirectoryBackup: (file: BackupDirectoryFile) => Promise<BackupPreparationResult | null>;
  unlockBackup: (prepared: PreparedBackup, password: string) => Promise<UnlockedBackup | null>;
  restoreBackup: (
    unlocked: UnlockedBackup,
    password: string
  ) => Promise<BackupRestoreResult | null>;
}
const Context = createContext<LedgerContext | null>(null);

export function TransactionsProvider({
  service,
  backupService,
  backupRestoreService,
  backupDirectoryService,
  children
}: {
  service: TransactionsService;
  backupService: BackupService;
  backupRestoreService: BackupRestoreService;
  backupDirectoryService: BackupDirectoryService;
  children: ReactNode;
}) {
  const [rows, setRows] = useState<Transaction[]>([]);
  const [now, setNow] = useState(() => new Date());
  const [ready, setReady] = useState(false);
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState("");
  const [pendingAction, setPendingAction] = useState<PendingAction | null>(null);
  const [undoRow, setUndoRow] = useState<Transaction | null>(null);
  const [trashRetentionDays, setTrashRetentionState] = useState(readTrashRetentionDays);
  const [backupDirectory, setBackupDirectory] = useState<BackupDirectoryStatus>(EMPTY_BACKUP_DIRECTORY);
  const locked = useRef(false);
  const generation = useRef(0);
  const directoryGeneration = useRef(0);

  const reload = useCallback(async () => {
    const request = ++generation.current;
    setLoading(true);
    try {
      const purged = await service.purgeExpired(trashRetentionDays);
      const next = await service.list();
      if (request !== generation.current) return;
      setRows(next);
      setNow(new Date());
      setReady(true);
      setError(null);
      if (purged > 0) {
        setUndoRow(null);
        setNotice(`已自动彻底删除 ${purged} 笔到期记录`);
      }
    } catch (reason) {
      if (request === generation.current) setError("读取失败：" + friendlyError(reason));
    } finally {
      if (request === generation.current) setLoading(false);
    }
  }, [service, trashRetentionDays]);

  const refreshBackupDirectory = useCallback(async () => {
    const request = ++directoryGeneration.current;
    try {
      const next = await backupDirectoryService.status();
      if (request === directoryGeneration.current) setBackupDirectory(next);
    } catch (reason) {
      if (request === directoryGeneration.current) {
        setBackupDirectory({ supported: true, configured: false, displayPath: null, files: [] });
        setError("无法检查备份文件夹：" + friendlyError(reason));
      }
    }
  }, [backupDirectoryService]);

  useEffect(() => {
    void reload();
    void refreshBackupDirectory();
    const onVisible = () => {
      if (document.visibilityState === "visible") {
        void reload();
        void refreshBackupDirectory();
      }
    };
    const onFocus = () => {
      void reload();
      void refreshBackupDirectory();
    };
    // Refresh derived dates even if the app stays open across midnight or a timezone change.
    const timer = window.setInterval(() => setNow(new Date()), 30_000);
    document.addEventListener("visibilitychange", onVisible);
    window.addEventListener("focus", onFocus);
    return () => {
      generation.current++;
      directoryGeneration.current++;
      window.clearInterval(timer);
      document.removeEventListener("visibilitychange", onVisible);
      window.removeEventListener("focus", onFocus);
    };
  }, [reload, refreshBackupDirectory]);

  async function mutate<T>(operation: () => Promise<T>, message: string, undo: Transaction | null = null) {
    if (locked.current) return false;
    locked.current = true;
    setBusy(true);
    setError(null);
    try {
      await operation();
    } catch (reason) {
      setError(friendlyError(reason));
      setNotice("操作未完成，请查看错误信息");
      locked.current = false;
      setBusy(false);
      return false;
    }
    // A refresh failure must not masquerade as a failed write and invite duplicate entry.
    setUndoRow(undo);
    setNotice(message);
    await reload();
    locked.current = false;
    setBusy(false);
    return true;
  }

  function restore(row: Transaction) {
    return mutate(() => service.restore(row.id), "记录已恢复");
  }

  async function updateTrashRetentionDays(days: TrashRetentionDays): Promise<boolean> {
    if (!writeTrashRetentionDays(days)) {
      setError("无法保存自动清理设置");
      return false;
    }
    setTrashRetentionState(days);
    if (days === null) {
      setUndoRow(null);
      setNotice("回收站自动清理已关闭");
      return true;
    }
    return mutate(
      () => service.purgeExpired(days),
      `回收站将自动清理超过 ${days} 天的记录`
    );
  }

  async function createBackup(password: string): Promise<BackupCreationResult | null> {
    if (locked.current) return null;
    locked.current = true;
    setBusy(true);
    setError(null);
    try {
      const result = await backupService.createEncryptedBackup(password, trashRetentionDays);
      if (result.status === "saved") await refreshBackupDirectory();
      return result;
    } catch (reason) {
      setError("备份失败：" + friendlyError(reason));
      return null;
    } finally {
      locked.current = false;
      setBusy(false);
    }
  }

  async function configureBackupDirectory(): Promise<boolean> {
    if (locked.current) return false;
    locked.current = true;
    setBusy(true);
    setError(null);
    try {
      const result = await backupDirectoryService.configure();
      if (result.status === "cancelled") return false;
      setBackupDirectory(result.directory);
      setNotice("专属备份文件夹已就绪");
      return true;
    } catch (reason) {
      setError("无法设置备份文件夹：" + friendlyError(reason));
      return false;
    } finally {
      locked.current = false;
      setBusy(false);
    }
  }

  async function pickBackup(): Promise<BackupPreparationResult | null> {
    if (locked.current) return null;
    locked.current = true;
    setBusy(true);
    setError(null);
    try {
      return await backupRestoreService.pickAndInspect();
    } catch (reason) {
      setError("无法读取备份：" + friendlyError(reason));
      return null;
    } finally {
      locked.current = false;
      setBusy(false);
    }
  }

  async function prepareDirectoryBackup(
    file: BackupDirectoryFile
  ): Promise<BackupPreparationResult | null> {
    if (locked.current) return null;
    locked.current = true;
    setBusy(true);
    setError(null);
    try {
      const selected = await backupDirectoryService.read(file);
      return await backupRestoreService.inspectSelected(selected);
    } catch (reason) {
      setError("无法读取备份：" + friendlyError(reason));
      await refreshBackupDirectory();
      return null;
    } finally {
      locked.current = false;
      setBusy(false);
    }
  }

  async function unlockBackup(
    prepared: PreparedBackup,
    password: string
  ): Promise<UnlockedBackup | null> {
    if (locked.current) return null;
    locked.current = true;
    setBusy(true);
    setError(null);
    try {
      return await backupRestoreService.unlock(prepared, password);
    } catch (reason) {
      setError("无法验证备份：" + friendlyError(reason));
      return null;
    } finally {
      locked.current = false;
      setBusy(false);
    }
  }

  async function restoreBackup(
    unlocked: UnlockedBackup,
    password: string
  ): Promise<BackupRestoreResult | null> {
    if (locked.current) return null;
    locked.current = true;
    setBusy(true);
    setError(null);
    try {
      let result: BackupRestoreResult;
      try {
        result = await backupRestoreService.restore(
          unlocked,
          password,
          trashRetentionDays
        );
      } catch (reason) {
        setError("恢复失败，现有数据库未被替换：" + friendlyError(reason));
        return null;
      }
      if (result.status === "restored") {
        const request = ++generation.current;
        try {
          const next = await service.list();
          if (request === generation.current) {
            setRows(next);
            setNow(new Date());
            setReady(true);
            setTrashRetentionState(unlocked.preview.trashRetentionDays);
            setUndoRow(null);
            setNotice(`已从备份恢复 ${result.transactionCount} 笔账目`);
          }
        } catch (reason) {
          setError("恢复已完成，但界面刷新失败，请重新打开应用：" + friendlyError(reason));
        }
        await refreshBackupDirectory();
      }
      return result;
    } finally {
      locked.current = false;
      setBusy(false);
    }
  }

  const confirmation = pendingAction?.kind === "soft-delete"
    ? {
        header: "移入回收站？",
        message: "记录会从账本和统计中隐藏，之后可以在回收站恢复。",
        confirm: "移入回收站"
      }
    : pendingAction?.kind === "hard-delete"
      ? {
          header: "彻底删除这条记录？",
          message: "账目及相关操作记录都会从本机删除，之后无法恢复。",
          confirm: "彻底删除"
        }
      : {
          header: "清空回收站？",
          message: `将彻底删除 ${pendingAction?.count ?? 0} 笔记录及相关操作记录，之后无法恢复。`,
          confirm: "清空回收站"
        };

  function confirmPendingAction() {
    const action = pendingAction;
    if (!action) return;
    if (action.kind === "soft-delete") {
      void mutate(() => service.remove(action.row.id), "已移入回收站", action.row);
    } else if (action.kind === "hard-delete") {
      void mutate(() => service.hardDelete(action.row.id), "记录已彻底删除");
    } else {
      void mutate(() => service.emptyTrash(), `已彻底删除 ${action.count} 笔记录`);
    }
  }

  return (
    <Context.Provider value={{
      rows, now, ready, loading, busy: busy || pendingAction !== null, error, reload,
      create: (draft, key) => mutate(() => service.create(draft, key), "已保存到本机"),
      requestDelete: (row) => {
        if (!locked.current && pendingAction === null) setPendingAction({ kind: "soft-delete", row });
      },
      requestHardDelete: (row) => {
        if (!locked.current && pendingAction === null) setPendingAction({ kind: "hard-delete", row });
      },
      requestEmptyTrash: (count) => {
        if (!locked.current && pendingAction === null && count > 0) setPendingAction({ kind: "empty-trash", count });
      },
      restore,
      trashRetentionDays,
      setTrashRetentionDays: updateTrashRetentionDays,
      backupDirectory,
      refreshBackupDirectory,
      configureBackupDirectory,
      createBackup,
      pickBackup,
      prepareDirectoryBackup,
      unlockBackup,
      restoreBackup
    }}>
      {children}
      <IonAlert isOpen={pendingAction !== null} header={confirmation.header}
        message={confirmation.message}
        onDidDismiss={() => setPendingAction(null)}
        buttons={[
          { text: "取消", role: "cancel" },
          { text: confirmation.confirm, role: "destructive", handler: () => {
            // Keep the target and controls locked until the overlay fully dismisses.
            // A late didDismiss must not clear a newly opened confirmation.
            confirmPendingAction();
          } }
        ]} />
      <IonToast isOpen={notice !== ""} message={notice} duration={4500} position="top"
        onDidDismiss={() => setNotice("")}
        buttons={undoRow ? [{ text: "撤销", handler: () => { void restore(undoRow); } }] : [{ text: "关闭", role: "cancel" }]} />
    </Context.Provider>
  );
}

export function useTransactions(): LedgerContext {
  const context = useContext(Context);
  if (!context) throw new Error("TransactionsProvider is required");
  return context;
}
