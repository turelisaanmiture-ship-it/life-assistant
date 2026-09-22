import { createContext, useCallback, useContext, useEffect, useRef, useState, type ReactNode } from "react";
import { IonAlert, IonToast } from "@ionic/react";
import type { Transaction } from "@life-assistant/contracts";
import type { TransactionsService } from "../application/transactions-service.js";
import type { TransactionDraft } from "../domain/ledger.js";
import { friendlyError } from "../shared/format.js";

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
  restore: (row: Transaction) => Promise<boolean>;
}
const Context = createContext<LedgerContext | null>(null);

export function TransactionsProvider({ service, children }: { service: TransactionsService; children: ReactNode }) {
  const [rows, setRows] = useState<Transaction[]>([]);
  const [now, setNow] = useState(() => new Date());
  const [ready, setReady] = useState(false);
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState("");
  const [pendingDelete, setPendingDelete] = useState<Transaction | null>(null);
  const [undoRow, setUndoRow] = useState<Transaction | null>(null);
  const locked = useRef(false);
  const generation = useRef(0);

  const reload = useCallback(async () => {
    const request = ++generation.current;
    setLoading(true);
    try {
      const next = await service.list();
      if (request !== generation.current) return;
      setRows(next);
      setNow(new Date());
      setReady(true);
      setError(null);
    } catch (reason) {
      if (request === generation.current) setError("读取失败：" + friendlyError(reason));
    } finally {
      if (request === generation.current) setLoading(false);
    }
  }, [service]);

  useEffect(() => {
    void reload();
    const onVisible = () => { if (document.visibilityState === "visible") void reload(); };
    const onFocus = () => { void reload(); };
    // Refresh derived dates even if the app stays open across midnight or a timezone change.
    const timer = window.setInterval(() => setNow(new Date()), 30_000);
    document.addEventListener("visibilitychange", onVisible);
    window.addEventListener("focus", onFocus);
    return () => {
      generation.current++;
      window.clearInterval(timer);
      document.removeEventListener("visibilitychange", onVisible);
      window.removeEventListener("focus", onFocus);
    };
  }, [reload]);

  async function mutate(operation: () => Promise<Transaction>, message: string, undo: Transaction | null = null) {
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

  return (
    <Context.Provider value={{
      rows, now, ready, loading, busy: busy || pendingDelete !== null, error, reload,
      create: (draft, key) => mutate(() => service.create(draft, key), "已保存到本机"),
      requestDelete: (row) => {
        if (!locked.current && pendingDelete === null) setPendingDelete(row);
      },
      restore
    }}>
      {children}
      <IonAlert isOpen={pendingDelete !== null} header="移入回收站？"
        message="记录会从账本和统计中隐藏，之后可以在回收站恢复。"
        onDidDismiss={() => setPendingDelete(null)}
        buttons={[
          { text: "取消", role: "cancel" },
          { text: "移入回收站", role: "destructive", handler: () => {
            const row = pendingDelete;
            // Keep the target and controls locked until the overlay fully dismisses.
            // A late didDismiss must not clear a newly opened confirmation.
            if (row) void mutate(() => service.remove(row.id), "已移入回收站", row);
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
