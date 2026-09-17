# 生活小助手（Life Assistant）

一个面向 Windows 11、手机和浏览器的个人生活信息管理平台。用户可以手动记录生活数据，也可以通过受限 Agent 安全地查询、整理和管理记录。

> 当前状态：MVP 设计阶段。项目尚未进入正式生产使用。

## 核心目标

- 统一管理随手记、日记、工作记录、待办、收支和身体数据。
- 使用一套 React 客户端服务 Windows、手机和浏览器。
- Agent 只能调用白名单生活工具，不具备开发、Shell、GitHub 或原始 SQL 权限。
- 私人数据可审计、可撤销、可备份，并支持未来迁移到服务器。

## 目标平台

| 平台 | MVP | 后续形态 |
| --- | --- | --- |
| Windows 11 | 可安装 PWA | Tauri 安装程序 |
| 手机 | PWA | Capacitor App |
| 浏览器 | 响应式 Web | 持续保留 |
| 后端 | Windows 本地运行 | HTTPS 服务器 |

## 文档

- [MVP 设计方案](docs/MVP.md)：功能范围、页面、数据表、Agent 工具和验收标准。
- [架构说明](docs/ARCHITECTURE.md)：系统边界、依赖方向、运行模式和扩展原则。
- [安全规范](docs/SECURITY.md)：隐私、密钥、Agent 权限和危险操作规则。
- [维护手册](docs/MAINTENANCE.md)：升级、测试、备份、发布和文档维护规则。

## 技术方向

- React、Refine Core、shadcn/ui、PWA。
- NestJS 模块化后端。
- Supabase Auth、PostgreSQL 和 RLS。
- DeepSeek OpenAI 兼容接口。
- 受限的 DeepSeek Harness AgentRuntime。

## 项目原则

1. PostgreSQL 是结构化生活数据的唯一事实来源。
2. 前端不保存模型密钥或数据库高权限密钥。
3. Agent 不直接操作数据库，只能调用经过校验的生活工具。
4. 删除默认使用软删除，危险操作必须确认。
5. 客户端通过稳定 API 合约连接本地或服务器后端。
6. 优先完成可验证的 MVP，再逐步增加记忆、推送和高级模块。

## 开发状态

项目当前只有设计文档。初始化代码、运行命令和开发环境说明将在工程骨架建立后补充。
