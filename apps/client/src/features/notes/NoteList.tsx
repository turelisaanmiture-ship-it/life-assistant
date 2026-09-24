import { useState } from "react";
import { IonActionSheet, IonButton, IonIcon } from "@ionic/react";
import { ellipsisHorizontal } from "ionicons/icons";
import type { LifeNote } from "@life-assistant/contracts";
import { useTransactions } from "../../app/TransactionsProvider.js";
import { noteKindLabel } from "../../domain/notes.js";
import { trashExpiryText } from "../../domain/trash-retention.js";
import { recordTime } from "../../shared/format.js";

export function NoteList({ rows, onEdit, onOpen, emptyText = "还没有随手记，先写下第一条吧。" }: {
  rows: LifeNote[];
  onEdit?: (row: LifeNote) => void;
  onOpen?: (row: LifeNote) => void;
  emptyText?: string;
}) {
  const { busy, now, requestDeleteNote, requestHardDeleteNote, restoreNote, trashRetentionDays } = useTransactions();
  const [selected, setSelected] = useState<LifeNote | null>(null);

  if (!rows.length) return <div className="empty"><span>{emptyText}</span></div>;

  return <>
    <ul className="note-list">
      {rows.map((row) => <li key={row.id} data-testid="note-row">
        <button type="button" className="note-main" disabled={!onOpen} onClick={() => onOpen?.(row)}>
          <span className="note-meta">
            <span className={`note-kind ${row.kind}`}>{noteKindLabel(row.kind)}</span>
            <time dateTime={row.occurredAt}>{recordTime(row.occurredAt)}</time>
          </span>
          <span className="note-content">{row.content}</span>
          {row.tags.length > 0 && <span className="note-tags" aria-label="标签">
            {row.tags.map((tag) => <span key={tag}>#{tag}</span>)}
          </span>}
          {row.deletedAt && <small className="trash-expiry">{trashExpiryText(row.deletedAt, trashRetentionDays, now)}</small>}
        </button>
        <div className="row-controls note-controls">
          {row.deletedAt && <IonButton size="small" fill="clear" disabled={busy}
            aria-label={`恢复随手记：${row.content.slice(0, 30)}`}
            onClick={() => void restoreNote(row)}>恢复</IonButton>}
          <IonButton className="more-button" size="small" fill="clear" disabled={busy}
            aria-label={`更多操作：${row.content.slice(0, 30)}`}
            onClick={() => setSelected(row)}>
            <IonIcon icon={ellipsisHorizontal} aria-hidden="true" />
          </IonButton>
        </div>
      </li>)}
    </ul>
    <IonActionSheet
      isOpen={selected !== null}
      header={selected ? selected.content.slice(0, 36) : "随手记操作"}
      onDidDismiss={() => setSelected(null)}
      buttons={selected?.deletedAt ? [
        { text: "恢复", handler: () => { void restoreNote(selected); } },
        { text: "彻底删除", role: "destructive", handler: () => requestHardDeleteNote(selected) },
        { text: "取消", role: "cancel" }
      ] : selected ? [
        ...(onEdit ? [{ text: "编辑", handler: () => onEdit(selected) }] : []),
        { text: "删除到回收站", role: "destructive", handler: () => requestDeleteNote(selected) },
        { text: "取消", role: "cancel" }
      ] : []}
    />
  </>;
}
