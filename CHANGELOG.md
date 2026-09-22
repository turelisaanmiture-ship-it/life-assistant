# Changelog

本项目遵循语义化版本。当前处于 MVP 开发阶段。

## Unreleased

### Changed

- 阶段 1：将单页面板拆为页面、功能组件、应用服务、领域端口和本地存储适配器。
- 移除 Refine，接入 Ionic React 8.8 与四标签 Hash 路由。
- 金额从小数文本精确转换为分，拒绝静默舍入；初始化失败可重试。
- 网页生产缓存改为按构建内容版本化，全量缓存本地静态资源。

- 将 MVP 交付方向调整为 Android APK 优先，Web/PWA 作为辅助入口。
- 使用 Capacitor 8 复用现有 React 客户端。
- 将运行架构调整为完全本地优先：无账号、无业务服务器，只有模型调用联网。
- 账目从远程 API 改为 Android 加密 SQLite；浏览器使用 IndexedDB。

### Added

- 账本关键词过滤、回收站浏览/恢复、统一确认和反馈。
- 数据隐私状态页与未实现能力提示。
- 跨午夜日期更新、串行写入、稳定提交幂等键。
- 领域/应用层回归测试及手机/桌面生产浏览器测试套件。

- GitHub Actions 调试 APK 云端构建和 SHA-256 产物。
- 首个 Android 调试 APK 已通过云端原生编译。
- Android 构建、签名、分发与真机验收文档。
- Android 系统安全区适配。
- 本地账目 Repository、写操作审计和离线汇总测试。
- SQLCipher 配置和随机数据库口令安全存储。
- Android 自动云备份与设备迁移复制禁用脚本。
- 本地优先架构决策记录。
- 私人 GitHub Release 工作流，可将 APK 和 SHA-256 文件作为独立附件发布。

## 0.1.0 - 2026-09-17

### Added

- pnpm workspace、共享 TypeScript 配置和 CI。
- React、Refine Core 与 Vite 的响应式 PWA 客户端。
- NestJS API 和健康检查。
- 第一条记账纵向功能切片：新增、查询、汇总、软删除、恢复。
- 金额整数化、幂等键、用户隔离和审计服务。
- Supabase/PostgreSQL 迁移及 RLS 策略。
- AgentRuntime 和生活工具边界，尚未启用 DSH。
