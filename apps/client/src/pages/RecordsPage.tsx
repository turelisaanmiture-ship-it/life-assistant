import { useEffect, useState } from "react";
import { IonButton, IonIcon } from "@ionic/react";
import { addOutline, trashOutline } from "ionicons/icons";
import { useLocation } from "react-router-dom";
import type { LifeNote, LifeTask, NoteKind, WeightRecord } from "@life-assistant/contracts";
import { useTransactions } from "../app/TransactionsProvider.js";
import { ledgerView, searchTransactions } from "../domain/ledger.js";
import { NOTE_KIND_OPTIONS, searchNotes } from "../domain/notes.js";
import { searchTasks, type TaskFilter } from "../domain/tasks.js";
import { searchWeights } from "../domain/weights.js";
import { NoteForm } from "../features/notes/NoteForm.js";
import { NoteList } from "../features/notes/NoteList.js";
import { TransactionForm } from "../features/transactions/TransactionForm.js";
import { TransactionList } from "../features/transactions/TransactionList.js";
import { TaskForm } from "../features/tasks/TaskForm.js";
import { TaskList } from "../features/tasks/TaskList.js";
import { WeightForm } from "../features/weights/WeightForm.js";
import { WeightList } from "../features/weights/WeightList.js";
import { EditorModal } from "../shared/EditorModal.js";
import { LoadState } from "../shared/LoadState.js";
import { Page } from "../shared/Page.js";
import { RecordDetailModal, type RecordDetail } from "../shared/RecordDetailModal.js";

type RecordsSection = "ledger" | "notes" | "tasks" | "weights";

