# Changelog

本项目遵循语义化版本。当前处于 MVP 开发阶段。

## Unreleased

### Changed

- 将 MVP 交付方向调整为 Android APK 优先，Web/PWA 作为辅助入口。
- 使用 Capacitor 8 复用现有 React 客户端。
- Android 版本强制使用完整 HTTPS API 地址。

### Added

- GitHub Actions 调试 APK 云端构建和 SHA-256 产物。
- 首个 Android 调试 APK 已通过云端原生编译。
- Android 构建、签名、分发与真机验收文档。
- Android 系统安全区适配。

## 0.1.0 - 2026-09-17

### Added

- pnpm workspace、共享 TypeScript 配置和 CI。
- React、Refine Core 与 Vite 的响应式 PWA 客户端。
- NestJS API 和健康检查。
- 第一条记账纵向功能切片：新增、查询、汇总、软删除、恢复。
- 金额整数化、幂等键、用户隔离和审计服务。
- Supabase/PostgreSQL 迁移及 RLS 策略。
- AgentRuntime 和生活工具边界，尚未启用 DSH。
