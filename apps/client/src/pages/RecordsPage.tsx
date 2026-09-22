import { useState } from "react";
import { IonButton } from "@ionic/react";
import { useTransactions } from "../app/TransactionsProvider.js";
import { ledgerView, searchTransactions } from "../domain/ledger.js";
import { TransactionList } from "../features/transactions/TransactionList.js";
import { LoadState } from "../shared/LoadState.js";
import { Page } from "../shared/Page.js";

export function RecordsPage() {
  const { rows, now, ready, loading, reload, requestEmptyTrash, trashRetentionDays } = useTransactions();
  const [trash, setTrash] = useState(false);
  const [keyword, setKeyword] = useState("");
  const view = ledgerView(rows, now);
  const filtered = searchTransactions(trash ? view.deleted : view.active, keyword);
  return <Page title="记录">
    <div className="page-heading"><p className="eyebrow">YOUR LEDGER</p><h1>每一笔，都在这里。</h1><p>当前展示收支记录；计划、日记和完整操作历史将在后续接入。</p></div>
    <LoadState />
    <section className="panel">
      <div className="panel-heading"><h2>{trash ? "回收站" : "我的账本"}</h2><div className="panel-actions">
        {trash && view.deleted.length > 0 && <IonButton fill="clear" color="danger" size="small" disabled={loading} onClick={() => requestEmptyTrash(view.deleted.length)}>清空回收站</IonButton>}
        <IonButton fill="clear" size="small" disabled={loading} onClick={() => void reload()}>刷新</IonButton>
      </div></div>
      <div className="segmented" role="group" aria-label="记录范围">
        <button type="button" aria-pressed={!trash} onClick={() => setTrash(false)}>账本</button>
        <button type="button" aria-pressed={trash} onClick={() => setTrash(true)}>回收站</button>
      </div>
      <label className="search-field">搜索收支记录<input type="search" placeholder="输入分类或备注关键词" value={keyword} onChange={(event) => setKeyword(event.target.value)} /></label>
      <p className="section-note">{trash
        ? `已删除记录不计入统计；${trashRetentionDays === null ? "自动清理已关闭" : `超过 ${trashRetentionDays} 天会自动彻底删除`}。`
        : "记录只保存在当前设备，不与其他设备同步。"} {ready ? "共 " + filtered.length + " 笔" : ""}</p>
      {ready && <TransactionList rows={filtered} emptyText={keyword ? "没有匹配的记录，试试其他关键词。" : trash ? "回收站是空的。" : "账本还是空的，去“今天”记一笔吧。"} />}
    </section>
  </Page>;
}
