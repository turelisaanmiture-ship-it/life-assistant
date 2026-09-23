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
import android.content.ContentResolver;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.UriPermission;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;

import androidx.activity.result.ActivityResult;

import com.getcapacitor.JSObject;
import com.getcapacitor.JSArray;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

@CapacitorPlugin(name = "BackupFile")
public class BackupFilePlugin extends Plugin {
    private static final String MIME_TYPE = "application/vnd.life-assistant.backup+json";
    private static final String BACKUP_DIRECTORY_NAME = "生活小助手备份";
    private static final String PREFERENCES_NAME = "life_assistant_backup_directory";
    private static final String PREF_TREE_URI = "tree_uri";
    private static final String PREF_DIRECTORY_DOCUMENT_ID = "directory_document_id";
    private static final String PREF_DISPLAY_PATH = "display_path";
    private static final int MAX_CONTENT_BYTES = 65 * 1024 * 1024;

    @PluginMethod
    public void directoryStatus(PluginCall call) {
        try {
            DirectoryLocation location = resolveDirectory(true);
            call.resolve(location == null ? unconfiguredStatus() : configuredStatus(location));
        } catch (Exception exception) {
            clearDirectoryPreferences();
            call.reject("无法访问专属备份文件夹，请重新选择位置", "DIRECTORY_UNAVAILABLE", exception);
        }
    }

