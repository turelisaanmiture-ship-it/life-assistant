import { mkdir, readFile, readdir, writeFile } from "node:fs/promises";
import { dirname, resolve } from "node:path";

const manifestPath = resolve("android/app/src/main/AndroidManifest.xml");
const extractionRulesPath = resolve("android/app/src/main/res/xml/data_extraction_rules.xml");
const javaRoot = resolve("android/app/src/main/java");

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

async function findMainActivity(directory) {
  const entries = await readdir(directory, { withFileTypes: true });
  for (const entry of entries) {
    const path = resolve(directory, entry.name);
    if (entry.isDirectory()) {
      const nested = await findMainActivity(path);
      if (nested) return nested;
    } else if (entry.name === "MainActivity.java") {
      return path;
    }
  }
  return null;
}

const mainActivityPath = await findMainActivity(javaRoot);
if (!mainActivityPath) throw new Error("Android MainActivity.java not found");
let mainActivity = await readFile(mainActivityPath, "utf8");
const packageMatch = mainActivity.match(/^package ([A-Za-z0-9_.]+);/m);
if (!packageMatch) throw new Error("Android MainActivity package not found");
if (!mainActivity.includes("registerPlugin(BackupFilePlugin.class)")) {
  if (!mainActivity.includes("public class MainActivity extends BridgeActivity {}")) {
    throw new Error("Android MainActivity template changed");
  }
  mainActivity = mainActivity
    .replace(
      "import com.getcapacitor.BridgeActivity;",
      "import android.os.Bundle;\n\nimport com.getcapacitor.BridgeActivity;"
    )
    .replace(
      "public class MainActivity extends BridgeActivity {}",
      `public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(BackupFilePlugin.class);
        super.onCreate(savedInstanceState);
    }
}`
    );
}
const registration = "registerPlugin(BackupFilePlugin.class);";
const bridgeCreation = "super.onCreate(savedInstanceState);";
if (mainActivity.indexOf(registration) > mainActivity.indexOf(bridgeCreation)) {
  mainActivity = mainActivity.replace(
    `        ${bridgeCreation}\n        ${registration}`,
    `        ${registration}\n        ${bridgeCreation}`
  );
}
if (mainActivity.indexOf(registration) < 0 ||
    mainActivity.indexOf(registration) > mainActivity.indexOf(bridgeCreation)) {
  throw new Error("BackupFilePlugin must be registered before the Capacitor bridge is created");
}
await writeFile(mainActivityPath, mainActivity, "utf8");

