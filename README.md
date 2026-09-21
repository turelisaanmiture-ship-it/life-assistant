# 生活小助手（Life Assistant）

Android APK 优先的个人生活信息管理与 Agent 管家应用。用户既可以在可视化面板中手动记录，也可以通过 Agent 安全地整理、查询和修改生活数据。

当前 MVP 已完成第一条“记一笔支出”纵向切片，并建立 Android 云端构建基础。

## 当前能力

- React 19 响应式客户端，通过 Capacitor 8 封装为 Android App。
- GitHub Actions 自动检查代码、生成调试 APK 并保存构建产物。
- NestJS 模块化 API。
- 新增、查询、汇总、软删除和恢复收支记录。
- 金额以整数“分”保存，创建接口支持幂等键。
- 用户数据隔离和写操作审计基础。
- Supabase/PostgreSQL 表结构与 RLS 策略。
- AgentRuntime 与生活工具接口；DSH 尚未启用。

> 当前 API 仍使用内存仓库和开发身份，只适合开发验证。APK 可以构建，但要在手机上安全保存真实数据，必须先接入 Supabase JWT、持久化仓库和可通过 HTTPS 访问的后端。

## 平台优先级

1. Android APK：当前主要交付目标。
2. 浏览器/PWA：保留作为开发、管理和应急入口。
3. Windows 安装包：延后到移动端 MVP 稳定后评估 Tauri。
4. iOS：不属于当前 MVP。

客户端业务页面保持一套代码，不复制 Android 和 Web 界面。

## 技术栈

- React 19、Refine Core、Vite 8。
- Capacitor 8、Android API 24+。
- NestJS 12。
- TypeScript 7、Zod 4、Vitest 5。
- Supabase Auth、PostgreSQL、RLS（迁移已准备）。
- pnpm workspace、GitHub Actions。

## 本地 Web 开发

要求：Node.js 24+、pnpm 11+。

```bash
cp .env.example .env
pnpm install
pnpm dev
```

默认地址：

- 客户端：`http://localhost:5173`
- API：`http://localhost:3000/api/v1`
- 健康检查：`http://localhost:3000/api/v1/health`

开发模式不得暴露到公共互联网。

## Android 构建

Android App 使用 `apps/client` 的同一套 React 页面。APK 内的 API 地址必须是完整 HTTPS 地址，例如：

```text
https://api.example.com/api/v1
```

常用命令：

```bash
pnpm check
VITE_API_BASE_URL=https://api.example.com/api/v1 pnpm mobile:init
```

云端构建由 `.github/workflows/android-apk.yml` 完成。仓库变量 `MOBILE_API_BASE_URL` 用于指定后端地址；未配置时仍能生成测试 APK，但该 APK 只会显示服务器尚未配置，不能保存真实数据。

构建成功后，从 GitHub Actions 下载 `life-assistant-debug-apk`。详细流程见 [Android 开发与交付](docs/MOBILE.md)。

## 仓库结构

```text
apps/client/                         React、PWA 与 Capacitor 共享客户端
apps/client/capacitor.config.ts      Android 应用配置
apps/api/                            NestJS API
packages/contracts/                  前后端共享 Zod 合约
packages/agent-runtime/              可替换 Agent Runtime 接口
packages/life-tools/                 Agent 白名单生活工具
supabase/migrations/                 版本化数据库迁移
.github/workflows/android-apk.yml    APK 云端构建
docs/                                设计、安全和维护文档
```

MVP 阶段的 Android 原生工程由 CI 根据锁定的 Capacitor 版本生成，不提交 `apps/client/android/`。需要自定义原生 Kotlin/Java 代码时，再将该目录纳入版本控制。

## 下一开发切片

1. 在 Android 真机安装首个调试 APK，验证启动和布局。
2. 接入 Supabase JWT 登录。
3. 用真实 PostgreSQL 仓库替换内存仓库。
4. 部署 HTTPS 测试后端并完成真机登录与记账测试。
5. 在安全工具层稳定后接入受限 DSH。

## 文档

- [完整开发方案](docs/DEVELOPMENT_PLAN.md)
- [Android 开发与交付](docs/MOBILE.md)
- [MVP 设计方案](docs/MVP.md)
- [架构说明](docs/ARCHITECTURE.md)
- [安全规范](docs/SECURITY.md)
- [维护手册](docs/MAINTENANCE.md)

## 安全原则

- APK 不保存 DeepSeek、数据库高权限密钥或正式签名密码。
- Android 版本只连接 HTTPS API。
- Agent 不接触 Shell、文件系统、GitHub 或原始 SQL。
- 删除默认是软删除。
- 正式数据以 PostgreSQL 为唯一事实来源。
- 调试 APK 只用于内部测试；正式发布使用用户持有的独立签名密钥。
