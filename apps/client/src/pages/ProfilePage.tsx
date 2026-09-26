import { Capacitor } from "@capacitor/core";
import { IonIcon } from "@ionic/react";
import { archiveOutline, chevronForwardOutline, informationCircleOutline, shieldCheckmarkOutline, trashOutline } from "ionicons/icons";
import { Link } from "react-router-dom";
import { useTransactions } from "../app/TransactionsProvider.js";
import { ledgerView } from "../domain/ledger.js";
import { LoadState } from "../shared/LoadState.js";
import { Page } from "../shared/Page.js";

export function ProfilePage() {
  const { rows, notes, tasks, weights, now, ready, backupDirectory } = useTransactions();
  const { active, deleted } = ledgerView(rows, now);
  const activeNotes = notes.filter((row) => row.deletedAt === null);
  const activeTasks = tasks.filter((row) => row.deletedAt === null);
  const activeWeights = weights.filter((row) => row.deletedAt === null);
  const trashCount = deleted.length + notes.filter((row) => row.deletedAt !== null).length + tasks.filter((row) => row.deletedAt !== null).length + weights.filter((row) => row.deletedAt !== null).length;
  const native = Capacitor.isNativePlatform();

  return <Page title="我的" contentClassName="profile-page">
    <LoadState />
    <section className="profile-summary">
      <div><strong>{ready ? active.length + activeNotes.length + activeTasks.length + activeWeights.length : "—"}</strong><span>本机记录</span></div>
      <div><strong>{ready ? trashCount : "—"}</strong><span>回收站</span></div>
      <p><i aria-hidden="true" />{native ? "数据保存在本机加密数据库" : "数据保存在当前浏览器"}</p>
    </section>

    <nav className="settings-menu" aria-label="设置">
      <Link to="/backup">
        <span className="settings-icon"><IonIcon icon={archiveOutline} /></span>
        <span><strong>备份与恢复</strong><small>{backupDirectory.configured ? `专属文件夹已启用 · ${backupDirectory.files.length} 个备份` : "创建密码加密备份"}</small></span>
        <IonIcon icon={chevronForwardOutline} aria-hidden="true" />
      </Link>
      <Link to="/trash">
        <span className="settings-icon"><IonIcon icon={trashOutline} /></span>
        <span><strong>回收站</strong><small>{ready ? `${trashCount} 条内容` : "正在读取"}</small></span>
        <IonIcon icon={chevronForwardOutline} aria-hidden="true" />
      </Link>
      <Link to="/privacy">
        <span className="settings-icon"><IonIcon icon={shieldCheckmarkOutline} /></span>
        <span><strong>数据与隐私</strong><small>本地存储和数据说明</small></span>
        <IonIcon icon={chevronForwardOutline} aria-hidden="true" />
      </Link>
      <Link to="/about">
        <span className="settings-icon"><IonIcon icon={informationCircleOutline} /></span>
        <span><strong>关于</strong><small>版本与功能进度</small></span>
        <IonIcon icon={chevronForwardOutline} aria-hidden="true" />
      </Link>
    </nav>
  </Page>;
}
