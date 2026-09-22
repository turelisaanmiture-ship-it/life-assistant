import type { Transaction } from "@life-assistant/contracts";
import { IonButton } from "@ionic/react";
import { useTransactions } from "../../app/TransactionsProvider.js";
import { money, recordTime } from "../../shared/format.js";

export function TransactionList({ rows, emptyText = "还没有记录，先记下生活中的第一笔吧。" }: { rows: Transaction[]; emptyText?: string }) {
  const { busy, requestDelete, restore } = useTransactions();
  if (!rows.length) return <div className="empty"><span>{emptyText}</span></div>;
  return <ul className="record-list">
    {rows.map((row) => <li key={row.id} data-testid="transaction-row">
      <div className={"record-icon " + row.kind} aria-hidden="true">{row.kind === "expense" ? "−" : "+"}</div>
      <div className="record-copy"><strong>{row.category}</strong><span>{row.note || "无备注"}</span><time dateTime={row.occurredAt}>{recordTime(row.occurredAt)}</time></div>
      <div className="record-actions">
        <b className={row.kind}>{row.kind === "expense" ? "−" : "+"}{money(row.amountCents)}</b>
        <IonButton size="small" fill="clear" disabled={busy}
          aria-label={(row.deletedAt ? "恢复" : "删除") + "记录：" + row.category + " " + (row.note || "无备注")}
          onClick={() => row.deletedAt ? void restore(row) : requestDelete(row)}>
          {row.deletedAt ? "恢复" : "删除"}
        </IonButton>
      </div>
    </li>)}
  </ul>;
}
