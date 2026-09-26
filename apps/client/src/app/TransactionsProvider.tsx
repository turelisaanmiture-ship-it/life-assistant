import { createContext, useCallback, useContext, useEffect, useRef, useState, type ReactNode } from "react";
import { IonAlert, IonToast } from "@ionic/react";
import type { LifeNote, LifeTask, Transaction, WeightRecord } from "@life-assistant/contracts";
import type { TransactionsService } from "../application/transactions-service.js";
import type { TransactionDraft } from "../domain/ledger.js";
import type { NoteDraft } from "../domain/notes.js";
import type { TaskDraft } from "../domain/tasks.js";
import type { WeightDraft } from "../domain/weights.js";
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
  | { kind: "soft-delete"; target: "transaction"; row: Transaction }
  | { kind: "hard-delete"; target: "transaction"; row: Transaction }
  | { kind: "soft-delete"; target: "note"; row: LifeNote }
  | { kind: "hard-delete"; target: "note"; row: LifeNote }
  | { kind: "soft-delete"; target: "task"; row: LifeTask }
  | { kind: "hard-delete"; target: "task"; row: LifeTask }
  | { kind: "soft-delete"; target: "weight"; row: WeightRecord }
  | { kind: "hard-delete"; target: "weight"; row: WeightRecord }
  | { kind: "empty-trash"; count: number };

type UndoRecord =
  | { target: "transaction"; row: Transaction }
  | { target: "note"; row: LifeNote }
  | { target: "task"; row: LifeTask }
  | { target: "weight"; row: WeightRecord };

