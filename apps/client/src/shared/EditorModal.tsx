import {
  IonButton,
  IonButtons,
  IonContent,
  IonHeader,
  IonIcon,
  IonModal,
  IonTitle,
  IonToolbar
} from "@ionic/react";
import { closeOutline } from "ionicons/icons";
import type { ReactNode } from "react";

export function EditorModal({ isOpen, title, dirty, onClose, children }: {
  isOpen: boolean;
  title: string;
  dirty: boolean;
  onClose: () => void;
  children: ReactNode;
}) {
  function requestClose() {
    if (!dirty || window.confirm("有未保存的修改，确定放弃吗？")) onClose();
  }

  return <IonModal
    isOpen={isOpen}
    className="editor-modal"
    canDismiss={async () => !dirty || window.confirm("有未保存的修改，确定放弃吗？")}
    onDidDismiss={onClose}
  >
    <IonHeader className="ion-no-border">
      <IonToolbar>
        <IonButtons slot="start">
          <IonButton aria-label={`关闭${title}`} onClick={requestClose}>
            <IonIcon icon={closeOutline} aria-hidden="true" />
          </IonButton>
        </IonButtons>
        <IonTitle>{title}</IonTitle>
      </IonToolbar>
    </IonHeader>
    <IonContent>
      <main className="editor-content">{children}</main>
    </IonContent>
  </IonModal>;
}
