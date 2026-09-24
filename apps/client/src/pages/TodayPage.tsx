import { useMemo, useState } from "react";
import { IonButton, IonIcon } from "@ionic/react";
import { addOutline, createOutline } from "ionicons/icons";
import { useTransactions } from "../app/TransactionsProvider.js";
import { ledgerView } from "../domain/ledger.js";
import { NoteForm } from "../features/notes/NoteForm.js";
import { TransactionForm } from "../features/transactions/TransactionForm.js";
import { ActivityList, type Activity } from "../shared/ActivityList.js";
import { EditorModal } from "../shared/EditorModal.js";
import { LoadState } from "../shared/LoadState.js";
import { Page } from "../shared/Page.js";
import { RecordDetailModal, type RecordDetail } from "../shared/RecordDetailModal.js";
import { money } from "../shared/format.js";

type Editor = "transaction" | "note" | null;

export function TodayPage() {
  const { rows, notes, now, ready } = useTransactions();
  const { active, summary } = ledgerView(rows, now);
  const [editor, setEditor] = useState<Editor>(null);
  const [dirty, setDirty] = useState(false);
  const [detail, setDetail] = useState<RecordDetail | null>(null);
  const recent = useMemo<Activity[]>(() => [
    ...active.map((value) => ({ type: "transaction" as const, value })),
    ...notes.filter((row) => row.deletedAt === null).map((value) => ({ type: "note" as const, value }))
  ].sort((left, right) => right.value.occurredAt.localeCompare(left.value.occurredAt)).slice(0, 5), [active, notes]);
  const dateText = new Intl.DateTimeFormat("zh-CN", { month: "long", day: "numeric", weekday: "long" }).format(now);

  function closeEditor() {
    setEditor(null);
    setDirty(false);
  }

  return <Page title="今天" contentClassName="today-page">
    <p className="page-date">{dateText}</p>
    <LoadState />
    <section className="daily-summary" aria-label="今日财务概览">
      <div className="balance-block">
        <span>今日结余</span>
        <strong data-testid="today-balance">{ready ? money(summary.balanceCents) : "—"}</strong>
      </div>
      <dl>
        <div><dt>支出</dt><dd className="expense" data-testid="today-expense">{ready ? money(summary.expenseCents) : "—"}</dd></div>
        <div><dt>收入</dt><dd className="income" data-testid="today-income">{ready ? money(summary.incomeCents) : "—"}</dd></div>
      </dl>
    </section>

    <section className="quick-actions" aria-label="快捷记录">
      <IonButton onClick={() => setEditor("transaction")}><IonIcon slot="start" icon={addOutline} />记一笔</IonButton>
      <IonButton fill="outline" onClick={() => setEditor("note")}><IonIcon slot="start" icon={createOutline} />写随手记</IonButton>
    </section>

    <section className="surface recent-section">
      <div className="section-heading"><div><h2>最近记录</h2><p>账目与随手记</p></div><IonButton fill="clear" size="small" routerLink="/records">查看全部</IonButton></div>
      {ready && <ActivityList rows={recent} onOpen={setDetail} />}
    </section>

    <EditorModal isOpen={editor === "transaction"} title="记一笔" dirty={dirty} onClose={closeEditor}>
      <TransactionForm mode="editor" onDirtyChange={setDirty} onSaved={closeEditor} />
    </EditorModal>
    <EditorModal isOpen={editor === "note"} title="写随手记" dirty={dirty} onClose={closeEditor}>
      <NoteForm editing={null} mode="editor" onDirtyChange={setDirty} onFinished={closeEditor} />
    </EditorModal>
    <RecordDetailModal detail={detail} onClose={() => setDetail(null)} />
  </Page>;
}
