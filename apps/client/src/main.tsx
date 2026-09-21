import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import { Refine } from "@refinedev/core";
import { Capacitor } from "@capacitor/core";
import { App } from "./App.js";
import "./styles.css";

if (!Capacitor.isNativePlatform() && "serviceWorker" in navigator && import.meta.env.PROD) {
  window.addEventListener("load", () => {
    void navigator.serviceWorker.register("/sw.js");
  });
}

const root = document.getElementById("root");
if (!root) throw new Error("Missing #root element");

createRoot(root).render(
  <StrictMode>
    <Refine resources={[{ name: "transactions" }]} options={{ warnWhenUnsavedChanges: true }}>
      <App />
    </Refine>
  </StrictMode>
);