export function RecordsPage() {
  const location = useLocation();
  const { rows, notes, tasks, weights, now, ready } = useTransactions();
  const [section, setSection] = useState<RecordsSection>(() => sectionFromSearch(location.search));
  const [keyword, setKeyword] = useState("");
  const [noteKind, setNoteKind] = useState<NoteKind | "all">("all");
  const [taskFilter, setTaskFilter] = useState<TaskFilter>("all");
  const [editor, setEditor] = useState<"transaction" | "note" | "task" | "weight" | null>(null);
  const [editing, setEditing] = useState<LifeNote | null>(null);
  const [editingTask, setEditingTask] = useState<LifeTask | null>(null);
  const [editingWeight, setEditingWeight] = useState<WeightRecord | null>(null);
  const [dirty, setDirty] = useState(false);
  const [detail, setDetail] = useState<RecordDetail | null>(null);
  const view = ledgerView(rows, now);
  const activeNotes = notes.filter((row) => row.deletedAt === null);
  const filteredTransactions = searchTransactions(view.active, keyword);
  const filteredNotes = searchNotes(activeNotes, keyword, noteKind);
  const filteredTasks = searchTasks(tasks.filter((row) => row.deletedAt === null), keyword, taskFilter);
  const filteredWeights = searchWeights(weights.filter((row) => row.deletedAt === null), keyword);

  useEffect(() => {
    const requested = sectionFromSearch(location.search);
    if (requested !== "ledger") switchSection(requested);
  }, [location.search]);

  function switchSection(next: RecordsSection) {
    setSection(next);
    setKeyword("");
    setNoteKind("all");
    setTaskFilter("all");
  }

  function openTask(row: LifeTask | null = null) {
    setEditingTask(row);
    setDirty(false);
    setEditor("task");
  }

  function openNote(row: LifeNote | null = null) {
    setEditing(row);
    setDirty(false);
    setEditor("note");
  }

  function openWeight(row: WeightRecord | null = null) {
    setEditingWeight(row);
    setDirty(false);
    setEditor("weight");
  }

  function closeEditor() {
    setEditor(null);
    setEditing(null);
    setEditingTask(null);
    setEditingWeight(null);
    setDirty(false);
  }

  return <Page title="记录" contentClassName="records-page" end={<IonButton aria-label="打开回收站" routerLink="/trash"><IonIcon icon={trashOutline} /></IonButton>}>
    <LoadState />
    <div className="segmented records-segmented" role="group" aria-label="记录类型">
      <button type="button" aria-pressed={section === "ledger"} onClick={() => switchSection("ledger")}>账本</button>
      <button type="button" aria-pressed={section === "notes"} onClick={() => switchSection("notes")}>随手记</button>
      <button type="button" aria-pressed={section === "tasks"} onClick={() => switchSection("tasks")}>待办</button>
      <button type="button" aria-pressed={section === "weights"} onClick={() => switchSection("weights")}>体重</button>
    </div>

    <section className="records-tools" aria-label="查找记录">
      <label className="search-field"><span className="sr-only">{section === "ledger" ? "搜索收支记录" : section === "notes" ? "搜索随手记" : section === "tasks" ? "搜索待办" : "搜索体重记录"}</span>
        <input type="search" placeholder={section === "ledger" ? "搜索分类或备注" : section === "notes" ? "搜索内容或标签" : section === "tasks" ? "搜索待办或目标" : "搜索体重或备注"}
          value={keyword} onChange={(event) => setKeyword(event.target.value)} />
      </label>
      {section === "notes" && <label className="kind-filter"><span className="sr-only">分类筛选</span><select aria-label="分类筛选" value={noteKind} onChange={(event) => setNoteKind(event.target.value as NoteKind | "all")}>
        <option value="all">全部分类</option>
        {NOTE_KIND_OPTIONS.map((option) => <option key={option.value} value={option.value}>{option.label}</option>)}
      </select></label>}
      {section === "tasks" && <label className="kind-filter"><span className="sr-only">待办筛选</span><select aria-label="待办筛选" value={taskFilter} onChange={(event) => setTaskFilter(event.target.value as TaskFilter)}>
        <option value="all">全部项目</option><option value="open">进行中</option><option value="completed">已完成</option><option value="goal">长期目标</option>
      </select></label>}
    </section>

    <section className="surface records-surface">
      <div className="section-heading">
        <div><h2>{section === "ledger" ? "全部账目" : section === "notes" ? "全部随手记" : section === "tasks" ? "待办与目标" : "体重记录"}</h2><p>{ready ? `${section === "ledger" ? filteredTransactions.length : section === "notes" ? filteredNotes.length : section === "tasks" ? filteredTasks.length : filteredWeights.length} 条记录` : "正在读取"}</p></div>
      </div>
      {section === "ledger" && ready && <TransactionList rows={filteredTransactions}
        onOpen={(value) => setDetail({ type: "transaction", value })}
        emptyText={keyword ? "没有匹配的记录，试试其他关键词。" : "账本还是空的，点右下角记一笔吧。"} />}
      {section === "notes" && ready && <NoteList rows={filteredNotes}
        onOpen={(value) => setDetail({ type: "note", value })}
        onEdit={openNote}
        emptyText={keyword || noteKind !== "all" ? "没有匹配的随手记，试试其他条件。" : "还没有随手记，点右下角写一条吧。"} />}
      {section === "tasks" && ready && <TaskList rows={filteredTasks}
        onOpen={(value) => setDetail({ type: "task", value })}
        onEdit={openTask}
        emptyText={keyword || taskFilter !== "all" ? "没有匹配的待办，试试其他条件。" : "还没有待办，点右下角添加一项吧。"} />}
      {section === "weights" && ready && <WeightList rows={filteredWeights}
        onOpen={(value) => setDetail({ type: "weight", value })}
        onEdit={openWeight}
        emptyText={keyword ? "没有匹配的体重记录，试试其他关键词。" : "还没有体重记录，点右下角记录一次吧。"} />}
    </section>

    <IonButton className="record-create" aria-label={section === "ledger" ? "记一笔" : section === "notes" ? "写随手记" : section === "tasks" ? "添加待办" : "记录体重"}
      onClick={() => section === "ledger" ? setEditor("transaction") : section === "notes" ? openNote() : section === "tasks" ? openTask() : openWeight()}>
      <IonIcon slot="start" icon={addOutline} />{section === "ledger" ? "记一笔" : section === "notes" ? "写随手记" : section === "tasks" ? "添加待办" : "记录体重"}
    </IonButton>

    <EditorModal isOpen={editor === "transaction"} title="记一笔" dirty={dirty} onClose={closeEditor}>
      <TransactionForm mode="editor" onDirtyChange={setDirty} onSaved={closeEditor} />
    </EditorModal>
    <EditorModal isOpen={editor === "note"} title={editing ? "编辑随手记" : "写随手记"} dirty={dirty} onClose={closeEditor}>
      <NoteForm editing={editing} mode="editor" onDirtyChange={setDirty} onFinished={closeEditor} />
    </EditorModal>
    <EditorModal isOpen={editor === "task"} title={editingTask ? "编辑待办" : "添加待办"} dirty={dirty} onClose={closeEditor}>
      <TaskForm editing={editingTask} onDirtyChange={setDirty} onFinished={closeEditor} />
    </EditorModal>
    <EditorModal isOpen={editor === "weight"} title={editingWeight ? "编辑体重" : "记录体重"} dirty={dirty} onClose={closeEditor}>
      <WeightForm editing={editingWeight} onDirtyChange={setDirty} onFinished={closeEditor} />
    </EditorModal>
    <RecordDetailModal detail={detail} onClose={() => setDetail(null)} />
  </Page>;
}

function sectionFromSearch(search: string): RecordsSection {
  const requested = new URLSearchParams(search).get("section");
  return requested === "notes" || requested === "tasks" || requested === "weights" ? requested : "ledger";
}
