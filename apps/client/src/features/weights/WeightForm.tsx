import { useEffect, useRef, useState, type FormEvent } from "react";
import { IonButton } from "@ionic/react";
import type { WeightRecord } from "@life-assistant/contracts";
import { useTransactions } from "../../app/TransactionsProvider.js";
import { formatWeight, type WeightDraft } from "../../domain/weights.js";
import { friendlyError } from "../../shared/format.js";

export function WeightForm({ editing, onFinished, onDirtyChange }: {
  editing: WeightRecord | null;
  onFinished: () => void;
  onDirtyChange?: (dirty: boolean) => void;
}) {
  const { createWeight, updateWeight, busy, ready } = useTransactions();
  const [weight, setWeight] = useState(editing ? formatWeight(editing.weightGrams) : "");
  const [note, setNote] = useState(editing?.note ?? "");
  const [measuredAt, setMeasuredAt] = useState(() => toLocalDateTime(editing?.measuredAt ?? new Date().toISOString()));
  const [error, setError] = useState("");
  const attempt = useRef<{ signature: string; key: string } | null>(null);
  const baseline = useRef("");

  useEffect(() => {
    const initial = {
      weight: editing ? formatWeight(editing.weightGrams) : "",
      note: editing?.note ?? "",
      measuredAt: toLocalDateTime(editing?.measuredAt ?? new Date().toISOString())
    };
    setWeight(initial.weight);
    setNote(initial.note);
    setMeasuredAt(initial.measuredAt);
    setError("");
    attempt.current = null;
    baseline.current = JSON.stringify(initial);
    onDirtyChange?.(false);
  }, [editing, onDirtyChange]);

  useEffect(() => {
    const current = JSON.stringify({ weight, note, measuredAt });
    onDirtyChange?.(baseline.current !== "" && current !== baseline.current);
  }, [weight, note, measuredAt, onDirtyChange]);

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (busy) return;
    try {
      const date = new Date(measuredAt);
      if (Number.isNaN(date.getTime())) throw new Error("请选择有效的测量时间");
      const draft: WeightDraft = {
        weight,
        note: note.trim() || null,
        measuredAt: date.toISOString()
      };
      let saved: boolean;
      if (editing) {
        saved = await updateWeight(editing, draft);
      } else {
        const signature = JSON.stringify(draft);
        if (attempt.current?.signature !== signature) {
          attempt.current = { signature, key: crypto.randomUUID() };
        }
        saved = await createWeight(draft, attempt.current.key);
      }
      if (!saved) return;
      setError("");
      onDirtyChange?.(false);
      onFinished();
    } catch (reason) {
      setError(friendlyError(reason));
    }
  }

  return <form className="editor-form weight-form" onSubmit={(event) => void submit(event)}>
    <fieldset disabled={busy || !ready}>
      <label>体重（kg）<input type="number" inputMode="decimal" min="1" max="500" step="0.001"
        required autoFocus placeholder="例如：68.5" value={weight}
        onChange={(event) => { setWeight(event.target.value); setError(""); }} /></label>
      <label>测量时间<input type="datetime-local" required value={measuredAt}
        onChange={(event) => { setMeasuredAt(event.target.value); setError(""); }} /></label>
      <label>备注（可选）<textarea rows={3} maxLength={500} placeholder="例如：晨起空腹"
        value={note} onChange={(event) => { setNote(event.target.value); setError(""); }} /></label>
      {error && <p className="field-error" role="alert">{error}</p>}
      <div className="editor-save-bar"><IonButton type="submit" expand="block" disabled={busy || !ready}>
        {busy ? "保存中…" : "保存"}
      </IonButton></div>
    </fieldset>
  </form>;
}

function toLocalDateTime(value: string): string {
  const date = new Date(value);
  const local = new Date(date.getTime() - date.getTimezoneOffset() * 60_000);
  return local.toISOString().slice(0, 16);
}
