# 生活小助手（Life Assistant）

Android APK 优先、完全本地运行的个人生活信息管理与 Agent 管家应用。日常记录不需要账号、登录或业务服务器；只有用户主动调用 LLM 时才联网。

## 当前能力

- React 19 + Ionic 8.8 客户端，通过 Capacitor 8 封装为 Android App。
- “今天 / 记录 / 管家 / 我的”四个主导航页；备份恢复、回收站、隐私和关于使用独立二级页面。
- Android 使用加密 SQLite 保存数据，浏览器开发入口使用 IndexedDB。
- 新增、查询、日期汇总、软删除和恢复收支记录。
- 随手记支持生活、日记、工作、备忘四类，以及标签、日期、编辑、搜索和分类筛选。
- 待办与长期目标支持优先级、可选截止时间、完成/重开、编辑、搜索和筛选。
- 体重支持精确到克的本地记录、变化值、最近趋势、编辑、搜索和完整回收站生命周期。
- 回收站支持恢复、单条彻底删除、清空，以及可选 7/30/90 天自动清理；默认不自动清理。
- 可按分类/备注关键词查找收支；今日统计跨午夜更新。
- 本地写操作审计、金额整数化和创建幂等键。
- 可创建和恢复密码加密的 `.labackup` 文件；Android 使用一次授权的专属文件夹自动保存、检索备份和恢复前快照。
- Android 系统云备份和设备迁移备份默认关闭，避免私人数据库被系统自动上传。
- GitHub Actions 自动检查代码、生成调试 APK 和 SHA-256 文件。
- AgentRuntime 与生活工具接口已建立；LLM、Agent 对话和其他生活模块尚未启用。

> 阶段 3.3 体重记录与变化、数据库 v4 和备份快照 v4 已完成开发，当前进入 Android 真机功能验收；固定签名与覆盖升级仍未完成。

## 隐私模型

- 不注册、不登录，不连接 Supabase 或日常业务后端。
- 收支、日记、待办、体重和未来聊天记录均以当前设备为事实来源。
- 已实现的记账、随手记、待办、体重、备份与恢复功能无需网络。AI 尚未实现。
- 只有用户主动发送消息给模型时，才把完成任务所需的最少上下文发送给所选 LLM 服务商。
- 模型 API Key 不提交 Git、不硬编码 APK；后续由用户输入并保存到 Android Keystore。
- 卸载或清除 App 数据会删除本地数据库，但不会主动删除用户授权的共享备份文件夹；重装后需重新授权原位置。请把备份文件和密码分开妥善保管，并定期执行恢复演练。

## 技术栈

- React 19、Ionic React 8.8.0、React Router 5.3.4、Vite 8（Refine 已移除）。
- Capacitor 8、`@capacitor-community/sqlite` 8.1.1、SQLCipher。
- 浏览器 IndexedDB 回退。
- TypeScript 7、Zod 4、Vitest 5、Playwright 浏览器回归。
- pnpm workspace、GitHub Actions。
- NestJS 原型保留为开发参考，但 Android App 运行时不依赖它。

## 本地 Web 开发

要求：Node.js 24+、pnpm 11+。

```bash
pnpm install
pnpm dev
```

浏览器地址为 `http://localhost:5173`，数据保存在浏览器 IndexedDB。浏览器数据与 Android SQLite 数据互不共享。

生产构建才启用离线资源缓存；首次在线打开并完成缓存后可离线重启。开发服务器不注册 Service Worker。

浏览器回归（手机视口和桌面视口，不替代 Android 真机测试）：

```bash
pnpm --filter @life-assistant/client exec playwright install --with-deps chromium
pnpm --filter @life-assistant/client test:e2e
```

## Android 构建

```bash
pnpm check
pnpm mobile:init
```

不需要 API 地址、Supabase 参数或账号配置。日常云端构建由 `.github/workflows/android-apk.yml` 完成；构建产物为包含 APK 和 SHA-256 文件的 ZIP。

确认版本后，在专用 release 分支运行 `.github/workflows/release-apk.yml`。版本标签和发布名称从受审查的版本元数据生成；工作流会创建私人 GitHub Release，并把 APK 与校验文件作为独立附件上传，授权用户可以直接下载 `.apk`。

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

1. 完成阶段 3.3 真机验收：体重记录、变化趋势、统一回收站、备份 v4 与小屏布局。
2. 阶段 4：安全模型设置和 Android Keystore 密钥保存。
3. 阶段 5：最小上下文、只读问答和经确认的 Agent 写入提案。
4. 后续身体指标：睡眠、步数和运动按独立纵向切片实现。

## 文档

- [阶段 1 实施与验收状态](docs/PHASE_1.md)
- [阶段 1.1 回收站生命周期](docs/PHASE_1_1.md)
- [阶段 2.1 加密备份协议核心](docs/PHASE_2_1.md)
- [阶段 2.2 加密备份导出](docs/PHASE_2_2.md)
- [阶段 2.3 加密备份恢复](docs/PHASE_2_3.md)
- [阶段 2.4 专属备份文件夹](docs/PHASE_2_4.md)
- [阶段 3.1 随手记](docs/PHASE_3_1.md)
- [阶段 3.2 待办与长期目标](docs/PHASE_3_2.md)
- [阶段 3.3 体重记录与变化](docs/PHASE_3_3.md)
- [UI 改造实施说明](docs/UI_REFRESH.md)
- [第三方依赖声明](THIRD_PARTY_NOTICES.md)

- [完整开发方案](docs/DEVELOPMENT_PLAN.md)
- [Android 开发与交付](docs/MOBILE.md)
- [MVP 设计方案](docs/MVP.md)
- [架构说明](docs/ARCHITECTURE.md)
- [安全规范](docs/SECURITY.md)
- [维护手册](docs/MAINTENANCE.md)
- [本地优先架构决策](docs/decisions/0001-local-first.md)
