import { IonButton, IonSpinner } from "@ionic/react";
import { useTransactions } from "../app/TransactionsProvider.js";

export function LoadState() {
  const { error, loading, ready, reload } = useTransactions();
  return <>
    {error && <div className="error" role="alert">
      <span>{error}{ready ? "；当前显示上一次读取的数据。" : ""}</span>
      <IonButton fill="clear" size="small" disabled={loading} onClick={() => void reload()}>重试</IonButton>
    </div>}
    {loading && <p className="loading-state" role="status"><IonSpinner name="dots" />正在读取本地记录…</p>}
  </>;
}
