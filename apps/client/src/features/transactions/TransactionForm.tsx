import { useEffect, useRef, useState, type FormEvent } from "react";
import { IonButton } from "@ionic/react";
import type { TransactionKind } from "@life-assistant/contracts";
import { useTransactions } from "../../app/TransactionsProvider.js";
import { parseAmountCents } from "../../domain/ledger.js";
import { friendlyError } from "../../shared/format.js";

export function TransactionForm({ mode = "panel", onSaved, onDirtyChange }: {
  mode?: "panel" | "editor";
  onSaved?: () => void;
  onDirtyChange?: (dirty: boolean) => void;
}) {
  const { create, busy, ready } = useTransactions();
  const [kind, setKind] = useState<TransactionKind>("expense");
  const [amount, setAmount] = useState("");
  const [category, setCategory] = useState("餐饮");
  const [note, setNote] = useState("");
  const [error, setError] = useState("");
  const attempt = useRef<{ signature: string; key: string } | null>(null);

  useEffect(() => {
    onDirtyChange?.(amount !== "" || note !== "" || kind !== "expense" || category !== "餐饮");
  }, [amount, note, kind, category, onDirtyChange]);

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (busy) return;
    try { parseAmountCents(amount); } catch (reason) { setError(friendlyError(reason)); return; }
    setError("");
    const draft = { kind, amount, category, note };
    const signature = JSON.stringify(draft);
    // Keep the same key when retrying the same draft after an uncertain write result.
    if (attempt.current?.signature !== signature) attempt.current = { signature, key: crypto.randomUUID() };
    if (await create(draft, attempt.current.key)) {
      setAmount("");
      setNote("");
      setKind("expense");
      setCategory("餐饮");
      attempt.current = null;
      onDirtyChange?.(false);
      onSaved?.();
    }
  }

  return <section className={mode === "panel" ? "panel" : "editor-form"}>
    {mode === "panel" && <div className="panel-heading"><h2>记一笔</h2></div>}
    <form onSubmit={(event) => void submit(event)}>
      <fieldset disabled={busy || !ready}>
        <legend className="sr-only">记账信息</legend>
        <div className="segmented" role="group" aria-label="收支类型">
          <button type="button" aria-pressed={kind === "expense"} onClick={() => setKind("expense")}>支出</button>
          <button type="button" aria-pressed={kind === "income"} onClick={() => setKind("income")}>收入</button>
        </div>
        <label>金额（元）<input inputMode="decimal" placeholder="0.00" value={amount} required
          aria-invalid={error !== ""} aria-describedby={error ? "amount-error" : undefined}
          onChange={(event) => { setAmount(event.target.value); setError(""); }} /></label>
        {error && <p className="field-error" id="amount-error" role="alert">{error}</p>}
        <label>分类<select value={category} onChange={(event) => setCategory(event.target.value)}>
          <option>餐饮</option><option>交通</option><option>住房</option><option>日用</option><option>工资</option><option>其他</option>
        </select></label>
        <label>备注（可选）<input maxLength={500} placeholder="例如：今天的午饭" value={note} onChange={(event) => setNote(event.target.value)} /></label>
        <div className={mode === "editor" ? "editor-save-bar" : ""}>
          <IonButton type="submit" expand="block" disabled={busy || !ready}>{busy ? "保存中…" : "保存"}</IonButton>
        </div>
      </fieldset>
    </form>
    {mode === "panel" && <p className="privacy-note">数据只存本机。可在“我的”中创建密码加密备份。</p>}
  </section>;
}
