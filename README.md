# 生活小助手（Life Assistant）

面向 Windows 11、手机和浏览器的个人生活信息管理平台。当前正在开发 MVP，第一条“记一笔支出”纵向功能切片已经建立。

## 当前能力

- 响应式 React/PWA 客户端，可在 Windows 和手机浏览器运行。
- NestJS 模块化 API。
- 新增、查询、汇总、软删除和恢复收支记录。
- 金额以整数“分”保存，避免浮点误差。
- 创建接口支持幂等键，避免重复写入。
- 用户数据隔离和写操作审计基础。
- Supabase/PostgreSQL 表结构与 RLS 策略。
- AgentRuntime 与生活工具接口；DSH 尚未启用。

> 当前 API 默认使用内存仓库和开发身份，只适合本地开发。公开部署前必须完成 Supabase JWT 与持久化仓库。

## 技术栈

- React 19、Refine Core、Vite 8。
- NestJS 12。
- TypeScript 7、Zod 4、Vitest 5。
- Supabase Auth、PostgreSQL、RLS（迁移已准备）。
- pnpm workspace。

## 本地运行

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

手机与 Windows 位于同一局域网时，可使用电脑局域网 IP 访问客户端。开发模式不得暴露到公共互联网。

## 常用命令

```bash
pnpm dev
pnpm typecheck
pnpm test
pnpm build
pnpm check
```

## 仓库结构

```text
apps/client/              React 共享客户端和 PWA
apps/api/                 NestJS API
packages/contracts/       前后端共享 Zod 合约
packages/agent-runtime/   可替换 Agent Runtime 接口
packages/life-tools/      Agent 白名单生活工具
supabase/migrations/      版本化数据库迁移
docs/                     设计、安全和维护文档
```

## 下一开发切片

1. 接入 Supabase JWT 登录。
2. 用真实 PostgreSQL 仓库替换内存仓库。
3. 完成端到端登录与记账测试。
4. 在安全工具层稳定后接入受限 DSH。

## 文档

- [完整开发方案](docs/DEVELOPMENT_PLAN.md)：阶段目标、手机协作流程、测试、部署与发布总计划。
- [MVP 设计方案](docs/MVP.md)
- [架构说明](docs/ARCHITECTURE.md)
- [安全规范](docs/SECURITY.md)
- [维护手册](docs/MAINTENANCE.md)

## 安全原则

- 客户端不保存 DeepSeek 或数据库高权限密钥。
- Agent 不接触 Shell、文件系统、GitHub 或原始 SQL。
- 删除默认是软删除。
- 正式数据以 PostgreSQL 为唯一事实来源。
- 公开部署必须使用 HTTPS 和真实身份验证。
