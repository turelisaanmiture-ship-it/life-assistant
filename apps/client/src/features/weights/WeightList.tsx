import { useState } from "react";
import { IonActionSheet, IonButton, IonIcon } from "@ionic/react";
import { ellipsisHorizontal } from "ionicons/icons";
import type { WeightRecord } from "@life-assistant/contracts";
import { useTransactions } from "../../app/TransactionsProvider.js";
import { formatWeight } from "../../domain/weights.js";
import { trashExpiryText } from "../../domain/trash-retention.js";
import { recordTime } from "../../shared/format.js";

export function WeightList({ rows, onEdit, onOpen, compact = false, emptyText = "还没有体重记录。" }: {
  rows: WeightRecord[];
  onEdit?: (row: WeightRecord) => void;
  onOpen?: (row: WeightRecord) => void;
  compact?: boolean;
  emptyText?: string;
}) {
  const { busy, now, requestDeleteWeight, requestHardDeleteWeight, restoreWeight, trashRetentionDays } = useTransactions();
  const [selected, setSelected] = useState<WeightRecord | null>(null);

  if (!rows.length) return <div className={`empty ${compact ? "compact-empty" : ""}`}><span>{emptyText}</span></div>;

  return <>
    <ul className={`weight-list ${compact ? "compact-weight-list" : ""}`}>
      {rows.map((row, index) => {
        const older = !row.deletedAt ? rows.slice(index + 1).find((item) => !item.deletedAt) : undefined;
        const change = older ? row.weightGrams - older.weightGrams : null;
        return <li key={row.id} data-testid="weight-row">
          <button type="button" className="weight-main" disabled={!onOpen} onClick={() => onOpen?.(row)}>
            <span className="weight-value"><strong>{formatWeight(row.weightGrams)}</strong><small>kg</small></span>
            <span className="weight-copy"><time dateTime={row.measuredAt}>{recordTime(row.measuredAt)}</time>
              {row.note && <span>{row.note}</span>}</span>
            {change !== null && <span className={`weight-change ${change > 0 ? "up" : change < 0 ? "down" : "same"}`}>
              {change > 0 ? "+" : ""}{formatWeight(change)} kg
            </span>}
            {row.deletedAt && <small className="trash-expiry">{trashExpiryText(row.deletedAt, trashRetentionDays, now)}</small>}
          </button>
          <div className="row-controls weight-controls">
            {row.deletedAt && <IonButton size="small" fill="clear" disabled={busy}
              aria-label={`恢复体重记录：${formatWeight(row.weightGrams)} kg`} onClick={() => void restoreWeight(row)}>恢复</IonButton>}
            <IonButton className="more-button" size="small" fill="clear" disabled={busy}
              aria-label={`更多操作：${formatWeight(row.weightGrams)} kg`} onClick={() => setSelected(row)}>
              <IonIcon icon={ellipsisHorizontal} aria-hidden="true" />
            </IonButton>
          </div>
        </li>;
      })}
    </ul>
    <IonActionSheet isOpen={selected !== null} header={selected ? `${formatWeight(selected.weightGrams)} kg` : "体重记录操作"}
      onDidDismiss={() => setSelected(null)} buttons={selected?.deletedAt ? [
        { text: "恢复", handler: () => { void restoreWeight(selected); } },
        { text: "彻底删除", role: "destructive", handler: () => requestHardDeleteWeight(selected) },
        { text: "取消", role: "cancel" }
      ] : selected ? [
        ...(onEdit ? [{ text: "编辑", handler: () => onEdit(selected) }] : []),
        { text: "删除到回收站", role: "destructive", handler: () => requestDeleteWeight(selected) },
        { text: "取消", role: "cancel" }
      ] : []} />
  </>;
}
