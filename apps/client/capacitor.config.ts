import type { CapacitorConfig } from "@capacitor/cli";

const config: CapacitorConfig = {
  appId: "com.shidifu.lifeassistant",
  appName: "生活小助手",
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
