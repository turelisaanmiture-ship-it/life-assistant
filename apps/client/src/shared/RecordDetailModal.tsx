import type { LifeNote, LifeTask, Transaction, WeightRecord } from "@life-assistant/contracts";
import { noteKindLabel } from "../domain/notes.js";
import { taskDueText, taskKindLabel, taskPriorityLabel } from "../domain/tasks.js";
import { formatWeight } from "../domain/weights.js";
import { money, recordTime } from "./format.js";
import { EditorModal } from "./EditorModal.js";

export type RecordDetail =
  | { type: "transaction"; value: Transaction }
  | { type: "note"; value: LifeNote }
  | { type: "task"; value: LifeTask }
  | { type: "weight"; value: WeightRecord };

export function RecordDetailModal({ detail, onClose }: {
  detail: RecordDetail | null;
  onClose: () => void;
}) {
  return <EditorModal isOpen={detail !== null} title="记录详情" dirty={false} onClose={onClose}>
    {detail?.type === "transaction" ? <TransactionDetail row={detail.value} /> : null}
    {detail?.type === "note" ? <NoteDetail row={detail.value} /> : null}
    {detail?.type === "task" ? <TaskDetail row={detail.value} /> : null}
    {detail?.type === "weight" ? <WeightDetail row={detail.value} /> : null}
  </EditorModal>;
}

function WeightDetail({ row }: { row: WeightRecord }) {
  return <article className="detail-card weight-detail">
    <span className="detail-kicker">体重记录</span>
    <strong className="detail-weight">{formatWeight(row.weightGrams)}<small> kg</small></strong>
    <dl>
      <div><dt>测量时间</dt><dd>{recordTime(row.measuredAt)}</dd></div>
      <div><dt>备注</dt><dd>{row.note || "无备注"}</dd></div>
      <div><dt>更新时间</dt><dd>{recordTime(row.updatedAt)}</dd></div>
    </dl>
  </article>;
}

function TransactionDetail({ row }: { row: Transaction }) {
  return <article className="detail-card">
    <span className={`detail-kicker ${row.kind}`}>{row.kind === "expense" ? "支出" : "收入"}</span>
    <strong className={`detail-amount ${row.kind}`}>{row.kind === "expense" ? "−" : "+"}{money(row.amountCents)}</strong>
    <dl>
      <div><dt>分类</dt><dd>{row.category}</dd></div>
      <div><dt>备注</dt><dd>{row.note || "无备注"}</dd></div>
      <div><dt>时间</dt><dd>{recordTime(row.occurredAt)}</dd></div>
    </dl>
  </article>;
}

function NoteDetail({ row }: { row: LifeNote }) {
  return <article className="detail-card note-detail">
    <span className={`note-kind ${row.kind}`}>{noteKindLabel(row.kind)}</span>
    <p>{row.content}</p>
    {row.tags.length > 0 && <div className="detail-tags">{row.tags.map((tag) => <span key={tag}>#{tag}</span>)}</div>}
    <time dateTime={row.occurredAt}>{recordTime(row.occurredAt)}</time>
  </article>;
}

function TaskDetail({ row }: { row: LifeTask }) {
  return <article className="detail-card task-detail">
    <div className="detail-tags">
      <span>{taskKindLabel(row.kind)}</span>
      <span>{taskPriorityLabel(row.priority)}</span>
      <span>{row.completedAt ? "已完成" : "进行中"}</span>
    </div>
    <h1>{row.title}</h1>
    {row.details && <p>{row.details}</p>}
    <dl>
      <div><dt>截止时间</dt><dd>{row.completedAt ? taskDueText(row.dueAt, new Date(row.completedAt)) : taskDueText(row.dueAt, new Date())}</dd></div>
      {row.completedAt && <div><dt>完成时间</dt><dd>{recordTime(row.completedAt)}</dd></div>}
      <div><dt>更新时间</dt><dd>{recordTime(row.updatedAt)}</dd></div>
    </dl>
  </article>;
}
