import { useEffect, useRef, useState, type FormEvent } from "react";
import { IonButton } from "@ionic/react";
import type { LifeTask, LifeTaskKind, LifeTaskPriority } from "@life-assistant/contracts";
import { useTransactions } from "../../app/TransactionsProvider.js";
import {
  TASK_KIND_OPTIONS,
  TASK_PRIORITY_OPTIONS,
  type TaskDraft
} from "../../domain/tasks.js";
import { friendlyError } from "../../shared/format.js";

export function TaskForm({ editing, onFinished, onDirtyChange }: {
  editing: LifeTask | null;
  onFinished: () => void;
  onDirtyChange?: (dirty: boolean) => void;
}) {
  const { createTask, updateTask, busy, ready } = useTransactions();
  const [kind, setKind] = useState<LifeTaskKind>(editing?.kind ?? "task");
  const [title, setTitle] = useState(editing?.title ?? "");
  const [details, setDetails] = useState(editing?.details ?? "");
  const [priority, setPriority] = useState<LifeTaskPriority>(editing?.priority ?? "medium");
  const [dueAt, setDueAt] = useState(() => toLocalDateTime(editing?.dueAt));
  const [error, setError] = useState("");
  const attempt = useRef<{ signature: string; key: string } | null>(null);
  const baseline = useRef("");

  useEffect(() => {
    const initial = {
      kind: editing?.kind ?? "task",
      title: editing?.title ?? "",
      details: editing?.details ?? "",
      priority: editing?.priority ?? "medium",
      dueAt: toLocalDateTime(editing?.dueAt)
    };
    setKind(initial.kind);
    setTitle(initial.title);
    setDetails(initial.details);
    setPriority(initial.priority);
    setDueAt(initial.dueAt);
    setError("");
    attempt.current = null;
    baseline.current = JSON.stringify(initial);
    onDirtyChange?.(false);
  }, [editing, onDirtyChange]);

  useEffect(() => {
    const current = JSON.stringify({ kind, title, details, priority, dueAt });
    onDirtyChange?.(baseline.current !== "" && current !== baseline.current);
  }, [kind, title, details, priority, dueAt, onDirtyChange]);

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (busy) return;
    try {
      const parsedDueAt = dueAt ? new Date(dueAt) : null;
      if (parsedDueAt && Number.isNaN(parsedDueAt.getTime())) throw new Error("请选择有效的截止时间");
      const draft: TaskDraft = {
        kind,
        title,
        details: details.trim() || null,
        priority,
        dueAt: parsedDueAt?.toISOString() ?? null
      };
      const signature = JSON.stringify(draft);
      let saved: boolean;
      if (editing) {
        saved = await updateTask(editing, draft);
      } else {
        if (attempt.current?.signature !== signature) {
          attempt.current = { signature, key: crypto.randomUUID() };
        }
        saved = await createTask(draft, attempt.current.key);
      }
      if (!saved) return;
      setError("");
      onDirtyChange?.(false);
      onFinished();
    } catch (reason) {
      setError(friendlyError(reason));
    }
  }

  return <form className="editor-form task-form" onSubmit={(event) => void submit(event)}>
    <fieldset disabled={busy || !ready}>
      <label>标题<input maxLength={120} required autoFocus placeholder="例如：预约年度体检"
        value={title} onChange={(event) => { setTitle(event.target.value); setError(""); }} /></label>
      <label>说明（可选）<textarea rows={4} maxLength={2000} placeholder="补充步骤、地点或想法……"
        value={details} onChange={(event) => { setDetails(event.target.value); setError(""); }} /></label>
      <div className="editor-meta-grid">
        <label>类型<select aria-label="待办类型" value={kind}
          onChange={(event) => setKind(event.target.value as LifeTaskKind)}>
          {TASK_KIND_OPTIONS.map((option) => <option key={option.value} value={option.value}>{option.label}</option>)}
        </select></label>
        <label>优先级<select aria-label="待办优先级" value={priority}
          onChange={(event) => setPriority(event.target.value as LifeTaskPriority)}>
          {TASK_PRIORITY_OPTIONS.map((option) => <option key={option.value} value={option.value}>{option.label}</option>)}
        </select></label>
      </div>
      <label>截止时间（可选）<input type="datetime-local" value={dueAt}
        onChange={(event) => { setDueAt(event.target.value); setError(""); }} />
        <span>长期目标可以不设置截止时间。</span>
      </label>
      {error && <p className="field-error" role="alert">{error}</p>}
      <div className="editor-save-bar"><IonButton type="submit" expand="block" disabled={busy || !ready}>
        {busy ? "保存中…" : "保存"}
      </IonButton></div>
    </fieldset>
  </form>;
}

function toLocalDateTime(value?: string | null): string {
  if (!value) return "";
  const date = new Date(value);
  const local = new Date(date.getTime() - date.getTimezoneOffset() * 60_000);
  return local.toISOString().slice(0, 16);
}
