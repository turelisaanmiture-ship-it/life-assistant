import type { LifeNote, Transaction } from "@life-assistant/contracts";
import { noteKindLabel } from "../domain/notes.js";
import { money, recordTime } from "./format.js";
import { EditorModal } from "./EditorModal.js";

export type RecordDetail =
  | { type: "transaction"; value: Transaction }
  | { type: "note"; value: LifeNote };

export function RecordDetailModal({ detail, onClose }: {
  detail: RecordDetail | null;
  onClose: () => void;
}) {
  return <EditorModal isOpen={detail !== null} title="记录详情" dirty={false} onClose={onClose}>
    {detail?.type === "transaction" ? <TransactionDetail row={detail.value} /> : null}
    {detail?.type === "note" ? <NoteDetail row={detail.value} /> : null}
  </EditorModal>;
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
