import { useCallback, useEffect, useMemo, useState, type FormEvent } from "react";
import type { Transaction, TransactionKind, TransactionSummary } from "@life-assistant/contracts";
import { transactionsStore } from "./storage/transactions-store.js";

const emptySummary: TransactionSummary = { incomeCents: 0, expenseCents: 0, balanceCents: 0 };

function localDayRange(): { from: string; to: string } {
  const now = new Date();
  const start = new Date(now.getFullYear(), now.getMonth(), now.getDate());
  const end = new Date(now.getFullYear(), now.getMonth(), now.getDate() + 1);
  return { from: start.toISOString(), to: end.toISOString() };
}

function money(cents: number): string {
  return new Intl.NumberFormat("zh-CN", { style: "currency", currency: "CNY" }).format(cents / 100);
}

function time(value: string): string {
  return new Intl.DateTimeFormat("zh-CN", { month: "numeric", day: "numeric", hour: "2-digit", minute: "2-digit" }).format(new Date(value));
}

export function App() {
  const [rows, setRows] = useState<Transaction[]>([]);
  const [summary, setSummary] = useState<TransactionSummary>(emptySummary);
  const [kind, setKind] = useState<TransactionKind>("expense");
  const [amount, setAmount] = useState("");
  const [category, setCategory] = useState("餐饮");
  const [note, setNote] = useState("");
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [deleted, setDeleted] = useState<Transaction | null>(null);

  const range = useMemo(localDayRange, []);

  const refresh = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const [nextRows, nextSummary] = await Promise.all([
        transactionsStore.list({ includeDeleted: false }),
        transactionsStore.summary({ ...range, includeDeleted: false })
      ]);
      setRows(nextRows);
      setSummary(nextSummary);
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : "数据加载失败");
    } finally {
      setLoading(false);
    }
  }, [range]);

  useEffect(() => {
    void refresh();
  }, [refresh]);

  async function submit(event: FormEvent<HTMLFormElement>): Promise<void> {
    event.preventDefault();
    const numericAmount = Number(amount);
    if (!Number.isFinite(numericAmount) || numericAmount <= 0) {
      setError("请输入大于零的金额");
      return;
    }

    setSaving(true);
    setError(null);
    try {
      await transactionsStore.create({
        kind,
        amountCents: Math.round(numericAmount * 100),
        category,
        note: note.trim() || null,
        occurredAt: new Date().toISOString(),
        createdBy: "user",
        idempotencyKey: crypto.randomUUID()
      });
      setAmount("");
      setNote("");
      await refresh();
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : "保存失败");
    } finally {
      setSaving(false);
    }
  }

  async function remove(row: Transaction): Promise<void> {
    if (!window.confirm(`把“${row.category} ${money(row.amountCents)}”移入回收站？`)) return;
    try {
      await transactionsStore.softDelete(row.id);
      setDeleted(row);
      await refresh();
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : "删除失败");
    }
  }

  async function undo(): Promise<void> {
    if (!deleted) return;
    try {
      await transactionsStore.restore(deleted.id);
      setDeleted(null);
      await refresh();
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : "恢复失败");
    }
  }

  return (
    <div className="app-shell">
      <header className="topbar">
        <div>
          <p className="eyebrow">LIFE ASSISTANT · MVP</p>
          <h1>生活小助手</h1>
        </div>
        <span className="status"><i /> 本地离线</span>
      </header>

      <main>
        <section className="hero-grid" aria-label="今日财务概览">
          <article className="summary-card primary">
            <span>今日结余</span>
            <strong>{money(summary.balanceCents)}</strong>
            <small>收入减去支出</small>
          </article>
          <article className="summary-card">
            <span>今日支出</span>
            <strong className="expense">{money(summary.expenseCents)}</strong>
            <small>从零开始记录</small>
          </article>
          <article className="summary-card">
            <span>今日收入</span>
            <strong className="income">{money(summary.incomeCents)}</strong>
            <small>每笔都可追溯</small>
          </article>
        </section>

        <section className="content-grid">
          <article className="panel form-panel">
            <div className="panel-heading">
              <div><p className="eyebrow">QUICK CAPTURE</p><h2>记一笔</h2></div>
              <span className="pill">手动记录</span>
            </div>
            <form onSubmit={(event) => void submit(event)}>
              <div className="segmented" role="group" aria-label="收支类型">
                <button type="button" className={kind === "expense" ? "active" : ""} onClick={() => setKind("expense")}>支出</button>
                <button type="button" className={kind === "income" ? "active" : ""} onClick={() => setKind("income")}>收入</button>
              </div>
              <label>金额（元）<input inputMode="decimal" placeholder="0.00" value={amount} onChange={(event) => setAmount(event.target.value)} /></label>
              <label>分类
                <select value={category} onChange={(event) => setCategory(event.target.value)}>
                  <option>餐饮</option><option>交通</option><option>住房</option><option>日用</option><option>工资</option><option>其他</option>
                </select>
              </label>
              <label>备注（可选）<input maxLength={500} placeholder="例如：午饭，海南粉" value={note} onChange={(event) => setNote(event.target.value)} /></label>
              <button className="submit" disabled={saving}>{saving ? "保存中…" : "保存记录"}</button>
            </form>
            <p className="privacy-note">记录只保存在当前设备，不会上传云端。卸载或清除应用数据前请先备份。</p>
          </article>

          <article className="panel records-panel">
            <div className="panel-heading">
              <div><p className="eyebrow">RECENT</p><h2>最近记录</h2></div>
              <button className="quiet-button" onClick={() => void refresh()}>刷新</button>
            </div>
            {error && <div className="error" role="alert">{error}</div>}
            {loading ? <p className="empty">正在读取记录…</p> : rows.length === 0 ? (
              <div className="empty"><span>还没有记录</span><small>从左侧或上方快速记一笔。</small></div>
            ) : (
              <ul className="record-list">
                {rows.slice(0, 8).map((row) => (
                  <li key={row.id}>
                    <div className={`record-icon ${row.kind}`}>{row.kind === "expense" ? "−" : "+"}</div>
                    <div className="record-copy"><strong>{row.category}</strong><span>{row.note || "无备注"} · {time(row.occurredAt)}</span></div>
                    <b className={row.kind}>{row.kind === "expense" ? "−" : "+"}{money(row.amountCents)}</b>
                    <button className="delete" aria-label="移入回收站" onClick={() => void remove(row)}>×</button>
                  </li>
                ))}
              </ul>
            )}
          </article>
        </section>
      </main>

      {deleted && <div className="undo" role="status"><span>记录已移入回收站</span><button onClick={() => void undo()}>撤销</button></div>}
      <nav className="bottom-nav" aria-label="主要导航"><button className="active">概览</button><button disabled>记录</button><button disabled>管家</button><button disabled>我的</button></nav>
    </div>
  );
}
