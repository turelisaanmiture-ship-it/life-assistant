import { Capacitor } from "@capacitor/core";
import { IonButton } from "@ionic/react";
import { useState, type FormEvent } from "react";
import { useTransactions } from "../app/TransactionsProvider.js";
import type { BackupCreationResult } from "../backup/backup-service.js";
import { ledgerView } from "../domain/ledger.js";
import { TRASH_RETENTION_OPTIONS, parseTrashRetentionDays } from "../domain/trash-retention.js";
import { LoadState } from "../shared/LoadState.js";
import { Page } from "../shared/Page.js";

export function ProfilePage() {
  const {
    rows,
    now,
    ready,
    busy,
    trashRetentionDays,
    setTrashRetentionDays,
    createBackup
  } = useTransactions();
  const { active, deleted } = ledgerView(rows, now);
  const native = Capacitor.isNativePlatform();
  const [showBackupForm, setShowBackupForm] = useState(false);
  const [password, setPassword] = useState("");
  const [confirmation, setConfirmation] = useState("");
  const [backupError, setBackupError] = useState("");
  const [backupResult, setBackupResult] = useState<BackupCreationResult | null>(null);

  async function submitBackup(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setBackupError("");
    setBackupResult(null);
    if (Array.from(password).length < 12) {
      setBackupError("备份密码至少需要 12 个字符");
      return;
    }
    if (password !== confirmation) {
      setBackupError("两次输入的密码不一致");
      return;
    }
    const result = await createBackup(password);
    if (!result) return;
    setBackupResult(result);
    setPassword("");
    setConfirmation("");
    if (result.status === "saved") setShowBackupForm(false);
  }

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
        <div><dt>数据备份</dt><dd>可创建密码加密备份；恢复功能待下一阶段</dd></div>
      </dl>
      <label className="settings-control">回收站自动清理
        <select aria-label="回收站自动清理" disabled={busy} value={trashRetentionDays ?? "off"}
          onChange={(event) => void setTrashRetentionDays(parseTrashRetentionDays(event.target.value))}>
          {TRASH_RETENTION_OPTIONS.map((option) => <option key={option.value ?? "off"} value={option.value ?? "off"}>{option.label}</option>)}
        </select>
        <span>到期后会删除账目及相关操作记录，无法恢复。当前默认关闭。</span>
      </label>
      <section className="backup-section" aria-labelledby="backup-title">
        <div className="panel-heading">
          <div><h2 id="backup-title">加密备份</h2><p className="section-note">包含正常账目、回收站、操作记录和自动清理设置。</p></div>
          {!showBackupForm && <IonButton fill="outline" disabled={busy || !ready}
            onClick={() => { setBackupError(""); setBackupResult(null); setShowBackupForm(true); }}>
            创建备份
          </IonButton>}
        </div>
        {showBackupForm && <form className="backup-form" onSubmit={(event) => void submitBackup(event)}>
          <label>备份密码
            <input aria-label="备份密码" type="password" autoComplete="new-password"
              minLength={12} maxLength={1024} required disabled={busy} value={password}
              onChange={(event) => setPassword(event.target.value)} />
            <span>至少 12 个字符。密码不会保存、上传，也无法找回。</span>
          </label>
          <label>再次输入备份密码
            <input aria-label="再次输入备份密码" type="password" autoComplete="new-password"
              minLength={12} maxLength={1024} required disabled={busy} value={confirmation}
              onChange={(event) => setConfirmation(event.target.value)} />
          </label>
          {backupError && <p className="field-error" role="alert">{backupError}</p>}
          <div className="backup-actions">
            <IonButton type="submit" disabled={busy}>{busy ? "正在生成…" : native ? "选择位置并保存" : "下载备份文件"}</IonButton>
            <IonButton type="button" fill="clear" disabled={busy} onClick={() => {
              setShowBackupForm(false); setPassword(""); setConfirmation(""); setBackupError("");
            }}>取消</IonButton>
          </div>
        </form>}
        <div className="backup-result" aria-live="polite">
          {backupResult?.status === "cancelled" && <p>已取消保存，没有创建备份文件。</p>}
          {backupResult?.status === "saved" && <>
            <strong>备份已保存</strong>
            <p>{backupResult.fileName}</p>
            <p>{backupResult.transactionCount} 笔账目 · {backupResult.auditCount} 条操作记录 · {formatBytes(backupResult.sizeBytes)}</p>
            <p className="backup-hash">文件 SHA-256：<code>{backupResult.sha256}</code></p>
          </>}
        </div>
      </section>
      <div className="warning" role="note"><strong>请勿卸载或清除数据</strong><p>现在可以创建加密备份，但当前版本尚不能恢复。请妥善保管备份文件和密码；{native ? "卸载应用或清除应用数据" : "清除网站数据、使用无痕模式或浏览器回收存储"}仍会删除当前数据。</p></div>
      <IonButton fill="outline" routerLink="/records">管理收支记录</IonButton>
    </section>
    <p className="build-note">阶段 2.2 · 本地加密备份导出<br />备份恢复 / 计划 / 日记 / 审计浏览 / AI：后续迭代</p>
  </Page>;
}

function formatBytes(value: number): string {
  if (value < 1024) return `${value} B`;
  if (value < 1024 * 1024) return `${(value / 1024).toFixed(1)} KiB`;
  return `${(value / (1024 * 1024)).toFixed(1)} MiB`;
}