interface LedgerContext {
  rows: Transaction[];
  notes: LifeNote[];
  tasks: LifeTask[];
  weights: WeightRecord[];
  now: Date;
  ready: boolean;
  loading: boolean;
  busy: boolean;
  error: string | null;
  reload: () => Promise<void>;
  create: (draft: TransactionDraft, key: string) => Promise<boolean>;
  createNote: (draft: NoteDraft, key: string) => Promise<boolean>;
  updateNote: (row: LifeNote, draft: NoteDraft) => Promise<boolean>;
  requestDeleteNote: (row: LifeNote) => void;
  requestHardDeleteNote: (row: LifeNote) => void;
  restoreNote: (row: LifeNote) => Promise<boolean>;
  createTask: (draft: TaskDraft, key: string) => Promise<boolean>;
  updateTask: (row: LifeTask, draft: TaskDraft) => Promise<boolean>;
  completeTask: (row: LifeTask) => Promise<boolean>;
  reopenTask: (row: LifeTask) => Promise<boolean>;
  requestDeleteTask: (row: LifeTask) => void;
  requestHardDeleteTask: (row: LifeTask) => void;
  restoreTask: (row: LifeTask) => Promise<boolean>;
  createWeight: (draft: WeightDraft, key: string) => Promise<boolean>;
  updateWeight: (row: WeightRecord, draft: WeightDraft) => Promise<boolean>;
  requestDeleteWeight: (row: WeightRecord) => void;
  requestHardDeleteWeight: (row: WeightRecord) => void;
  restoreWeight: (row: WeightRecord) => Promise<boolean>;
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
  const [notes, setNotes] = useState<LifeNote[]>([]);
  const [tasks, setTasks] = useState<LifeTask[]>([]);
  const [weights, setWeights] = useState<WeightRecord[]>([]);
  const [now, setNow] = useState(() => new Date());
  const [ready, setReady] = useState(false);
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState("");
  const [pendingAction, setPendingAction] = useState<PendingAction | null>(null);
  const [undoRecord, setUndoRecord] = useState<UndoRecord | null>(null);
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
      const nextNotes = await service.listNotes();
      const nextTasks = await service.listTasks();
      const nextWeights = await service.listWeights();
      if (request !== generation.current) return;
      setRows(next);
      setNotes(nextNotes);
      setTasks(nextTasks);
      setWeights(nextWeights);
      setNow(new Date());
      setReady(true);
      setError(null);
      if (purged > 0) {
        setUndoRecord(null);
        setNotice(`已自动彻底删除 ${purged} 条到期内容`);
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

  async function mutate<T>(operation: () => Promise<T>, message: string, undo: UndoRecord | null = null) {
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
    setUndoRecord(undo);
    setNotice(message);
    await reload();
    locked.current = false;
    setBusy(false);
    return true;
  }

  function restore(row: Transaction) {
    return mutate(() => service.restore(row.id), "记录已恢复");
  }

  function restoreNote(row: LifeNote) {
    return mutate(() => service.restoreNote(row.id), "随手记已恢复");
  }

  function restoreTask(row: LifeTask) {
    return mutate(() => service.restoreTask(row.id), "待办已恢复");
  }

  function restoreWeight(row: WeightRecord) {
    return mutate(() => service.restoreWeight(row.id), "体重记录已恢复");
  }

  async function updateTrashRetentionDays(days: TrashRetentionDays): Promise<boolean> {
    if (!writeTrashRetentionDays(days)) {
      setError("无法保存自动清理设置");
      return false;
    }
    setTrashRetentionState(days);
    if (days === null) {
      setUndoRecord(null);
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
          const nextNotes = await service.listNotes();
          const nextTasks = await service.listTasks();
          const nextWeights = await service.listWeights();
          if (request === generation.current) {
            setRows(next);
            setNotes(nextNotes);
            setTasks(nextTasks);
            setWeights(nextWeights);
            setNow(new Date());
            setReady(true);
            setTrashRetentionState(unlocked.preview.trashRetentionDays);
            setUndoRecord(null);
            setNotice(`已恢复 ${result.transactionCount} 笔账目、${result.noteCount} 条随手记、${result.taskCount} 项待办、${result.weightCount} 条体重`);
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

  const pendingLabel = pendingAction && pendingAction.kind !== "empty-trash"
    ? pendingAction.target === "note" ? "随手记" : pendingAction.target === "task" ? "待办" : pendingAction.target === "weight" ? "体重记录" : "记录"
    : "记录";
  const confirmation = pendingAction?.kind === "soft-delete"
    ? {
        header: "移入回收站？",
        message: `${pendingLabel}会从当前列表中隐藏，之后可以在回收站恢复。`,
        confirm: "移入回收站"
      }
    : pendingAction?.kind === "hard-delete"
      ? {
          header: `彻底删除这条${pendingLabel}？`,
          message: `${pendingLabel}及相关操作记录都会从本机删除，之后无法恢复。`,
          confirm: "彻底删除"
        }
      : {
          header: "清空回收站？",
          message: `将彻底删除 ${pendingAction?.count ?? 0} 条内容及相关操作记录，之后无法恢复。`,
          confirm: "清空回收站"
        };

  function confirmPendingAction() {
    const action = pendingAction;
    if (!action) return;
    if (action.kind === "soft-delete") {
      if (action.target === "note") {
        void mutate(() => service.removeNote(action.row.id), "随手记已移入回收站", { target: "note", row: action.row });
      } else if (action.target === "task") {
        void mutate(() => service.removeTask(action.row.id), "待办已移入回收站", { target: "task", row: action.row });
      } else if (action.target === "weight") {
        void mutate(() => service.removeWeight(action.row.id), "体重记录已移入回收站", { target: "weight", row: action.row });
      } else {
        void mutate(() => service.remove(action.row.id), "账目已移入回收站", { target: "transaction", row: action.row });
      }
    } else if (action.kind === "hard-delete") {
      void mutate(
        () => action.target === "note"
          ? service.hardDeleteNote(action.row.id)
          : action.target === "task" ? service.hardDeleteTask(action.row.id)
          : action.target === "weight" ? service.hardDeleteWeight(action.row.id) : service.hardDelete(action.row.id),
        `${action.target === "note" ? "随手记" : action.target === "task" ? "待办" : action.target === "weight" ? "体重记录" : "账目"}已彻底删除`
      );
    } else {
      void mutate(() => service.emptyTrash(), `已彻底删除 ${action.count} 条内容`);
    }
  }

  return (
    <Context.Provider value={{
      rows, notes, tasks, weights, now, ready, loading, busy: busy || pendingAction !== null, error, reload,
      create: (draft, key) => mutate(() => service.create(draft, key), "已保存到本机"),
      createNote: (draft, key) => mutate(() => service.createNote(draft, key), "随手记已保存到本机"),
      updateNote: (row, draft) => mutate(() => service.updateNote(row.id, draft), "随手记已更新"),
      requestDelete: (row) => {
        if (!locked.current && pendingAction === null) setPendingAction({ kind: "soft-delete", target: "transaction", row });
      },
      requestHardDelete: (row) => {
        if (!locked.current && pendingAction === null) setPendingAction({ kind: "hard-delete", target: "transaction", row });
      },
      requestDeleteNote: (row) => {
        if (!locked.current && pendingAction === null) setPendingAction({ kind: "soft-delete", target: "note", row });
      },
      requestHardDeleteNote: (row) => {
        if (!locked.current && pendingAction === null) setPendingAction({ kind: "hard-delete", target: "note", row });
      },
      createTask: (draft, key) => mutate(() => service.createTask(draft, key), "待办已保存到本机"),
      updateTask: (row, draft) => mutate(() => service.updateTask(row.id, draft), "待办已更新"),
      completeTask: (row) => mutate(() => service.completeTask(row.id), "已标记完成"),
      reopenTask: (row) => mutate(() => service.reopenTask(row.id), "已重新打开"),
      requestDeleteTask: (row) => {
        if (!locked.current && pendingAction === null) setPendingAction({ kind: "soft-delete", target: "task", row });
      },
      requestHardDeleteTask: (row) => {
        if (!locked.current && pendingAction === null) setPendingAction({ kind: "hard-delete", target: "task", row });
      },
      restoreTask,
      createWeight: (draft, key) => mutate(() => service.createWeight(draft, key), "体重已保存到本机"),
      updateWeight: (row, draft) => mutate(() => service.updateWeight(row.id, draft), "体重记录已更新"),
      requestDeleteWeight: (row) => {
        if (!locked.current && pendingAction === null) setPendingAction({ kind: "soft-delete", target: "weight", row });
      },
      requestHardDeleteWeight: (row) => {
        if (!locked.current && pendingAction === null) setPendingAction({ kind: "hard-delete", target: "weight", row });
      },
      restoreWeight,
      requestEmptyTrash: (count) => {
        if (!locked.current && pendingAction === null && count > 0) setPendingAction({ kind: "empty-trash", count });
      },
      restore,
      restoreNote,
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
        buttons={undoRecord ? [{ text: "撤销", handler: () => {
          if (undoRecord.target === "note") void restoreNote(undoRecord.row);
          else if (undoRecord.target === "task") void restoreTask(undoRecord.row);
          else if (undoRecord.target === "weight") void restoreWeight(undoRecord.row);
          else void restore(undoRecord.row);
        } }] : [{ text: "关闭", role: "cancel" }]} />
    </Context.Provider>
  );
}

export function useTransactions(): LedgerContext {
  const context = useContext(Context);
  if (!context) throw new Error("TransactionsProvider is required");
  return context;
}
