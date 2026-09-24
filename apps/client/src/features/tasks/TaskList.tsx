import { useState } from "react";
import { IonActionSheet, IonButton, IonIcon } from "@ionic/react";
import { checkmarkCircle, ellipseOutline, ellipsisHorizontal } from "ionicons/icons";
import type { LifeTask } from "@life-assistant/contracts";
import { useTransactions } from "../../app/TransactionsProvider.js";
import { taskDueText, taskKindLabel, taskPriorityLabel } from "../../domain/tasks.js";
import { trashExpiryText } from "../../domain/trash-retention.js";

export function TaskList({ rows, onEdit, onOpen, compact = false, emptyText = "还没有待办，先添加一项吧。" }: {
  rows: LifeTask[];
  onEdit?: (row: LifeTask) => void;
  onOpen?: (row: LifeTask) => void;
  compact?: boolean;
  emptyText?: string;
}) {
  const {
    busy,
    now,
    completeTask,
    reopenTask,
    requestDeleteTask,
    requestHardDeleteTask,
    restoreTask,
    trashRetentionDays
  } = useTransactions();
  const [selected, setSelected] = useState<LifeTask | null>(null);

  if (!rows.length) return <div className={`empty ${compact ? "compact-empty" : ""}`}><span>{emptyText}</span></div>;

  return <>
    <ul className={`task-list ${compact ? "compact-task-list" : ""}`}>
      {rows.map((row) => <li key={row.id} data-testid="task-row" className={row.completedAt ? "completed" : ""}>
        {!row.deletedAt && <IonButton className="task-toggle" fill="clear" disabled={busy}
          aria-label={`${row.completedAt ? "重新打开" : "完成"}${taskKindLabel(row.kind)}：${row.title}`}
          onClick={() => void (row.completedAt ? reopenTask(row) : completeTask(row))}>
          <IonIcon icon={row.completedAt ? checkmarkCircle : ellipseOutline} aria-hidden="true" />
        </IonButton>}
        <button type="button" className="task-main" disabled={!onOpen} onClick={() => onOpen?.(row)}>
          <span className="task-heading"><strong>{row.title}</strong><span className={`task-priority ${row.priority}`}>{taskPriorityLabel(row.priority)}</span></span>
          {row.details && <span className="task-details">{row.details}</span>}
          <span className="task-meta"><span className={`task-kind ${row.kind}`}>{taskKindLabel(row.kind)}</span>
            <time className={row.dueAt && !row.completedAt && new Date(row.dueAt) < now ? "overdue" : ""} dateTime={row.dueAt ?? undefined}>
              {row.completedAt ? "已完成" : taskDueText(row.dueAt, now)}
            </time></span>
          {row.deletedAt && <small className="trash-expiry">{trashExpiryText(row.deletedAt, trashRetentionDays, now)}</small>}
        </button>
        <div className="row-controls task-controls">
          {row.deletedAt && <IonButton size="small" fill="clear" disabled={busy}
            aria-label={`恢复待办：${row.title}`} onClick={() => void restoreTask(row)}>恢复</IonButton>}
          <IonButton className="more-button" size="small" fill="clear" disabled={busy}
            aria-label={`更多操作：${row.title}`} onClick={() => setSelected(row)}>
            <IonIcon icon={ellipsisHorizontal} aria-hidden="true" />
          </IonButton>
        </div>
      </li>)}
    </ul>
    <IonActionSheet isOpen={selected !== null} header={selected?.title ?? "待办操作"}
      onDidDismiss={() => setSelected(null)} buttons={selected?.deletedAt ? [
        { text: "恢复", handler: () => { void restoreTask(selected); } },
        { text: "彻底删除", role: "destructive", handler: () => requestHardDeleteTask(selected) },
        { text: "取消", role: "cancel" }
      ] : selected ? [
        { text: selected.completedAt ? "重新打开" : "标记完成", handler: () => {
          void (selected.completedAt ? reopenTask(selected) : completeTask(selected));
        } },
        ...(onEdit ? [{ text: "编辑", handler: () => onEdit(selected) }] : []),
        { text: "删除到回收站", role: "destructive", handler: () => requestDeleteTask(selected) },
        { text: "取消", role: "cancel" }
      ] : []} />
  </>;
}
