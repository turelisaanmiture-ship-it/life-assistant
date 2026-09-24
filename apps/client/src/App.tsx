import { IonApp, IonIcon, IonLabel, IonRouterOutlet, IonTabBar, IonTabButton, IonTabs } from "@ionic/react";
import { IonReactHashRouter } from "@ionic/react-router";
import { Redirect, Route, useLocation } from "react-router-dom";
import { homeOutline, journalOutline, personCircleOutline, sparklesOutline } from "ionicons/icons";
import { TransactionsProvider } from "./app/TransactionsProvider.js";
import { TransactionsService } from "./application/transactions-service.js";
import { transactionsStore } from "./storage/transactions-store.js";
import { TodayPage } from "./pages/TodayPage.js";
import { RecordsPage } from "./pages/RecordsPage.js";
import { AssistantPage } from "./pages/AssistantPage.js";
import { ProfilePage } from "./pages/ProfilePage.js";
import { BackupPage } from "./pages/BackupPage.js";
import { TrashPage } from "./pages/TrashPage.js";
import { PrivacyPage } from "./pages/PrivacyPage.js";
import { AboutPage } from "./pages/AboutPage.js";
import { BackupService } from "./backup/backup-service.js";
import { backupFileSaver } from "./backup/backup-file-saver.js";
import { backupFileReader } from "./backup/backup-file-reader.js";
import { BackupRestoreService } from "./backup/backup-restore-service.js";
import { backupDirectoryService } from "./backup/backup-directory.js";
import packageMetadata from "../package.json" with { type: "json" };

const service = new TransactionsService(transactionsStore);
const backupService = new BackupService(service, backupFileSaver, packageMetadata.version);
const backupRestoreService = new BackupRestoreService(backupFileReader, service, backupService);

export function App() {
  return <IonApp>
    <TransactionsProvider service={service} backupService={backupService}
      backupRestoreService={backupRestoreService} backupDirectoryService={backupDirectoryService}>
      <IonReactHashRouter>
        <AppTabs />
      </IonReactHashRouter>
    </TransactionsProvider>
  </IonApp>;
}

function AppTabs() {
  const location = useLocation();
  const rootPages = new Set(["/today", "/records", "/assistant", "/profile", "/"]);
  const showTabs = rootPages.has(location.pathname);

  return <IonTabs>
    <IonRouterOutlet>
      <Route exact path="/today" component={TodayPage} />
      <Route exact path="/records" component={RecordsPage} />
      <Route exact path="/assistant" component={AssistantPage} />
      <Route exact path="/profile" component={ProfilePage} />
      <Route exact path="/backup" component={BackupPage} />
      <Route exact path="/trash" component={TrashPage} />
      <Route exact path="/privacy" component={PrivacyPage} />
      <Route exact path="/about" component={AboutPage} />
      <Route exact path="/"><Redirect to="/today" /></Route>
    </IonRouterOutlet>
    <IonTabBar slot="bottom" aria-label="主要导航" className={showTabs ? "" : "tab-bar-hidden"}>
      <IonTabButton tab="today" href="/today"><IonIcon icon={homeOutline} /><IonLabel>今天</IonLabel></IonTabButton>
      <IonTabButton tab="records" href="/records"><IonIcon icon={journalOutline} /><IonLabel>记录</IonLabel></IonTabButton>
      <IonTabButton tab="assistant" href="/assistant"><IonIcon icon={sparklesOutline} /><IonLabel>管家</IonLabel></IonTabButton>
      <IonTabButton tab="profile" href="/profile"><IonIcon icon={personCircleOutline} /><IonLabel>我的</IonLabel></IonTabButton>
    </IonTabBar>
  </IonTabs>;
}
