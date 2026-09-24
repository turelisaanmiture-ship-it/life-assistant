import { useState } from "react";
import type { Transaction } from "@life-assistant/contracts";
import { IonActionSheet, IonButton, IonIcon } from "@ionic/react";
import { ellipsisHorizontal } from "ionicons/icons";
import { useTransactions } from "../../app/TransactionsProvider.js";
import { trashExpiryText } from "../../domain/trash-retention.js";
import { money, recordTime } from "../../shared/format.js";

export function TransactionList({ rows, onOpen, emptyText = "还没有记录，先记下生活中的第一笔吧。" }: {
  rows: Transaction[];
  onOpen?: (row: Transaction) => void;
  emptyText?: string;
}) {
  const { busy, now, requestDelete, requestHardDelete, restore, trashRetentionDays } = useTransactions();
  const [selected, setSelected] = useState<Transaction | null>(null);

  if (!rows.length) return <div className="empty"><span>{emptyText}</span></div>;

  return <>
    <ul className="record-list">
      {rows.map((row) => <li key={row.id} data-testid="transaction-row">
        <button type="button" className="record-main" disabled={!onOpen} onClick={() => onOpen?.(row)}>
          <span className={`record-icon ${row.kind}`} aria-hidden="true">{row.kind === "expense" ? "−" : "+"}</span>
          <span className="record-copy"><strong>{row.category}</strong><span>{row.note || "无备注"}</span><time dateTime={row.occurredAt}>{recordTime(row.occurredAt)}</time>
            {row.deletedAt && <small className="trash-expiry">{trashExpiryText(row.deletedAt, trashRetentionDays, now)}</small>}
          </span>
        </button>
        <div className="record-actions">
          <b className={row.kind}>{row.kind === "expense" ? "−" : "+"}{money(row.amountCents)}</b>
          <div className="row-controls">
            {row.deletedAt && <IonButton size="small" fill="clear" disabled={busy}
              aria-label={`恢复记录：${row.category} ${row.note || "无备注"}`}
              onClick={() => void restore(row)}>恢复</IonButton>}
            <IonButton className="more-button" size="small" fill="clear" disabled={busy}
              aria-label={`更多操作：${row.category} ${row.note || "无备注"}`}
              onClick={() => setSelected(row)}>
              <IonIcon icon={ellipsisHorizontal} aria-hidden="true" />
            </IonButton>
          </div>
        </div>
      </li>)}
    </ul>
    <IonActionSheet
      isOpen={selected !== null}
      header={selected ? `${selected.category} · ${money(selected.amountCents)}` : "账目操作"}
      onDidDismiss={() => setSelected(null)}
      buttons={selected?.deletedAt ? [
        { text: "恢复", handler: () => { void restore(selected); } },
        { text: "彻底删除", role: "destructive", handler: () => requestHardDelete(selected) },
        { text: "取消", role: "cancel" }
      ] : selected ? [
        { text: "删除到回收站", role: "destructive", handler: () => requestDelete(selected) },
        { text: "取消", role: "cancel" }
      ] : []}
    />
  </>;
}
