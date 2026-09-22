import type { CapacitorConfig } from "@capacitor/cli";
import preview from "./android-preview.json" with { type: "json" };

const variant = process.env.LIFE_BUILD_VARIANT;
if (variant && variant !== preview.variant) throw new Error("Unknown LIFE_BUILD_VARIANT");
const isPreview = variant === preview.variant;

const config: CapacitorConfig = {
  appId: isPreview ? preview.appId : "com.shidifu.lifeassistant",
  appName: isPreview ? preview.appName : "生活小助手",
  webDir: "dist",
  server: {
    androidScheme: "https",
    cleartext: false
  },
  plugins: {
    CapacitorSQLite: {
      androidIsEncryption: true,
      androidBiometric: {
        biometricAuth: false
      }
    }
  }
};

export default config;
