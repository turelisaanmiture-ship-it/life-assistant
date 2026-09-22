import { IonButton } from "@ionic/react";
import { useTransactions } from "../app/TransactionsProvider.js";
import { ledgerView } from "../domain/ledger.js";
import { TransactionForm } from "../features/transactions/TransactionForm.js";
import { TransactionList } from "../features/transactions/TransactionList.js";
import { LoadState } from "../shared/LoadState.js";
import { Page } from "../shared/Page.js";
import { money } from "../shared/format.js";

export function TodayPage() {
  const { rows, now, ready } = useTransactions();
  const { active, summary } = ledgerView(rows, now);
  return <Page title="今天">
    <div className="page-heading"><p className="eyebrow">{new Intl.DateTimeFormat("zh-CN", { month: "long", day: "numeric", weekday: "long" }).format(now)}</p><h1>把日子，一点点记好。</h1><p>从一笔收支开始，让生活有迹可循。</p></div>
    <LoadState />
    <section className="hero-grid" aria-label="今日财务概览">
      <article className="summary-card primary"><span>今日结余</span><strong data-testid="today-balance">{ready ? money(summary.balanceCents) : "—"}</strong><small>收入减去支出 · 人民币</small></article>
      <article className="summary-card"><span>今日支出</span><strong className="expense" data-testid="today-expense">{ready ? money(summary.expenseCents) : "—"}</strong><small>仅统计未删除记录</small></article>
      <article className="summary-card"><span>今日收入</span><strong className="income" data-testid="today-income">{ready ? money(summary.incomeCents) : "—"}</strong><small>按设备本地日期</small></article>
    </section>
    <div className="content-grid">
      <TransactionForm />
      <section className="panel">
        <div className="panel-heading"><div><p className="eyebrow">RECENT</p><h2>最近记录</h2></div><IonButton fill="clear" size="small" routerLink="/records">查看全部</IonButton></div>
        {ready && <TransactionList rows={active.slice(0, 8)} />}
      </section>
    </div>
  </Page>;
}
