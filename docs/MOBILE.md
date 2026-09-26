# Android 开发与 APK 交付

> 状态：阶段 3.3 体重记录测试版待真机验收
> 更新日期：2026-09-24

## 1. 运行方式

Android APK 不需要账号、Supabase、业务服务器或 API 地址。React 页面和本地 Repository 都打包在 App 内：

```mermaid
flowchart TD
    APP["Capacitor APK"] --> UI["React 页面"]
    UI --> DB["本地加密 SQLite"]
    UI --> MODEL["按需调用 LLM API"]
```

只有未来的 Agent 对话需要网络。普通记录、查询、汇总、删除和恢复全部离线运行。

## 2. 本地数据库

- Android：`@capacitor-community/sqlite` 8.1.1 + SQLCipher。
- 首次启动生成随机数据库口令，由插件安全存储。
- 账目、随手记、待办、体重与审计日志处于同一个加密数据库。
- 浏览器开发入口使用 IndexedDB，和 Android 数据互不共享。
- 数据库结构通过 `PRAGMA user_version` 和后续版本化迁移维护。

当前数据库版本 4 已支持：账目、随手记、待办、长期目标和体重记录的幂等创建、编辑、查询、筛选、软删除、恢复、彻底删除和本地审计；旧版数据库启动时按 v1 → v2 → v3 → v4 原地迁移。

## 3. Android 隐私配置

Capacitor 原生工程由 CI 生成。`apps/client/scripts/configure-android.mjs` 会在生成后自动：

- 设置 `android:allowBackup="false"`。
- 设置 `android:fullBackupContent="false"`。
- 添加 `data_extraction_rules.xml`，排除数据库、SharedPreferences、根目录和外部目录。

这避免 Android 系统在未经过 App 明确备份流程时，把私人数据库自动上传到系统云备份或复制到新设备。

用户备份由应用主动创建和恢复：阶段 2.4 首次使用系统目录界面授权父目录，在其中创建或复用“生活小助手备份”。后续启动自动校验、扫描和显示该位置，创建备份与恢复前快照不再重复弹出保存界面；重装后需重新授权。

## 4. 云端构建

工作流：`.github/workflows/android-apk.yml`。

自动流程：

1. 检出私人仓库。
2. 使用 Node.js 24、pnpm 11 和 Java 21。
3. 按锁文件安装依赖。
4. 执行类型检查、测试和生产构建。
5. 生成 Capacitor Android 工程并应用隐私配置。
6. 编译调试 APK。
7. 计算 SHA-256。
8. 上传 `life-assistant-debug-apk`，保留 14 天。

不需要配置任何仓库变量或云端服务地址。

### 发布可直接下载的 APK

确认一个测试或正式版本后，在 GitHub Actions 中运行 `Release APK`：

1. 填写语义化版本标签，例如 `v0.2.0-alpha.2`。
2. 填写发布名称，并选择是否标记为预发布。
3. 工作流重新执行测试、隐私配置检查和 Android 原生编译。
4. 编译通过后创建私人 GitHub Release，将 `.apk` 与 `.apk.sha256` 作为独立附件上传。

Release 页面和附件继承私人仓库权限，只有获得仓库访问权限并登录 GitHub 的账号可以下载。正式发布前应改用用户持有且稳定保存的独立签名密钥；当前工作流生成的是调试签名 APK。

## 5. 本地命令

```bash
pnpm install --frozen-lockfile
pnpm check
pnpm mobile:init
```

已有 `apps/client/android` 时使用：

```bash
pnpm mobile:sync
cd apps/client/android
./gradlew --no-daemon assembleDebug
```

## 6. 真机验收

新 APK 必须验证：

1. 在飞行模式下启动。
2. 新增一笔支出和收入。
3. 彻底结束 App 后重开，数据仍存在。
4. 今日汇总正确。
5. 删除后可以撤销恢复。
6. 升级覆盖安装后数据仍存在。
7. Android 系统设置中无 App 自动云备份数据。
8. 卸载会清除数据；备份功能完成前界面必须保留提醒。

## 7. 模型联网规则

当前版本不调用模型。后续接入时：

- 用户在 App 内填写 Base URL、API Key 和模型名。
- API Key 进入 Android Keystore 安全存储，不进入 GitHub、构建变量或普通 SQLite 字段。
- 只允许 HTTPS。
- 只有用户主动发送消息时发起请求。
- 调用前展示第三方服务商和将发送的数据范围。
- Agent 不能发起任意网络请求，只能使用固定 ModelProvider。

## 8. 调试与正式签名

调试 APK 只适合内部安装。正式发布时由用户创建并持有 Android Keystore，通过 GitHub Actions Secrets 注入独立 Release 工作流，同时生成签名 APK 和可选 AAB。

## 9. 当前限制

- 专属备份文件夹、自动检索、失败安全恢复、阶段 3.1 随手记和阶段 3.2 待办已通过真机功能验收；阶段 3.3 体重、数据库 v4、备份 v4 与小屏 UI 待真机回归。
- 尚未做 Android 模拟器自动数据库测试。
- SQLite 加密已经接线，但仍需真机运行验证。
- Windows 版本延后；预计复用领域 Repository，使用 Tauri + SQLite。
