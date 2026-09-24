import { IonApp, IonIcon, IonLabel, IonRouterOutlet, IonTabBar, IonTabButton, IonTabs } from "@ionic/react";
import { IonReactHashRouter } from "@ionic/react-router";
import { Redirect, Route, useLocation } from "react-router-dom";
import {
  home,
  homeOutline,
  journal,
  journalOutline,
  personCircle,
  personCircleOutline,
  sparkles,
  sparklesOutline,
} from "ionicons/icons";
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
const primaryTabs = [
  { tab: "today", href: "/today", label: "今天", icon: home, outlineIcon: homeOutline },
  { tab: "records", href: "/records", label: "记录", icon: journal, outlineIcon: journalOutline },
  { tab: "assistant", href: "/assistant", label: "管家", icon: sparkles, outlineIcon: sparklesOutline },
  { tab: "profile", href: "/profile", label: "我的", icon: personCircle, outlineIcon: personCircleOutline },
] as const;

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
      {primaryTabs.map(({ tab, href, label, icon, outlineIcon }) => {
        const selected = location.pathname === href || (href === "/today" && location.pathname === "/");
        return <IonTabButton className="primary-tab" tab={tab} href={href} key={tab}
          aria-current={selected ? "page" : undefined}>
          <IonIcon className="primary-tab-icon" icon={selected ? icon : outlineIcon}
            data-icon-variant={selected ? "filled" : "outline"} aria-hidden="true" />
          <IonLabel>{label}</IonLabel>
        </IonTabButton>;
      })}
    </IonTabBar>
  </IonTabs>;
}
