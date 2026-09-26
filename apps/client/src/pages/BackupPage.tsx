import { Capacitor } from "@capacitor/core";
import { IonAlert, IonButton } from "@ionic/react";
import { useState, type FormEvent } from "react";
import { useTransactions } from "../app/TransactionsProvider.js";
import type { BackupCreationResult } from "../backup/backup-service.js";
import type { BackupDirectoryFile } from "../backup/backup-directory.js";
import type {
  BackupRestoreResult,
  PreparedBackup,
  UnlockedBackup
} from "../backup/backup-restore-service.js";
import { LoadState } from "../shared/LoadState.js";
import { Page } from "../shared/Page.js";

export function BackupPage() {
  const {
    ready,
    busy,
    trashRetentionDays,
    backupDirectory,
    configureBackupDirectory,
    createBackup,
    pickBackup,
    prepareDirectoryBackup,
    unlockBackup,
    restoreBackup
  } = useTransactions();
  const native = Capacitor.isNativePlatform();
  const [showBackupForm, setShowBackupForm] = useState(false);
  const [password, setPassword] = useState("");
  const [confirmation, setConfirmation] = useState("");
  const [backupError, setBackupError] = useState("");
  const [backupResult, setBackupResult] = useState<BackupCreationResult | null>(null);
  const [prepared, setPrepared] = useState<PreparedBackup | null>(null);
  const [unlocked, setUnlocked] = useState<UnlockedBackup | null>(null);
  const [restorePassword, setRestorePassword] = useState("");
  const [restoreResult, setRestoreResult] = useState<BackupRestoreResult | null>(null);
  const [confirmRestore, setConfirmRestore] = useState(false);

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

  async function chooseBackup() {
    resetRestoreSelection();
    const result = await pickBackup();
    acceptPreparedBackup(result);
  }

  async function chooseDirectoryBackup(file: BackupDirectoryFile) {
    resetRestoreSelection();
    const result = await prepareDirectoryBackup(file);
    acceptPreparedBackup(result);
  }

  function resetRestoreSelection() {
    setPrepared(null);
    setUnlocked(null);
    setRestorePassword("");
    setRestoreResult(null);
  }

  function acceptPreparedBackup(result: Awaited<ReturnType<typeof pickBackup>>) {
    if (result?.status === "prepared") setPrepared(result);
    else if (result?.status === "cancelled") setRestoreResult(result);
  }

  async function previewRestore(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!prepared) return;
    const result = await unlockBackup(prepared, restorePassword);
    if (result) setUnlocked(result);
  }

  async function performRestore() {
    if (!unlocked) return;
    const result = await restoreBackup(unlocked, restorePassword);
    if (!result) return;
    setRestoreResult(result);
    if (result.status === "restored") {
      setPrepared(null);
      setUnlocked(null);
      setRestorePassword("");
    }
  }

  return <Page title="备份与恢复" backHref="/profile" contentClassName="backup-page">
    <LoadState />
    <section className="panel">
      <div className="backup-intro"><h1>安心保存，随时带走</h1><p>备份文件使用你的密码加密；密码不会保存，也无法找回。</p></div>
      {native && <section className="backup-directory-card" aria-labelledby="backup-directory-title">
        <div className="backup-directory-copy">
          <span className={backupDirectory.configured ? "directory-status ready" : "directory-status"}>
            {backupDirectory.configured ? "已启用" : "需要设置"}
          </span>
          <h2 id="backup-directory-title">专属备份文件夹</h2>
          {backupDirectory.configured ? <>
            <p className="directory-path">{backupDirectory.displayPath}</p>
            <p>启动应用时会检查此位置，并自动检索其中的备份文件。当前找到 {backupDirectory.files.length} 个。</p>
          </> : <p>选择一个父文件夹后，应用会在其中创建或复用“生活小助手备份”。只需授权一次。</p>}
        </div>
        <IonButton fill={backupDirectory.configured ? "outline" : "solid"} disabled={busy}
          onClick={() => void configureBackupDirectory()}>
          {backupDirectory.configured ? "更换位置" : "选择位置并创建"}
        </IonButton>
      </section>}
      <section className="backup-section" aria-labelledby="backup-title">
        <div className="panel-heading">
          <div><h2 id="backup-title">加密备份</h2><p className="section-note">包含账目、随手记、待办目标、体重、回收站、操作记录和自动清理设置。</p></div>
          {!showBackupForm && <IonButton fill="outline"
            disabled={busy || !ready || (native && !backupDirectory.configured)}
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
            <IonButton type="submit" disabled={busy}>{busy ? "正在生成…" : native ? "保存到专属文件夹" : "下载备份文件"}</IonButton>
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
            <p>{backupResult.transactionCount} 笔账目 · {backupResult.noteCount} 条随手记 · {backupResult.taskCount} 项待办 · {backupResult.weightCount} 条体重 · {backupResult.auditCount} 条操作记录 · {formatBytes(backupResult.sizeBytes)}</p>
            <p className="backup-hash">文件 SHA-256：<code>{backupResult.sha256}</code></p>
          </>}
        </div>
      </section>
      <section className="backup-section restore-section" aria-labelledby="restore-title">
        <div className="panel-heading">
          <div><h2 id="restore-title">从备份恢复</h2><p className="section-note">{native
            ? "选择检索到的备份，验证并预览；确认后会自动创建恢复点，再替换数据库。"
            : "先验证并预览；确认后必须下载当前数据的恢复点，才会替换数据库。"}</p></div>
          <IonButton fill="outline" disabled={busy || !ready || (native && !backupDirectory.configured)}
            onClick={() => void chooseBackup()}>
            {native ? "从其他位置选择" : "选择备份文件"}
          </IonButton>
        </div>
        {native && backupDirectory.configured && <div className="backup-library" aria-label="已检索到的备份">
          <div className="backup-library-heading">
            <strong>专属文件夹中的备份</strong>
            <span>{backupDirectory.files.length} 个</span>
          </div>
          {backupDirectory.files.length === 0
            ? <p className="backup-library-empty">还没有备份。创建后会自动显示在这里。</p>
            : <ul>{backupDirectory.files.map((file) => <li key={file.documentId}>
                <button type="button" disabled={busy} onClick={() => void chooseDirectoryBackup(file)}>
                  <span className="backup-kind">{backupKind(file.fileName)}</span>
                  <strong>{file.fileName}</strong>
                  <small>{formatBackupFileMeta(file)}</small>
                </button>
              </li>)}</ul>}
        </div>}
        {prepared && !unlocked && <form className="backup-form" onSubmit={(event) => void previewRestore(event)}>
          <div className="restore-file" role="status">
            <strong>{prepared.fileName}</strong>
            <p>{formatBytes(prepared.sizeBytes)} · 创建于 {formatDate(prepared.inspection.createdAt)}</p>
            <p className="backup-hash">文件 SHA-256：<code>{prepared.sha256}</code></p>
          </div>
          <label>备份密码
            <input aria-label="恢复密码" type="password" autoComplete="current-password"
              maxLength={1024} required disabled={busy} value={restorePassword}
              onChange={(event) => { setRestorePassword(event.target.value); setUnlocked(null); }} />
            <span>密码只用于本机解密，不会保存或上传。</span>
          </label>
          <div className="backup-actions">
            <IonButton type="submit" disabled={busy}>验证并预览</IonButton>
            <IonButton type="button" fill="clear" disabled={busy} onClick={() => {
              setPrepared(null); setUnlocked(null); setRestorePassword("");
            }}>取消</IonButton>
          </div>
        </form>}
        {unlocked && <div className="restore-preview" aria-live="polite">
          <strong>备份已通过密码和完整性校验</strong>
          <dl className="settings-list compact">
            <div><dt>来源版本</dt><dd>{unlocked.preview.appVersion}</dd></div>
            <div><dt>创建时间</dt><dd>{formatDate(unlocked.preview.createdAt)}</dd></div>
            <div><dt>正常账目</dt><dd>{unlocked.preview.activeCount} 笔</dd></div>
            <div><dt>回收站内容</dt><dd>{unlocked.preview.trashCount} 条</dd></div>
            <div><dt>随手记（含回收站）</dt><dd>{unlocked.preview.noteCount} 条</dd></div>
            <div><dt>待办目标（含回收站）</dt><dd>{unlocked.preview.taskCount} 项</dd></div>
            <div><dt>体重记录（含回收站）</dt><dd>{unlocked.preview.weightCount} 条</dd></div>
            <div><dt>操作记录</dt><dd>{unlocked.preview.auditCount} 条</dd></div>
            <div><dt>自动清理</dt><dd>{formatRetention(unlocked.preview.trashRetentionDays)}</dd></div>
          </dl>
          <div className="danger-zone">
            <p>{native
              ? "下一步会自动在专属文件夹创建“恢复前快照”。只有创建成功，才会用以上内容替换当前账目、随手记、待办目标、体重和操作记录。"
              : "下一步会先让你下载“恢复前快照”。只有保存成功，才会用以上内容替换当前账目、随手记、待办目标、体重和操作记录。"}</p>
            <IonButton color="danger" disabled={busy} onClick={() => setConfirmRestore(true)}>
              {native ? "创建恢复点并恢复" : "下载恢复点并恢复"}
            </IonButton>
            <IonButton fill="clear" disabled={busy} onClick={() => {
              setUnlocked(null); setRestorePassword("");
            }}>返回</IonButton>
          </div>
        </div>}
        <div className="backup-result" aria-live="polite">
          {restoreResult?.status === "cancelled" && <p>已取消，现有数据库没有被恢复操作修改。</p>}
          {restoreResult?.status === "restored" && <>
            <strong>恢复完成</strong>
            <p>{restoreResult.transactionCount} 笔账目 · {restoreResult.noteCount} 条随手记 · {restoreResult.taskCount} 项待办 · {restoreResult.weightCount} 条体重 · {restoreResult.auditCount} 条操作记录</p>
            <p>恢复前快照：{restoreResult.safetyBackup.fileName}</p>
            <p className="backup-hash">恢复点 SHA-256：<code>{restoreResult.safetyBackup.sha256}</code></p>
          </>}
        </div>
      </section>
      <IonAlert isOpen={confirmRestore} header="确认替换当前数据？"
        message={native
          ? "系统将先自动保存恢复前快照到专属文件夹。保存成功后，当前账目、随手记、待办目标、体重、回收站、操作记录和自动清理设置会被备份内容替换。"
          : "系统将先要求下载恢复前快照。保存成功后，当前账目、随手记、待办目标、体重、回收站、操作记录和自动清理设置会被备份内容替换。"}
        onDidDismiss={() => setConfirmRestore(false)}
        buttons={[
          { text: "取消", role: "cancel" },
          { text: "继续恢复", role: "destructive", handler: () => { void performRestore(); } }
        ]} />
      <details className="backup-safety"><summary>备份与恢复安全说明</summary><p>备份文件和密码都要保留。恢复前会强制保存当前数据库的加密恢复点；若文件损坏、密码错误或数据库写入失败，现有数据库不会被替换。{native ? "卸载应用或清除应用数据后，需要重新授权备份文件夹。" : "清除网站数据、使用无痕模式或浏览器回收存储可能删除当前数据。"}</p></details>
    </section>
  </Page>;
}

function formatBytes(value: number): string {
  if (value < 1024) return `${value} B`;
  if (value < 1024 * 1024) return `${(value / 1024).toFixed(1)} KiB`;
  return `${(value / (1024 * 1024)).toFixed(1)} MiB`;
}

function formatDate(value: string | number): string {
  return new Intl.DateTimeFormat("zh-CN", {
    dateStyle: "medium",
    timeStyle: "short"
  }).format(new Date(value));
}

function formatBackupFileMeta(file: BackupDirectoryFile): string {
  const details = [formatBytes(file.sizeBytes)];
  if (file.modifiedAt !== null) details.push(formatDate(file.modifiedAt));
  return details.join(" · ");
}

function backupKind(fileName: string): string {
  return fileName.includes("-restore-point-") || fileName.includes("-pre-restore-")
    ? "恢复前快照"
    : "手动备份";
}

function formatRetention(value: 7 | 30 | 90 | null): string {
  return value === null ? "不自动清理" : `保留 ${value} 天`;
}