    @PluginMethod
    public void configureDirectory(PluginCall call) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION |
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION |
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION |
                Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        startActivityForResult(call, intent, "configureDirectoryResult");
    }

    @ActivityCallback
    private void configureDirectoryResult(PluginCall call, ActivityResult activityResult) {
        if (call == null) return;
        Intent data = activityResult.getData();
        if (activityResult.getResultCode() != Activity.RESULT_OK || data == null || data.getData() == null) {
            call.reject("用户取消选择", "USER_CANCELLED");
            return;
        }

        Uri treeUri = data.getData();
        int permissionFlags = data.getFlags() &
                (Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        int requiredFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
        if ((permissionFlags & requiredFlags) != requiredFlags) {
            call.reject("所选位置没有完整的读写权限", "DIRECTORY_PERMISSION_REQUIRED");
            return;
        }

        ContentResolver resolver = getContext().getContentResolver();
        Uri oldTreeUri = storedTreeUri();
        try {
            resolver.takePersistableUriPermission(treeUri, permissionFlags);
            String rootDocumentId = DocumentsContract.getTreeDocumentId(treeUri);
            Uri rootUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocumentId);
            DocumentMetadata root = queryDocument(rootUri);
            if (root == null || !DocumentsContract.Document.MIME_TYPE_DIR.equals(root.mimeType)) {
                throw new IllegalStateException("Selected tree root is not a directory");
            }

            DocumentMetadata directory;
            String displayPath;
            if (BACKUP_DIRECTORY_NAME.equals(root.displayName)) {
                directory = root;
                displayPath = BACKUP_DIRECTORY_NAME;
            } else {
                directory = findOrCreateBackupDirectory(treeUri, rootDocumentId);
                displayPath = friendlyPath(root.displayName, BACKUP_DIRECTORY_NAME);
            }
            DirectoryLocation location = new DirectoryLocation(
                    treeUri,
                    DocumentsContract.buildDocumentUriUsingTree(treeUri, directory.documentId),
                    directory.documentId,
                    displayPath
            );
            JSObject status = configuredStatus(location);
            saveDirectoryPreferences(treeUri, directory.documentId, displayPath);
            if (oldTreeUri != null && !oldTreeUri.equals(treeUri)) {
                try {
                    resolver.releasePersistableUriPermission(oldTreeUri, requiredFlags);
                } catch (Exception ignored) {
                    // A provider may already have revoked the previous grant.
                }
            }
            call.resolve(status);
        } catch (Exception exception) {
            if (oldTreeUri == null || !oldTreeUri.equals(treeUri)) {
                try {
                    resolver.releasePersistableUriPermission(treeUri, permissionFlags);
                } catch (Exception ignored) {
                    // Nothing else to clean up when the provider refuses the grant.
                }
            }
            call.reject("无法创建或访问专属备份文件夹", "DIRECTORY_SETUP_FAILED", exception);
        }
    }

    @PluginMethod
    public void saveToDirectory(PluginCall call) {
        String fileName = call.getString("fileName");
        String mimeType = call.getString("mimeType");
        String contents = call.getString("contents");
        if (!isValidBackupFileName(fileName)) {
            call.reject("备份文件名无效", "INVALID_FILE_NAME");
            return;
        }
        if (!MIME_TYPE.equals(mimeType)) {
            call.reject("备份文件类型无效", "INVALID_MIME_TYPE");
            return;
        }
        if (!isValidContents(contents)) {
            call.reject("备份文件内容无效", "INVALID_CONTENTS");
            return;
        }

        Uri documentUri = null;
        try {
            DirectoryLocation location = requireDirectory();
            documentUri = DocumentsContract.createDocument(
                    getContext().getContentResolver(), location.directoryUri, MIME_TYPE, fileName);
            if (documentUri == null) throw new IllegalStateException("Document provider did not create a file");
            writeContents(documentUri, contents);
            DocumentMetadata metadata = queryDocument(documentUri);
            JSObject result = new JSObject();
            result.put("uri", documentUri.toString());
            result.put("fileName", metadata == null ? fileName : metadata.displayName);
            call.resolve(result);
        } catch (DirectoryNotConfiguredException exception) {
            call.reject("请先设置专属备份文件夹", "DIRECTORY_NOT_CONFIGURED", exception);
        } catch (Exception exception) {
            if (documentUri != null) {
                try {
                    DocumentsContract.deleteDocument(getContext().getContentResolver(), documentUri);
                } catch (Exception ignored) {
                    // The provider may not support deleting a partially written document.
                }
            }
            call.reject("无法写入专属备份文件夹", "WRITE_FAILED", exception);
        }
    }

    @PluginMethod
    public void readDirectoryFile(PluginCall call) {
        String requestedDocumentId = call.getString("documentId");
        if (requestedDocumentId == null || requestedDocumentId.length() == 0 || requestedDocumentId.length() > 1024) {
            call.reject("备份文件标识无效", "INVALID_DOCUMENT_ID");
            return;
        }
        try {
            DirectoryLocation location = requireDirectory();
            DocumentMetadata selected = null;
            for (DocumentMetadata candidate : listBackupFiles(location)) {
                if (requestedDocumentId.equals(candidate.documentId)) {
                    selected = candidate;
                    break;
                }
            }
            if (selected == null) {
                call.reject("备份文件不在专属文件夹中或已被删除", "FILE_NOT_FOUND");
                return;
            }
            if (selected.sizeBytes > MAX_CONTENT_BYTES) {
                call.reject("备份文件超过当前版本支持的大小", "INVALID_CONTENTS");
                return;
            }
            Uri documentUri = DocumentsContract.buildDocumentUriUsingTree(location.treeUri, selected.documentId);
            String contents = readContents(documentUri);
            JSObject result = new JSObject();
            result.put("fileName", selected.displayName);
            result.put("mimeType", selected.mimeType);
            result.put("contents", contents);
            result.put("uri", documentUri.toString());
            call.resolve(result);
        } catch (DirectoryNotConfiguredException exception) {
            call.reject("请先设置专属备份文件夹", "DIRECTORY_NOT_CONFIGURED", exception);
        } catch (Exception exception) {
            call.reject("无法读取专属备份文件夹中的文件", "READ_FAILED", exception);
        }
    }

    @PluginMethod
    public void pick(PluginCall call) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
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
        if (!isValidBackupFileName(fileName)) {
            call.reject("备份文件名无效", "INVALID_FILE_NAME");
            return;
        }
        if (!MIME_TYPE.equals(mimeType)) {
            call.reject("备份文件类型无效", "INVALID_MIME_TYPE");
            return;
        }
        if (!isValidContents(contents)) {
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

    private DirectoryLocation requireDirectory() throws Exception {
        DirectoryLocation location = resolveDirectory(true);
        if (location == null) throw new DirectoryNotConfiguredException();
        return location;
    }

    private DirectoryLocation resolveDirectory(boolean recreateMissingChild) throws Exception {
        SharedPreferences preferences = preferences();
        String treeValue = preferences.getString(PREF_TREE_URI, null);
        String directoryDocumentId = preferences.getString(PREF_DIRECTORY_DOCUMENT_ID, null);
        String displayPath = preferences.getString(PREF_DISPLAY_PATH, null);
        if (treeValue == null || directoryDocumentId == null || displayPath == null) return null;

        Uri treeUri = Uri.parse(treeValue);
        if (!hasPersistedReadWritePermission(treeUri)) {
            clearDirectoryPreferences();
            return null;
        }
        Uri directoryUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, directoryDocumentId);
        DocumentMetadata metadata = queryDocument(directoryUri);
        if (metadata != null && DocumentsContract.Document.MIME_TYPE_DIR.equals(metadata.mimeType)) {
            return new DirectoryLocation(treeUri, directoryUri, directoryDocumentId, displayPath);
        }

        String rootDocumentId = DocumentsContract.getTreeDocumentId(treeUri);
        if (!recreateMissingChild || rootDocumentId.equals(directoryDocumentId)) {
            clearDirectoryPreferences();
            return null;
        }
        DocumentMetadata recreated = findOrCreateBackupDirectory(treeUri, rootDocumentId);
        saveDirectoryPreferences(treeUri, recreated.documentId, displayPath);
        return new DirectoryLocation(
                treeUri,
                DocumentsContract.buildDocumentUriUsingTree(treeUri, recreated.documentId),
                recreated.documentId,
                displayPath
        );
    }

    private DocumentMetadata findOrCreateBackupDirectory(Uri treeUri, String parentDocumentId) throws Exception {
        Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocumentId);
        String[] projection = documentProjection();
        try (Cursor cursor = getContext().getContentResolver().query(childrenUri, projection, null, null, null)) {
            if (cursor != null) {
                while (cursor.moveToNext()) {
                    DocumentMetadata child = metadataFromCursor(cursor);
                    if (BACKUP_DIRECTORY_NAME.equals(child.displayName)) {
                        if (!DocumentsContract.Document.MIME_TYPE_DIR.equals(child.mimeType)) {
                            throw new IllegalStateException("A non-directory document already uses the backup folder name");
                        }
                        return child;
                    }
                }
            }
        }
        Uri parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocumentId);
        Uri createdUri = DocumentsContract.createDocument(
                getContext().getContentResolver(), parentUri,
                DocumentsContract.Document.MIME_TYPE_DIR, BACKUP_DIRECTORY_NAME);
        if (createdUri == null) throw new IllegalStateException("Document provider did not create the backup directory");
        DocumentMetadata created = queryDocument(createdUri);
        if (created == null) throw new IllegalStateException("Created backup directory is unavailable");
        return created;
    }

    private JSObject unconfiguredStatus() {
        JSObject result = new JSObject();
        result.put("configured", false);
        result.put("files", new JSArray());
        return result;
    }

    private JSObject configuredStatus(DirectoryLocation location) throws Exception {
        JSArray files = new JSArray();
        for (DocumentMetadata file : listBackupFiles(location)) {
            JSObject item = new JSObject();
            item.put("documentId", file.documentId);
            item.put("fileName", file.displayName);
            item.put("mimeType", file.mimeType);
            item.put("sizeBytes", Math.max(0, file.sizeBytes));
            if (file.modifiedAt != null) item.put("modifiedAt", file.modifiedAt);
            files.put(item);
        }
        JSObject result = new JSObject();
        result.put("configured", true);
        result.put("displayPath", location.displayPath);
        result.put("files", files);
        return result;
    }

    private List<DocumentMetadata> listBackupFiles(DirectoryLocation location) throws Exception {
        List<DocumentMetadata> files = new ArrayList<>();
        Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
                location.treeUri, location.directoryDocumentId);
        try (Cursor cursor = getContext().getContentResolver().query(
                childrenUri, documentProjection(), null, null, null)) {
            if (cursor == null) throw new IllegalStateException("Document provider did not return folder contents");
            while (cursor.moveToNext()) {
                DocumentMetadata metadata = metadataFromCursor(cursor);
                if (!DocumentsContract.Document.MIME_TYPE_DIR.equals(metadata.mimeType) &&
                        metadata.displayName != null &&
                        metadata.displayName.length() <= 240 &&
                        metadata.displayName.toLowerCase(Locale.ROOT).endsWith(".labackup")) {
                    files.add(metadata);
                }
            }
        }
        return files;
    }

    private DocumentMetadata queryDocument(Uri uri) throws Exception {
        try (Cursor cursor = getContext().getContentResolver().query(
                uri, documentProjection(), null, null, null)) {
            if (cursor == null || !cursor.moveToFirst()) return null;
            return metadataFromCursor(cursor);
        } catch (Exception exception) {
            return null;
        }
    }

    private String[] documentProjection() {
        return new String[] {
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED
        };
    }

    private DocumentMetadata metadataFromCursor(Cursor cursor) {
        int idColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID);
        int nameColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME);
        int mimeColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE);
        int sizeColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE);
        int modifiedColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED);
        if (idColumn < 0 || nameColumn < 0 || mimeColumn < 0 ||
                cursor.isNull(idColumn) || cursor.isNull(nameColumn) || cursor.isNull(mimeColumn)) {
            throw new IllegalStateException("Document provider returned incomplete metadata");
        }
        long size = sizeColumn >= 0 && !cursor.isNull(sizeColumn) ? cursor.getLong(sizeColumn) : 0;
        Long modified = modifiedColumn >= 0 && !cursor.isNull(modifiedColumn)
                ? cursor.getLong(modifiedColumn) : null;
        return new DocumentMetadata(
                cursor.getString(idColumn),
                cursor.getString(nameColumn),
                cursor.getString(mimeColumn),
                Math.max(0, size),
                modified
        );
    }

    private String readContents(Uri uri) throws Exception {
        ByteArrayOutputStream contents = new ByteArrayOutputStream();
        try (InputStream stream = getContext().getContentResolver().openInputStream(uri)) {
            if (stream == null) throw new IllegalStateException("Input stream is unavailable");
            byte[] buffer = new byte[8192];
            int count;
            while ((count = stream.read(buffer)) != -1) {
                if (contents.size() + count > MAX_CONTENT_BYTES) {
                    throw new IllegalStateException("Backup file is too large");
                }
                contents.write(buffer, 0, count);
            }
        }
        if (contents.size() == 0) throw new IllegalStateException("Backup file is empty");
        return new String(contents.toByteArray(), StandardCharsets.UTF_8);
    }

    private void writeContents(Uri uri, String contents) throws Exception {
        try (OutputStream stream = getContext().getContentResolver().openOutputStream(uri, "wt")) {
            if (stream == null) throw new IllegalStateException("Output stream is unavailable");
            try (BufferedWriter writer = new BufferedWriter(
                    new OutputStreamWriter(stream, StandardCharsets.UTF_8))) {
                writer.write(contents);
            }
        }
    }

    private boolean hasPersistedReadWritePermission(Uri treeUri) {
        for (UriPermission permission : getContext().getContentResolver().getPersistedUriPermissions()) {
            if (treeUri.equals(permission.getUri()) && permission.isReadPermission() && permission.isWritePermission()) {
                return true;
            }
        }
        return false;
    }

    private SharedPreferences preferences() {
        return getContext().getSharedPreferences(PREFERENCES_NAME, 0);
    }

    private Uri storedTreeUri() {
        String value = preferences().getString(PREF_TREE_URI, null);
        return value == null ? null : Uri.parse(value);
    }

    private void saveDirectoryPreferences(Uri treeUri, String directoryDocumentId, String displayPath) {
        preferences().edit()
                .putString(PREF_TREE_URI, treeUri.toString())
                .putString(PREF_DIRECTORY_DOCUMENT_ID, directoryDocumentId)
                .putString(PREF_DISPLAY_PATH, displayPath)
                .apply();
    }

    private void clearDirectoryPreferences() {
        preferences().edit().clear().apply();
    }

    private String friendlyPath(String parentName, String childName) {
        if (parentName == null || parentName.trim().length() == 0) return childName;
        return parentName + " > " + childName;
    }

    private boolean isValidBackupFileName(String fileName) {
        return fileName != null && fileName.matches("[A-Za-z0-9._-]{1,160}\\\\.labackup");
    }

    private boolean isValidContents(String contents) {
        return contents != null && contents.length() > 0 &&
                contents.getBytes(StandardCharsets.UTF_8).length <= MAX_CONTENT_BYTES;
    }

    private static class DirectoryLocation {
        final Uri treeUri;
        final Uri directoryUri;
        final String directoryDocumentId;
        final String displayPath;

        DirectoryLocation(Uri treeUri, Uri directoryUri, String directoryDocumentId, String displayPath) {
            this.treeUri = treeUri;
            this.directoryUri = directoryUri;
            this.directoryDocumentId = directoryDocumentId;
            this.displayPath = displayPath;
        }
    }

    private static class DocumentMetadata {
        final String documentId;
        final String displayName;
        final String mimeType;
        final long sizeBytes;
        final Long modifiedAt;

        DocumentMetadata(String documentId, String displayName, String mimeType, long sizeBytes, Long modifiedAt) {
            this.documentId = documentId;
            this.displayName = displayName;
            this.mimeType = mimeType;
            this.sizeBytes = sizeBytes;
            this.modifiedAt = modifiedAt;
        }
    }

    private static class DirectoryNotConfiguredException extends Exception {}
}
`,
  "utf8"
);
