import { IonButton, IonIcon } from "@ionic/react";
import { sparklesOutline } from "ionicons/icons";
import { Page } from "../shared/Page.js";

export function AssistantPage() {
  return <Page title="管家">
    <div className="page-heading"><p className="eyebrow">A LITTLE HELP, WHEN YOU NEED IT</p><h1>你的生活管家。</h1><p>先把记录照顾好，再让 AI 来帮忙。</p></div>
    <section className="panel feature-state">
      <IonIcon icon={sparklesOutline} aria-hidden="true" />
      <span className="pill">尚未接入</span><h2>AI 管家正在规划中</h2>
      <p>这一版没有模型连接、API Key 输入或聊天发送功能，也不会将你的收支记录上传。</p>
      <ul><li>未来可以用自然语言记账、写计划、查记录。</li><li>发送给模型的数据需要你的授权。</li><li>新增、修改和删除操作须先展示提案，再由你确认。</li></ul>
      <IonButton fill="outline" routerLink="/today">先手动记一笔</IonButton>
    </section>
  </Page>;
}
