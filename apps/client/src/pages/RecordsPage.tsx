import { useState } from "react";
import { IonButton } from "@ionic/react";
import type { LifeNote, NoteKind } from "@life-assistant/contracts";
import { useTransactions } from "../app/TransactionsProvider.js";
import { ledgerView, searchTransactions } from "../domain/ledger.js";
import { NOTE_KIND_OPTIONS, searchNotes } from "../domain/notes.js";
import { NoteForm } from "../features/notes/NoteForm.js";
import { NoteList } from "../features/notes/NoteList.js";
import { TransactionList } from "../features/transactions/TransactionList.js";
import { LoadState } from "../shared/LoadState.js";
import { Page } from "../shared/Page.js";

type RecordsSection = "ledger" | "notes" | "trash";

export function RecordsPage() {
  const { rows, notes, now, ready, loading, reload, requestEmptyTrash, trashRetentionDays } = useTransactions();
  const [section, setSection] = useState<RecordsSection>("ledger");
  const [keyword, setKeyword] = useState("");
  const [noteKind, setNoteKind] = useState<NoteKind | "all">("all");
  const [editing, setEditing] = useState<LifeNote | null>(null);
  const view = ledgerView(rows, now);
  const activeNotes = notes.filter((row) => row.deletedAt === null);
  const deletedNotes = notes.filter((row) => row.deletedAt !== null);
  const filteredTransactions = searchTransactions(section === "trash" ? view.deleted : view.active, keyword);
  const filteredNotes = searchNotes(section === "trash" ? deletedNotes : activeNotes, keyword, section === "trash" ? "all" : noteKind);
  const trashCount = view.deleted.length + deletedNotes.length;

  function switchSection(next: RecordsSection) {
    setSection(next);
    setKeyword("");
    setEditing(null);
  }

  return <Page title="记录">
    <div className="page-heading"><p className="eyebrow">YOUR RECORDS</p><h1>每件小事，都有迹可循。</h1><p>账目与随手记都只保存在当前设备，并可一起备份和恢复。</p></div>
    <LoadState />
    <section className="panel records-panel">
      <div className="panel-heading"><h2>{section === "ledger" ? "我的账本" : section === "notes" ? "随手记" : "回收站"}</h2><div className="panel-actions">
        {section === "trash" && trashCount > 0 && <IonButton fill="clear" color="danger" size="small" disabled={loading} onClick={() => requestEmptyTrash(trashCount)}>清空回收站</IonButton>}
        <IonButton fill="clear" size="small" disabled={loading} onClick={() => void reload()}>刷新</IonButton>
      </div></div>
      <div className="segmented records-segmented" role="group" aria-label="记录类型">
        <button type="button" aria-pressed={section === "ledger"} onClick={() => switchSection("ledger")}>账本</button>
        <button type="button" aria-pressed={section === "notes"} onClick={() => switchSection("notes")}>随手记</button>
        <button type="button" aria-label="回收站" aria-pressed={section === "trash"} onClick={() => switchSection("trash")}>回收站{trashCount > 0 ? <span aria-hidden="true"> {trashCount}</span> : null}</button>
      </div>

      {section === "notes" && <NoteForm editing={editing} onFinished={() => setEditing(null)} />}

      <div className="records-filters">
        <label className="search-field">{section === "ledger" ? "搜索收支记录" : section === "notes" ? "搜索随手记" : "搜索回收站"}
          <input type="search" placeholder={section === "ledger" ? "输入分类或备注关键词" : "输入内容或标签关键词"}
            value={keyword} onChange={(event) => setKeyword(event.target.value)} />
        </label>
        {section === "notes" && <label className="kind-filter">分类筛选<select value={noteKind} onChange={(event) => setNoteKind(event.target.value as NoteKind | "all")}>
          <option value="all">全部分类</option>
          {NOTE_KIND_OPTIONS.map((option) => <option key={option.value} value={option.value}>{option.label}</option>)}
        </select></label>}
      </div>

      {section === "ledger" && <>
        <p className="section-note">记录只保存在当前设备，不与其他设备同步。{ready ? `共 ${filteredTransactions.length} 笔。` : ""}</p>
        {ready && <TransactionList rows={filteredTransactions} emptyText={keyword ? "没有匹配的记录，试试其他关键词。" : "账本还是空的，去“今天”记一笔吧。"} />}
      </>}

      {section === "notes" && <>
        <p className="section-note">支持生活、日记、工作和备忘分类。{ready ? `当前显示 ${filteredNotes.length} 条。` : ""}</p>
        {ready && <NoteList rows={filteredNotes} onEdit={(row) => { setEditing(row); window.scrollTo({ top: 0, behavior: "smooth" }); }}
          emptyText={keyword || noteKind !== "all" ? "没有匹配的随手记，试试其他条件。" : "还没有随手记，先写下第一条吧。"} />}
      </>}

      {section === "trash" && <>
        <p className="section-note">已删除内容不会参与统计；{trashRetentionDays === null ? "自动清理已关闭" : `超过 ${trashRetentionDays} 天会自动彻底删除`}。</p>
        {ready && filteredTransactions.length === 0 && filteredNotes.length === 0
          ? <div className="empty"><span>{keyword ? "回收站中没有匹配的内容。" : "回收站是空的。"}</span></div>
          : ready && <div className="trash-groups">
              {filteredTransactions.length > 0 && <section><h3>账目 <span>{filteredTransactions.length}</span></h3><TransactionList rows={filteredTransactions} /></section>}
              {filteredNotes.length > 0 && <section><h3>随手记 <span>{filteredNotes.length}</span></h3><NoteList rows={filteredNotes} /></section>}
            </div>}
      </>}
    </section>
  </Page>;
}
