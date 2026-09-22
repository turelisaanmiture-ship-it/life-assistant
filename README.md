# 生活小助手（Life Assistant）

Android APK 优先、完全本地运行的个人生活信息管理与 Agent 管家应用。日常记录不需要账号、登录或业务服务器；只有用户主动调用 LLM 时才联网。

## 当前能力

- React 19 响应式客户端，通过 Capacitor 8 封装为 Android App。
- Android 使用加密 SQLite 保存数据，浏览器开发入口使用 IndexedDB。
- 新增、查询、日期汇总、软删除和恢复收支记录。
- 本地写操作审计、金额整数化和创建幂等键。
- Android 系统云备份和设备迁移备份默认关闭，避免私人数据库被系统自动上传。
- GitHub Actions 自动检查代码、生成调试 APK 和 SHA-256 文件。
- AgentRuntime 与生活工具接口已建立；LLM、Agent 对话和其他生活模块尚未启用。

> 已安装的旧 APK 仍是不可保存数据的界面验证版。本分支构建的新 APK 才包含本地 SQLite；安装后需要在真机完成写入、重启和恢复验证。

## 隐私模型

- 不注册、不登录，不连接 Supabase 或日常业务后端。
- 收支、日记、待办、体重和未来聊天记录均以当前设备为事实来源。
- 没有网络时，除 AI 功能外全部可用。
- 只有用户主动发送消息给模型时，才把完成任务所需的最少上下文发送给所选 LLM 服务商。
- 模型 API Key 不提交 Git、不硬编码 APK；后续由用户输入并保存到 Android Keystore。
- 卸载或清除 App 数据会删除本地数据库。备份/恢复功能完成前，不应保存不可替代的数据。

## 技术栈

- React 19、Refine Core、Vite 8。
- Capacitor 8、`@capacitor-community/sqlite` 8.1.1、SQLCipher。
- 浏览器 IndexedDB 回退。
- TypeScript 7、Zod 4、Vitest 5。
- pnpm workspace、GitHub Actions。
- NestJS 原型保留为开发参考，但 Android App 运行时不依赖它。

## 本地 Web 开发

要求：Node.js 24+、pnpm 11+。

```bash
pnpm install
pnpm dev
```

浏览器地址为 `http://localhost:5173`，数据保存在浏览器 IndexedDB。浏览器数据与 Android SQLite 数据互不共享。

## Android 构建

```bash
pnpm check
pnpm mobile:init
```

不需要 API 地址、Supabase 参数或账号配置。日常云端构建由 `.github/workflows/android-apk.yml` 完成；构建产物为包含 APK 和 SHA-256 文件的 ZIP。

确认版本后，在 GitHub Actions 手动运行 `.github/workflows/release-apk.yml`，填写版本标签和发布名称。工作流会创建私人 GitHub Release，并把 APK 与校验文件作为独立附件上传；授权用户可以直接下载 `.apk`。

Android 原生工程由 CI 根据锁定版本生成。`apps/client/scripts/configure-android.mjs` 会在每次生成后关闭系统云备份，并添加数据提取限制。

## 仓库结构

```text
apps/client/                         Android 与 Web 共享客户端
apps/client/src/storage/             本地 SQLite / IndexedDB Repository
apps/client/scripts/                 Android 隐私配置脚本
apps/api/                            不参与 APK 运行的早期 API 原型
packages/contracts/                  共享 Zod 数据合约
packages/agent-runtime/              可替换 Agent Runtime 接口
packages/life-tools/                 Agent 白名单生活工具
.github/workflows/android-apk.yml    APK 云端构建
.github/workflows/release-apk.yml    版本发布与直接 APK 附件
docs/                                设计、安全和维护文档
```

## 下一开发切片

1. 构建并安装新的本地 SQLite APK。
2. 真机验证新增、重启保留、软删除和撤销。
3. 增加加密备份、恢复与导出。
4. 增加随手记和待办模块。
5. 增加用户填写模型地址、Key 和模型名的安全设置。
6. 接入只拥有本地生活工具权限的 Agent。

## 文档

- [完整开发方案](docs/DEVELOPMENT_PLAN.md)
- [Android 开发与交付](docs/MOBILE.md)
- [MVP 设计方案](docs/MVP.md)
- [架构说明](docs/ARCHITECTURE.md)
- [安全规范](docs/SECURITY.md)
- [维护手册](docs/MAINTENANCE.md)
- [本地优先架构决策](docs/decisions/0001-local-first.md)
