import type { LifeNote, Transaction } from "@life-assistant/contracts";
import { noteKindLabel } from "../domain/notes.js";
import { money, recordTime } from "./format.js";
import type { RecordDetail } from "./RecordDetailModal.js";

export type Activity =
  | { type: "transaction"; value: Transaction }
  | { type: "note"; value: LifeNote };

export function ActivityList({ rows, onOpen }: { rows: Activity[]; onOpen: (detail: RecordDetail) => void }) {
  if (rows.length === 0) return <div className="empty compact-empty"><span>今天还没有记录，先留下第一笔吧。</span></div>;

  return <ul className="activity-list">
    {rows.map((item) => item.type === "transaction"
      ? <li key={`transaction-${item.value.id}`}>
          <button type="button" onClick={() => onOpen(item)}>
            <span className={`activity-icon ${item.value.kind}`} aria-hidden="true">{item.value.kind === "expense" ? "−" : "+"}</span>
            <span className="activity-copy"><strong>{item.value.category}</strong><small>{item.value.note || recordTime(item.value.occurredAt)}</small></span>
            <b className={item.value.kind}>{item.value.kind === "expense" ? "−" : "+"}{money(item.value.amountCents)}</b>
          </button>
        </li>
      : <li key={`note-${item.value.id}`}>
          <button type="button" onClick={() => onOpen(item)}>
            <span className={`activity-icon note ${item.value.kind}`} aria-hidden="true">记</span>
            <span className="activity-copy"><strong>{noteKindLabel(item.value.kind)}</strong><small>{item.value.content}</small></span>
            <time dateTime={item.value.occurredAt}>{recordTime(item.value.occurredAt)}</time>
          </button>
        </li>)}
  </ul>;
}
