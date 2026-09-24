import { IonButton, IonIcon } from "@ionic/react";
import { sparklesOutline } from "ionicons/icons";
import { Page } from "../shared/Page.js";

export function AssistantPage() {
  return <Page title="管家" contentClassName="assistant-page">
    <section className="surface feature-state">
      <IonIcon icon={sparklesOutline} aria-hidden="true" />
      <span className="pill">筹备中</span><h1>更聪明地整理生活</h1>
      <p>未来可用自然语言记账、写计划和查记录。启用联网前，我们会清楚说明哪些数据将被使用。</p>
      <IonButton fill="outline" routerLink="/today">先记录今天</IonButton>
    </section>
  </Page>;
}
