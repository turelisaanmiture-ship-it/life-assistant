import { IonApp, IonIcon, IonLabel, IonRouterOutlet, IonTabBar, IonTabButton, IonTabs } from "@ionic/react";
import { IonReactHashRouter } from "@ionic/react-router";
import { Redirect, Route } from "react-router-dom";
import { homeOutline, journalOutline, personCircleOutline, sparklesOutline } from "ionicons/icons";
import { TransactionsProvider } from "./app/TransactionsProvider.js";
import { TransactionsService } from "./application/transactions-service.js";
import { transactionsStore } from "./storage/transactions-store.js";
import { TodayPage } from "./pages/TodayPage.js";
import { RecordsPage } from "./pages/RecordsPage.js";
import { AssistantPage } from "./pages/AssistantPage.js";
import { ProfilePage } from "./pages/ProfilePage.js";

const service = new TransactionsService(transactionsStore);

export function App() {
  return <IonApp>
    <TransactionsProvider service={service}>
      <IonReactHashRouter>
        <IonTabs>
          <IonRouterOutlet>
            <Route exact path="/today" component={TodayPage} />
            <Route exact path="/records" component={RecordsPage} />
            <Route exact path="/assistant" component={AssistantPage} />
            <Route exact path="/profile" component={ProfilePage} />
            <Route exact path="/"><Redirect to="/today" /></Route>
          </IonRouterOutlet>
          <IonTabBar slot="bottom" aria-label="主要导航">
            <IonTabButton tab="today" href="/today"><IonIcon icon={homeOutline} /><IonLabel>今天</IonLabel></IonTabButton>
            <IonTabButton tab="records" href="/records"><IonIcon icon={journalOutline} /><IonLabel>记录</IonLabel></IonTabButton>
            <IonTabButton tab="assistant" href="/assistant"><IonIcon icon={sparklesOutline} /><IonLabel>管家</IonLabel></IonTabButton>
            <IonTabButton tab="profile" href="/profile"><IonIcon icon={personCircleOutline} /><IonLabel>我的</IonLabel></IonTabButton>
          </IonTabBar>
        </IonTabs>
      </IonReactHashRouter>
    </TransactionsProvider>
  </IonApp>;
}