const backupPluginPath = resolve(dirname(mainActivityPath), "BackupFilePlugin.java");
await writeFile(
  backupPluginPath,
  `package ${packageMatch[1]};

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;

import androidx.activity.result.ActivityResult;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.ActivityCallback;
import com.getcapacitor.annotation.CapacitorPlugin;

import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

@CapacitorPlugin(name = "BackupFile")
public class BackupFilePlugin extends Plugin {
    private static final String MIME_TYPE = "application/vnd.life-assistant.backup+json";
    private static final int MAX_CONTENT_BYTES = 65 * 1024 * 1024;

    @PluginMethod
    public void pick(PluginCall call) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(MIME_TYPE);
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[] {
            MIME_TYPE, "application/json", "application/octet-stream"
        });
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivityForResult(call, intent, "pickResult");
    }

    @ActivityCallback
    private void pickResult(PluginCall call, ActivityResult activityResult) {
        if (call == null) return;
        Intent data = activityResult.getData();
        if (activityResult.getResultCode() != Activity.RESULT_OK || data == null || data.getData() == null) {
            call.reject("用户取消选择", "USER_CANCELLED");
            return;
        }

        Uri uri = data.getData();
        try {
            String fileName = null;
            long declaredSize = -1;
            try (Cursor cursor = getContext().getContentResolver().query(
                    uri, new String[] { OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE },
                    null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    int nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                    int sizeColumn = cursor.getColumnIndex(OpenableColumns.SIZE);
                    if (nameColumn >= 0 && !cursor.isNull(nameColumn)) fileName = cursor.getString(nameColumn);
                    if (sizeColumn >= 0 && !cursor.isNull(sizeColumn)) declaredSize = cursor.getLong(sizeColumn);
                }
            }
            if (fileName == null || fileName.length() > 240 ||
                    !fileName.toLowerCase(Locale.ROOT).endsWith(".labackup")) {
                call.reject("请选择 .labackup 备份文件", "INVALID_FILE_NAME");
                return;
            }
            if (declaredSize > MAX_CONTENT_BYTES) {
                call.reject("备份文件超过当前版本支持的大小", "INVALID_CONTENTS");
                return;
            }

            ByteArrayOutputStream contents = new ByteArrayOutputStream();
            try (InputStream stream = getContext().getContentResolver().openInputStream(uri)) {
                if (stream == null) throw new IllegalStateException("Input stream is unavailable");
                byte[] buffer = new byte[8192];
                int count;
                while ((count = stream.read(buffer)) != -1) {
                    if (contents.size() + count > MAX_CONTENT_BYTES) {
                        call.reject("备份文件超过当前版本支持的大小", "INVALID_CONTENTS");
                        return;
                    }
                    contents.write(buffer, 0, count);
                }
            }
            if (contents.size() == 0) {
                call.reject("备份文件为空", "INVALID_CONTENTS");
                return;
            }
            JSObject result = new JSObject();
            result.put("fileName", fileName);
            result.put("mimeType", getContext().getContentResolver().getType(uri));
            result.put("contents", new String(contents.toByteArray(), StandardCharsets.UTF_8));
            result.put("uri", uri.toString());
            call.resolve(result);
        } catch (Exception exception) {
            call.reject("无法读取备份文件", "READ_FAILED", exception);
        }
    }

    @PluginMethod
    public void save(PluginCall call) {
        String fileName = call.getString("fileName");
        String mimeType = call.getString("mimeType");
        String contents = call.getString("contents");
        if (fileName == null || !fileName.matches("[A-Za-z0-9._-]{1,160}\\\\.labackup")) {
            call.reject("备份文件名无效", "INVALID_FILE_NAME");
            return;
        }
        if (!MIME_TYPE.equals(mimeType)) {
            call.reject("备份文件类型无效", "INVALID_MIME_TYPE");
            return;
        }
        if (contents == null || contents.length() == 0 ||
                contents.getBytes(StandardCharsets.UTF_8).length > MAX_CONTENT_BYTES) {
            call.reject("备份文件内容无效", "INVALID_CONTENTS");
            return;
        }

        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(MIME_TYPE);
        intent.putExtra(Intent.EXTRA_TITLE, fileName);
        intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        startActivityForResult(call, intent, "saveResult");
    }

    @ActivityCallback
    private void saveResult(PluginCall call, ActivityResult activityResult) {
        if (call == null) return;
        Intent data = activityResult.getData();
        if (activityResult.getResultCode() != Activity.RESULT_OK || data == null || data.getData() == null) {
            call.reject("用户取消保存", "USER_CANCELLED");
            return;
        }

        Uri uri = data.getData();
        try (OutputStream stream = getContext().getContentResolver().openOutputStream(uri, "wt")) {
            if (stream == null) throw new IllegalStateException("Output stream is unavailable");
            try (BufferedWriter writer = new BufferedWriter(
                    new OutputStreamWriter(stream, StandardCharsets.UTF_8))) {
                writer.write(call.getString("contents"));
            }
            JSObject result = new JSObject();
            result.put("uri", uri.toString());
            call.resolve(result);
        } catch (Exception exception) {
            try {
                getContext().getContentResolver().delete(uri, null, null);
            } catch (Exception ignored) {
                // The document provider may not allow deletion after a failed write.
            }
            call.reject("无法写入备份文件", "WRITE_FAILED", exception);
        }
    }
}
`,
  "utf8"
);
