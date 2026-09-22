import { mkdir, readFile, writeFile } from "node:fs/promises";
import { dirname, resolve } from "node:path";

const manifestPath = resolve("android/app/src/main/AndroidManifest.xml");
const extractionRulesPath = resolve("android/app/src/main/res/xml/data_extraction_rules.xml");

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
