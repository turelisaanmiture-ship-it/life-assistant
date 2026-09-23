import { IonButton } from "@ionic/react";
import type { LifeNote } from "@life-assistant/contracts";
import { useTransactions } from "../../app/TransactionsProvider.js";
import { noteKindLabel } from "../../domain/notes.js";
import { trashExpiryText } from "../../domain/trash-retention.js";
import { recordTime } from "../../shared/format.js";

export function NoteList({ rows, onEdit, emptyText = "还没有随手记，先写下第一条吧。" }: {
  rows: LifeNote[];
  onEdit?: (row: LifeNote) => void;
  emptyText?: string;
}) {
  const { busy, now, requestDeleteNote, requestHardDeleteNote, restoreNote, trashRetentionDays } = useTransactions();
  if (!rows.length) return <div className="empty"><span>{emptyText}</span></div>;
  return <ul className="note-list">
    {rows.map((row) => <li key={row.id} data-testid="note-row">
      <div className="note-meta">
        <span className={`note-kind ${row.kind}`}>{noteKindLabel(row.kind)}</span>
        <time dateTime={row.occurredAt}>{recordTime(row.occurredAt)}</time>
      </div>
      <p className="note-content">{row.content}</p>
      {row.tags.length > 0 && <ul className="note-tags" aria-label="标签">
        {row.tags.map((tag) => <li key={tag}>#{tag}</li>)}
      </ul>}
      {row.deletedAt && <small className="trash-expiry">{trashExpiryText(row.deletedAt, trashRetentionDays, now)}</small>}
      <div className="note-actions">
        {!row.deletedAt && onEdit && <IonButton size="small" fill="clear" disabled={busy} onClick={() => onEdit(row)}>编辑</IonButton>}
        <IonButton size="small" fill="clear" disabled={busy}
          aria-label={(row.deletedAt ? "恢复" : "删除") + "随手记：" + row.content.slice(0, 30)}
          onClick={() => row.deletedAt ? void restoreNote(row) : requestDeleteNote(row)}>
          {row.deletedAt ? "恢复" : "删除"}
        </IonButton>
        {row.deletedAt && <IonButton size="small" fill="clear" color="danger" disabled={busy}
          aria-label={"彻底删除随手记：" + row.content.slice(0, 30)}
          onClick={() => requestHardDeleteNote(row)}>彻底删除</IonButton>}
      </div>
    </li>)}
  </ul>;
}
