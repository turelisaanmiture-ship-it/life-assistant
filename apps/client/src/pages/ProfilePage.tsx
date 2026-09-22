import { Capacitor } from "@capacitor/core";
import { IonButton } from "@ionic/react";
import { useTransactions } from "../app/TransactionsProvider.js";
import { ledgerView } from "../domain/ledger.js";
import { TRASH_RETENTION_OPTIONS, parseTrashRetentionDays } from "../domain/trash-retention.js";
import { LoadState } from "../shared/LoadState.js";
import { Page } from "../shared/Page.js";

export function ProfilePage() {
  const { rows, now, ready, busy, trashRetentionDays, setTrashRetentionDays } = useTransactions();
  const { active, deleted } = ledgerView(rows, now);
  const native = Capacitor.isNativePlatform();
  return <Page title="我的">
    <div className="page-heading"><p className="eyebrow">ON YOUR DEVICE</p><h1>你的数据，你来掌握。</h1><p>无需账号，本地使用。</p></div>
    <LoadState />
    <section className="panel">
      <h2>数据与隐私</h2>
      <dl className="settings-list">
        <div><dt>存储位置</dt><dd>{native ? "本机 SQLCipher 加密数据库" : "当前浏览器 IndexedDB（未加密）"}</dd></div>
        <div><dt>账本记录</dt><dd>{ready ? active.length + " 笔" : "尚未读取"}</dd></div>
        <div><dt>回收站</dt><dd>{ready ? deleted.length + " 笔，可恢复或彻底删除" : "尚未读取"}</dd></div>
        <div><dt>云端同步</dt><dd>未启用</dd></div>
        <div><dt>AI 联网</dt><dd>未接入</dd></div>
        <div><dt>数据备份</dt><dd>尚未实现</dd></div>
      </dl>
      <label className="settings-control">回收站自动清理
        <select aria-label="回收站自动清理" disabled={busy} value={trashRetentionDays ?? "off"}
          onChange={(event) => void setTrashRetentionDays(parseTrashRetentionDays(event.target.value))}>
          {TRASH_RETENTION_OPTIONS.map((option) => <option key={option.value ?? "off"} value={option.value ?? "off"}>{option.label}</option>)}
        </select>
        <span>到期后会删除账目及相关操作记录，无法恢复。当前默认关闭。</span>
      </label>
      <div className="warning" role="note"><strong>请勿卸载或清除数据</strong><p>当前版本没有导出、备份或恢复能力。{native ? "卸载应用或清除应用数据" : "清除网站数据、使用无痕模式或浏览器回收存储"}可能导致记录永久丢失。回收站不能代替备份。</p></div>
      <IonButton fill="outline" routerLink="/records">管理收支记录</IonButton>
    </section>
    <p className="build-note">阶段 1.1 · 离线记账与回收站生命周期<br />计划 / 日记 / 审计浏览 / 备份 / AI：后续迭代</p>
  </Page>;
}
