import { IonContent, IonHeader, IonPage, IonTitle, IonToolbar } from "@ionic/react";
import type { ReactNode } from "react";

export function Page({ title, children }: { title: string; children: ReactNode }) {
  return (
    <IonPage>
      <IonHeader className="ion-no-border">
        <IonToolbar>
          <IonTitle>生活小助手 <span className="toolbar-section">/ {title}</span></IonTitle>
          <span slot="end" className="local-badge"><i /> 本地离线</span>
        </IonToolbar>
      </IonHeader>
      <IonContent>
        <main className="page-content">{children}</main>
      </IonContent>
    </IonPage>
  );
}
