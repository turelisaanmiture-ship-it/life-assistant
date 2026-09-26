import { useState } from "react";
import { IonButton } from "@ionic/react";
import { useTransactions } from "../app/TransactionsProvider.js";
import { ledgerView, searchTransactions } from "../domain/ledger.js";
import { searchNotes } from "../domain/notes.js";
import { searchTasks } from "../domain/tasks.js";
import { searchWeights } from "../domain/weights.js";
import { TRASH_RETENTION_OPTIONS, parseTrashRetentionDays } from "../domain/trash-retention.js";
import { NoteList } from "../features/notes/NoteList.js";
import { TransactionList } from "../features/transactions/TransactionList.js";
import { TaskList } from "../features/tasks/TaskList.js";
import { WeightList } from "../features/weights/WeightList.js";
import { LoadState } from "../shared/LoadState.js";
import { Page } from "../shared/Page.js";
import { RecordDetailModal, type RecordDetail } from "../shared/RecordDetailModal.js";

export function TrashPage() {
  const { rows, notes, tasks, weights, now, ready, loading, busy, requestEmptyTrash, trashRetentionDays, setTrashRetentionDays } = useTransactions();
  const [keyword, setKeyword] = useState("");
  const [detail, setDetail] = useState<RecordDetail | null>(null);
  const deletedTransactions = searchTransactions(ledgerView(rows, now).deleted, keyword);
  const deletedNotes = searchNotes(notes.filter((row) => row.deletedAt !== null), keyword, "all");
  const deletedTasks = searchTasks(tasks.filter((row) => row.deletedAt !== null), keyword, "all");
  const deletedWeights = searchWeights(weights.filter((row) => row.deletedAt !== null), keyword);
  const trashCount = ledgerView(rows, now).deleted.length + notes.filter((row) => row.deletedAt !== null).length + tasks.filter((row) => row.deletedAt !== null).length + weights.filter((row) => row.deletedAt !== null).length;

  return <Page title="回收站" backHref="/profile" contentClassName="trash-page"
    end={trashCount > 0 ? <IonButton color="danger" disabled={loading} onClick={() => requestEmptyTrash(trashCount)}>清空</IonButton> : undefined}>
    <LoadState />
    <section className="surface retention-card">
      <label>自动清理<select aria-label="回收站自动清理" disabled={busy} value={trashRetentionDays ?? "off"}
        onChange={(event) => void setTrashRetentionDays(parseTrashRetentionDays(event.target.value))}>
        {TRASH_RETENTION_OPTIONS.map((option) => <option key={option.value ?? "off"} value={option.value ?? "off"}>{option.label}</option>)}
      </select></label>
      <p>{trashRetentionDays === null ? "自动清理已关闭。" : `内容进入回收站超过 ${trashRetentionDays} 天后会自动彻底删除。`}彻底删除后无法恢复。</p>
    </section>
    <label className="search-field"><span className="sr-only">搜索回收站</span><input type="search" placeholder="搜索回收站" value={keyword} onChange={(event) => setKeyword(event.target.value)} /></label>
    {ready && deletedTransactions.length === 0 && deletedNotes.length === 0 && deletedTasks.length === 0 && deletedWeights.length === 0
      ? <div className="surface empty"><span>{keyword ? "没有匹配的内容。" : "回收站是空的。"}</span></div>
      : ready && <div className="trash-groups surface">
          {deletedTransactions.length > 0 && <section><h2>账目 <span>{deletedTransactions.length}</span></h2><TransactionList rows={deletedTransactions} onOpen={(value) => setDetail({ type: "transaction", value })} /></section>}
          {deletedNotes.length > 0 && <section><h2>随手记 <span>{deletedNotes.length}</span></h2><NoteList rows={deletedNotes} onOpen={(value) => setDetail({ type: "note", value })} /></section>}
          {deletedTasks.length > 0 && <section><h2>待办与目标 <span>{deletedTasks.length}</span></h2><TaskList rows={deletedTasks} onOpen={(value) => setDetail({ type: "task", value })} /></section>}
          {deletedWeights.length > 0 && <section><h2>体重记录 <span>{deletedWeights.length}</span></h2><WeightList rows={deletedWeights} onOpen={(value) => setDetail({ type: "weight", value })} /></section>}
        </div>}
    <RecordDetailModal detail={detail} onClose={() => setDetail(null)} />
  </Page>;
}
