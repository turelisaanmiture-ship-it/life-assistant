import { mkdir, readFile, writeFile } from "node:fs/promises";
import { dirname, resolve } from "node:path";

const manifestPath = resolve("android/app/src/main/AndroidManifest.xml");
const extractionRulesPath = resolve("android/app/src/main/res/xml/data_extraction_rules.xml");

const variant = process.env.LIFE_BUILD_VARIANT;
if (variant) {
  const preview = JSON.parse(await readFile(resolve("android-preview.json"), "utf8"));
  if (variant !== preview.variant) throw new Error("Unknown LIFE_BUILD_VARIANT");
  const gradlePath = resolve("android/app/build.gradle");
  let gradle = await readFile(gradlePath, "utf8");
  if (!gradle.includes('applicationId "' + preview.appId + '"')) {
    throw new Error(`测试包名不匹配，请在独立工作目录用 LIFE_BUILD_VARIANT=${preview.variant} 重新 mobile:init`);
  }
  if (!Number.isSafeInteger(preview.versionCode) || preview.versionCode < 1 ||
      !/^[0-9]+\.[0-9]+\.[0-9]+-alpha\.[0-9]+$/.test(preview.versionName)) {
    throw new Error("Invalid Android preview version");
  }
  if (!/versionCode \d+/.test(gradle) || !/versionName "[^"]+"/.test(gradle)) {
    throw new Error("Android template version fields changed");
  }
  gradle = gradle.replace(/versionCode \d+/, "versionCode " + preview.versionCode)
    .replace(/versionName "[^"]+"/, 'versionName "' + preview.versionName + '"');
  await writeFile(gradlePath, gradle, "utf8");
}

let manifest = await readFile(manifestPath, "utf8");
manifest = manifest.replace('android:allowBackup="true"', 'android:allowBackup="false"');

if (!manifest.includes("android:fullBackupContent")) {
  manifest = manifest.replace(
    'android:allowBackup="false"',
    'android:allowBackup="false"\n        android:fullBackupContent="false"\n        android:dataExtractionRules="@xml/data_extraction_rules"'
  );
}

await writeFile(manifestPath, manifest, "utf8");
await mkdir(dirname(extractionRulesPath), { recursive: true });
await writeFile(
  extractionRulesPath,
  `<?xml version="1.0" encoding="utf-8"?>
<data-extraction-rules>
    <cloud-backup>
        <exclude domain="root" />
        <exclude domain="database" />
        <exclude domain="sharedpref" />
        <exclude domain="external" />
    </cloud-backup>
    <device-transfer>
        <exclude domain="root" />
        <exclude domain="database" />
        <exclude domain="sharedpref" />
        <exclude domain="external" />
    </device-transfer>
</data-extraction-rules>
`,
  "utf8"
);
