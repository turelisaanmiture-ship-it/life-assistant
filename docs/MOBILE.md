# Android 开发与 APK 交付

> 状态：MVP 移动端基线；首个云端调试 APK 已构建成功  
> 更新日期：2026-09-21  
> 当前目标：通过 GitHub Actions 持续生成可安装的 Android 调试 APK。

## 1. 方向决定

项目从“Windows、本地后端和 PWA 优先”调整为“Android APK 优先”。

保留的部分：

- React 客户端、NestJS API、共享 Zod 合约和 pnpm Monorepo。
- Supabase/PostgreSQL 数据模型方向。
- Agent 白名单工具、确认、审计、软删除和撤销边界。
- OpenAI 兼容模型接口与后端持有模型密钥的原则。

调整的部分：

- Capacitor 从后期封装提前到 MVP 基础设施。
- Android APK 成为第一交付物，PWA 改为辅助入口。
- Windows Tauri 安装包延后。
- 手机不依赖 Windows 电脑常开；可用版必须连接 HTTPS 云端 API。
- GitHub Actions 同时承担 JavaScript 检查和 Android 原生构建。

## 2. 运行架构

```mermaid
flowchart TD
    APP["Android APK / Capacitor"] --> API["NestJS HTTPS API"]
    WEB["Web / PWA 辅助入口"] --> API
    API --> DB["Supabase Auth + PostgreSQL"]
    API --> AGENT["受限 AgentRuntime"]
    AGENT --> MODEL["DeepSeek / OpenAI 兼容模型"]
```

APK 内只包含界面和低权限客户端配置。模型密钥、数据库 Service Role Key、业务权限判断和 Agent 工具执行全部留在后端。

## 3. 代码组织

`apps/client` 同时是 Web 客户端和 Capacitor Web 资源来源：

- `src/`：共享 React 业务界面。
- `capacitor.config.ts`：App ID、名称、Web 产物目录和 Android 网络策略。
- `dist/`：Vite 构建产物，不提交 Git。
- `android/`：MVP 阶段由 CI 生成，不提交 Git。

这样可以避免维护两套页面。未来如果加入原生通知、安全存储或 Kotlin 代码，再将 `android/` 纳入版本控制。

## 4. API 地址

浏览器开发环境可以使用相对地址 `/api/v1`，由 Vite 代理到本机 API。

Android APK 没有同源后端，因此必须注入完整地址：

```text
VITE_API_BASE_URL=https://your-api.example.com/api/v1
```

移动端代码会拒绝：

- 缺失的 API 地址。
- 相对 API 地址。
- 非 HTTPS 地址。

这项限制用于防止在真机上通过明文 HTTP 传输日记、财务、健康和登录数据。

## 5. 云端构建

工作流文件：`.github/workflows/android-apk.yml`。

自动流程：

1. 检出私人仓库。
2. 使用 Node.js 24、pnpm 11 和 Java 21。
3. 按锁文件安装依赖。
4. 执行类型检查、测试和生产构建。
5. 根据 Capacitor 8 生成 Android 工程。
6. 使用 Gradle 构建调试 APK。
7. 计算 APK 的 SHA-256。
8. 上传 `life-assistant-debug-apk` 构建产物，保留 14 天。

触发方式：

- 影响移动端的文件推送到 `main`。
- 在 GitHub Actions 页面手动运行，并可临时输入 API 地址。
- 推荐在仓库 Variables 中设置 `MOBILE_API_BASE_URL`。

API 地址不是秘密；DeepSeek 密钥、数据库高权限密钥和正式签名密码不得放入 Variables 或 APK。

## 6. 调试 APK

调试 APK 由 Android 调试密钥自动签名，适合内部安装测试。

安装时 Android 可能要求允许浏览器或文件管理器“安装未知应用”。测试完成后可以关闭该权限。

调试 APK 不等于正式发布版本：

- 不能作为长期身份凭据。
- 不能用于 Google Play 正式发布。
- 不能把真实生产密钥打包进去。
- 每次安装后都要验证登录、网络、返回键、安全区和数据写入。

## 7. 正式签名

准备公开或长期分发时：

1. 由用户创建并持有 Android Keystore。
2. 将 Keystore 的加密表示、别名和密码保存到 GitHub Actions Secrets。
3. 增加独立的 Release 工作流。
4. 构建签名 APK；如发布 Google Play，同时生成 AAB。
5. 保存签名密钥的离线备份。丢失密钥可能导致无法更新已安装应用。

正式签名密钥不会提交到仓库，也不写入文档或聊天日志。

## 8. 测试层级

| 层级 | 云端可完成 | 说明 |
| --- | --- | --- |
| TypeScript、单元、HTTP 测试 | 是 | 现有 `pnpm check` |
| Web 生产构建 | 是 | Vite |
| Android 原生编译 | 是 | GitHub Actions + Gradle |
| Android 模拟器冒烟测试 | 后续 | 登录、导航、旋转、恢复 |
| 真机安装和体验 | 需要用户 | 网络、系统权限、机型兼容 |
| 正式签名与发布 | 需要用户密钥 | Secrets 和发布审批 |

构建成功只能证明 APK 可编译，不代表真实手机体验已经验收。

## 9. 后端前置条件

当前 API 使用内存仓库和 `x-user-id` 开发身份，因此只能验证界面和构建流程。

可实际使用的 APK 上线前必须完成：

- Supabase Auth 登录。
- 后端 JWT 验证。
- PostgreSQL 持久化 Repository。
- RLS 和资源归属测试。
- 可从手机访问的 HTTPS API。
- CORS 仅允许实际 Web 域名和 Capacitor 默认来源 `https://localhost`。
- 限流、日志脱敏、备份恢复和监控。
- 客户端安全保存短期会话，不保存高权限密钥。

## 10. 移动端 MVP 顺序

1. 生成并下载首个调试 APK。
2. 真机验证启动、布局和服务器配置错误提示。
3. 接入 Supabase 登录与持久化记账。
4. 部署 HTTPS 测试后端。
5. 真机完成登录、记账、删除和撤销。
6. 扩展随手记、待办和体重。
7. 接入受限 Agent 与 DeepSeek。
8. 增加 Android 模拟器冒烟测试。
9. 配置正式签名和发布策略。

## 11. 完成标准

移动端基础完成必须满足：

- GitHub Actions 能从干净检出生成 APK。
- APK 构建前完整测试通过。
- APK 和 SHA-256 作为私人仓库构建产物提供。
- APK 不包含模型密钥、Service Role Key或签名密码。
- API 地址可通过工作流配置。
- 真机能启动并适配系统安全区。
- 没有 HTTPS API 时显示明确错误，而不是静默失败。
