import { useEffect, useRef, useState, type FormEvent } from "react";
import { IonButton } from "@ionic/react";
import type { LifeNote, NoteKind } from "@life-assistant/contracts";
import { useTransactions } from "../../app/TransactionsProvider.js";
import { NOTE_KIND_OPTIONS, parseNoteTags, type NoteDraft } from "../../domain/notes.js";
import { friendlyError } from "../../shared/format.js";

export function NoteForm({ editing, onFinished }: {
  editing: LifeNote | null;
  onFinished: () => void;
}) {
  const { createNote, updateNote, busy, ready } = useTransactions();
  const [kind, setKind] = useState<NoteKind>(editing?.kind ?? "life");
  const [content, setContent] = useState(editing?.content ?? "");
  const [tags, setTags] = useState(editing?.tags.join("，") ?? "");
  const [occurredAt, setOccurredAt] = useState(() => toLocalDateTime(editing?.occurredAt));
  const [error, setError] = useState("");
  const attempt = useRef<{ signature: string; key: string } | null>(null);

  useEffect(() => {
    setKind(editing?.kind ?? "life");
    setContent(editing?.content ?? "");
    setTags(editing?.tags.join("，") ?? "");
    setOccurredAt(toLocalDateTime(editing?.occurredAt));
    setError("");
    attempt.current = null;
  }, [editing]);

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (busy) return;
    try {
      const parsedTags = parseNoteTags(tags);
      if (parsedTags.length > 10) throw new Error("标签最多 10 个");
      if (parsedTags.some((tag) => Array.from(tag).length > 20)) throw new Error("每个标签最多 20 个字");
      const date = new Date(occurredAt);
      if (Number.isNaN(date.getTime())) throw new Error("请选择有效的记录时间");
      const draft: NoteDraft = { kind, content, tags: parsedTags, occurredAt: date.toISOString() };
      const signature = JSON.stringify(draft);
      let saved: boolean;
      if (editing) {
        saved = await updateNote(editing, draft);
      } else {
        if (attempt.current?.signature !== signature) {
          attempt.current = { signature, key: crypto.randomUUID() };
        }
        saved = await createNote(draft, attempt.current.key);
      }
      if (!saved) return;
      setContent("");
      setTags("");
      setOccurredAt(toLocalDateTime());
      attempt.current = null;
      setError("");
      onFinished();
    } catch (reason) {
      setError(friendlyError(reason));
    }
  }

  return <section className="note-editor" aria-labelledby="note-editor-title">
    <div className="panel-heading">
      <div><p className="eyebrow">QUICK NOTE</p><h3 id="note-editor-title">{editing ? "编辑随手记" : "写一条随手记"}</h3></div>
      {editing && <span className="pill">正在编辑</span>}
    </div>
    <form onSubmit={(event) => void submit(event)}>
      <fieldset disabled={busy || !ready}>
        <label>分类<select aria-label="随手记分类" value={kind} onChange={(event) => setKind(event.target.value as NoteKind)}>
          {NOTE_KIND_OPTIONS.map((option) => <option key={option.value} value={option.value}>{option.label}</option>)}
        </select></label>
        <label>内容<textarea rows={5} maxLength={5000} required placeholder="记下此刻的想法、日记、工作或提醒……"
          value={content} onChange={(event) => { setContent(event.target.value); setError(""); }} /></label>
        <label>标签（可选）<input maxLength={220} placeholder="例如：家庭，重要，灵感" value={tags}
          onChange={(event) => { setTags(event.target.value); setError(""); }} />
          <span>用逗号分隔，最多 10 个标签，每个不超过 20 个字。</span>
        </label>
        <label>记录时间<input type="datetime-local" required value={occurredAt}
          onChange={(event) => { setOccurredAt(event.target.value); setError(""); }} /></label>
        {error && <p className="field-error" role="alert">{error}</p>}
        <div className="note-form-actions">
          <IonButton type="submit" disabled={busy || !ready}>{busy ? "保存中…" : editing ? "保存修改" : "保存随手记"}</IonButton>
          {editing && <IonButton type="button" fill="clear" disabled={busy} onClick={onFinished}>取消编辑</IonButton>}
        </div>
      </fieldset>
    </form>
  </section>;
}

function toLocalDateTime(value?: string): string {
  const date = value ? new Date(value) : new Date();
  const local = new Date(date.getTime() - date.getTimezoneOffset() * 60_000);
  return local.toISOString().slice(0, 16);
}
