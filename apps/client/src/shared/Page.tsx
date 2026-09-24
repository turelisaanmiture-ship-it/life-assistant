import { IonBackButton, IonButtons, IonContent, IonHeader, IonPage, IonTitle, IonToolbar } from "@ionic/react";
import type { ReactNode } from "react";

export function Page({ title, children, backHref, end, contentClassName = "" }: {
  title: string;
  children: ReactNode;
  backHref?: string;
  end?: ReactNode;
  contentClassName?: string;
}) {
  return (
    <IonPage>
      <IonHeader className="ion-no-border">
        <IonToolbar>
          {backHref && <IonButtons slot="start"><IonBackButton defaultHref={backHref} text="" /></IonButtons>}
          <IonTitle>{title}</IonTitle>
          {end && <IonButtons slot="end">{end}</IonButtons>}
        </IonToolbar>
      </IonHeader>
      <IonContent>
        <main className={`page-content ${contentClassName}`.trim()}>
          <h1 className="sr-only">{title}</h1>
          {children}
        </main>
      </IonContent>
    </IonPage>
  );
}
