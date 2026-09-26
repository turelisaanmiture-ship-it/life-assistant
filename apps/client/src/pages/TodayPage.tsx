import { useMemo, useState } from "react";
import { IonButton, IonIcon } from "@ionic/react";
import { addOutline, createOutline } from "ionicons/icons";
import { useTransactions } from "../app/TransactionsProvider.js";
import { ledgerView } from "../domain/ledger.js";
import { dashboardTasks } from "../domain/tasks.js";
import { currentWeight, formatWeight } from "../domain/weights.js";
import { NoteForm } from "../features/notes/NoteForm.js";
import { TransactionForm } from "../features/transactions/TransactionForm.js";
import { TaskForm } from "../features/tasks/TaskForm.js";
import { TaskList } from "../features/tasks/TaskList.js";
import { WeightForm } from "../features/weights/WeightForm.js";
import { WeightTrend } from "../features/weights/WeightTrend.js";
import { ActivityList, type Activity } from "../shared/ActivityList.js";
import { EditorModal } from "../shared/EditorModal.js";
import { LoadState } from "../shared/LoadState.js";
import { Page } from "../shared/Page.js";
import { RecordDetailModal, type RecordDetail } from "../shared/RecordDetailModal.js";
import { money } from "../shared/format.js";

type Editor = "transaction" | "note" | "task" | "weight" | null;

export function TodayPage() {
  const { rows, notes, tasks, weights, now, ready } = useTransactions();
  const { active, summary } = ledgerView(rows, now);
  const [editor, setEditor] = useState<Editor>(null);
  const [dirty, setDirty] = useState(false);
  const [detail, setDetail] = useState<RecordDetail | null>(null);
  const recent = useMemo<Activity[]>(() => [
    ...active.map((value) => ({ type: "transaction" as const, value })),
    ...notes.filter((row) => row.deletedAt === null).map((value) => ({ type: "note" as const, value }))
  ].sort((left, right) => right.value.occurredAt.localeCompare(left.value.occurredAt)).slice(0, 5), [active, notes]);
  const dateText = new Intl.DateTimeFormat("zh-CN", { month: "long", day: "numeric", weekday: "long" }).format(now);
  const activeTasks = tasks.filter((row) => row.deletedAt === null && row.completedAt === null);
  const taskPreview = dashboardTasks(tasks, now);
  const weightSummary = currentWeight(weights);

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

    <section className="surface today-weight">
      <div className="section-heading"><div><h2>体重趋势</h2><p>{ready ? `${weights.filter((row) => row.deletedAt === null).length} 次记录` : "正在读取"}</p></div>
        <IonButton fill="clear" size="small" onClick={() => setEditor("weight")}>记录</IonButton></div>
      {ready && weightSummary.latest ? <>
        <div className="weight-summary-copy">
          <strong>{formatWeight(weightSummary.latest.weightGrams)}<small> kg</small></strong>
          <span className={weightSummary.changeGrams === null ? "" : weightSummary.changeGrams > 0 ? "up" : weightSummary.changeGrams < 0 ? "down" : "same"}>
            {weightSummary.changeGrams === null ? "首次记录" : `较上次 ${weightSummary.changeGrams > 0 ? "+" : ""}${formatWeight(weightSummary.changeGrams)} kg`}
          </span>
        </div>
        <WeightTrend rows={weights} />
        <IonButton className="today-weight-more" fill="clear" size="small" routerLink="/records?section=weights">查看全部体重</IonButton>
      </> : ready ? <div className="empty compact-empty"><span>还没有体重记录，记录第一次测量吧。</span></div> : null}
    </section>

    <section className="surface today-tasks">
      <div className="section-heading"><div><h2>待办与目标</h2><p>{ready ? `进行中 ${activeTasks.length} 项` : "正在读取"}</p></div>
        <IonButton fill="clear" size="small" onClick={() => setEditor("task")}>添加</IonButton></div>
      {ready && <TaskList rows={taskPreview} compact onOpen={(value) => setDetail({ type: "task", value })}
        emptyText="今天没有待处理事项，留一点时间给自己吧。" />}
      {activeTasks.length > taskPreview.length && <IonButton className="today-tasks-more" fill="clear" size="small" routerLink="/records?section=tasks">查看全部待办</IonButton>}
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
    <EditorModal isOpen={editor === "task"} title="添加待办" dirty={dirty} onClose={closeEditor}>
      <TaskForm editing={null} onDirtyChange={setDirty} onFinished={closeEditor} />
    </EditorModal>
    <EditorModal isOpen={editor === "weight"} title="记录体重" dirty={dirty} onClose={closeEditor}>
      <WeightForm editing={null} onDirtyChange={setDirty} onFinished={closeEditor} />
    </EditorModal>
    <RecordDetailModal detail={detail} onClose={() => setDetail(null)} />
  </Page>;
}
