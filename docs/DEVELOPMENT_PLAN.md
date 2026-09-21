# 生活小助手完整开发方案

> 文档版本：v0.2（Android APK 优先）  
> 更新日期：2026-09-21  
> 项目仓库：`shidifu/life-assistant`  
> 目标平台：Android APK；浏览器/PWA 为辅助入口；Windows 安装包延后  
> 协作方式：用户通过手机 ChatGPT App 指挥，代码、测试、构建和发布记录保存在 GitHub。

### 方向变更

2026-09-21 起，MVP 从“Windows 本地运行、PWA 优先、后期封装手机”调整为“Android APK 优先、GitHub 云端构建”。现有 React、NestJS、Supabase、Agent 权限和数据安全设计继续保留。

移动端方向的权威说明见 [MOBILE.md](MOBILE.md)。

## 1. 方案目标

生活小助手是一个前后端分离、以私人数据安全为核心的生活信息管理平台。用户既可以手动记录，也可以让受限 Agent 代为整理、查询和修改生活数据。

完整开发目标：

- 先交付可安装的 Android APK，并保持浏览器/PWA 兼容。
- 支持随手记、日记、工作记录、待办、目标、收支、体重、运动和饮食等生活数据。
- 使用 OpenAI 兼容接口接入 DeepSeek 等模型供应商。
- Agent 只能调用经过审核的生活工具，不具备开发、Shell、GitHub或原始 SQL 权限。
- 所有重要操作可审计、可确认、可撤销、可备份。
- 开发期后端可以本地运行；可用 APK 必须连接可公开访问的 HTTPS 后端。
- 用户可以只使用手机 ChatGPT App 指挥开发、查看 CI 结果并测试预览版本。

## 2. 核心产品闭环

> 用户手动输入或告诉 Agent 一件事 → 后端验证权限与参数 → 写入结构化数据 → 面板立即展示 → 操作可追踪、可撤销。

MVP 是否成立不以页面数量判断，而以这条闭环是否安全、稳定、可重复完成判断。

## 3. 当前开发状态

### 已完成

- [x] 私人 GitHub 仓库和维护文档。
- [x] pnpm Monorepo 与共享 TypeScript 配置。
- [x] React、Refine Core、Vite 响应式 PWA 客户端。
- [x] Capacitor 8 Android 配置与移动端 HTTPS API 校验。
- [x] GitHub Actions 调试 APK 构建工作流。
- [x] 首个调试 APK 已由 GitHub Actions 成功编译并上传。
- [x] NestJS 模块化 API。
- [x] 第一条记账纵向切片。
- [x] 新增、查询、日期汇总、修改、软删除和恢复接口。
- [x] 金额按整数“分”保存。
- [x] 幂等键，避免重复创建。
- [x] 开发用户隔离和内存审计服务。
- [x] PostgreSQL/Supabase 记账迁移及 RLS 策略。
- [x] AgentRuntime 与白名单生活工具边界。
- [x] 单元测试、HTTP 端到端测试、生产构建和 GitHub Actions CI。

### 当前限制

- [ ] 运行时仍使用内存仓库，API 重启后数据会清空。
- [ ] 开发身份使用 `x-user-id`，不能公开部署。
- [ ] 尚未接入 Supabase 真实登录和持久化仓库。
- [ ] 尚未接入 DeepSeek 与 DSH。
- [ ] 尚未部署手机可访问的 HTTPS 测试后端。
- [ ] 云端 APK 已生成，Android 真机安装与体验验收尚待完成。
- [ ] 尚未配置 Android 正式签名；Windows 安装包不属于当前 MVP。

## 4. 总体架构

```mermaid
flowchart TD
    USER["Android 用户"] --> APP["Capacitor APK"]
    APP --> CLIENT["React 共享客户端"]
    CLIENT --> API["NestJS /api/v1"]
    API --> AUTH["Supabase Auth"]
    API --> DB["PostgreSQL + RLS"]
    API --> RUNTIME["AgentRuntime"]
    RUNTIME --> DSH["受限 DSH"]
    DSH --> MODEL["DeepSeek / OpenAI兼容模型"]
    DSH --> TOOLS["白名单生活工具"]
    TOOLS --> API
```

架构约束：

- 客户端只通过稳定 API 合约访问后端。
- PostgreSQL 是结构化生活数据的唯一事实来源。
- Agent 不直接连接数据库，只能调用生活工具。
- DSH 隔离在 `AgentRuntime` 后面，可以固定版本或替换。
- Android APK 和 Web/PWA 共用 React 客户端，不复制业务页面。
- Windows Tauri 和 iOS 封装延后，不阻塞 Android MVP。
- 后端采用模块化单体，MVP 不拆微服务。

## 5. 成熟框架与自研模块

| 能力 | 采用项目 | 使用方式 |
| --- | --- | --- |
| Web 基础 | React + Vite | 直接使用 |
| 数据密集型前端 | Refine Core | 直接使用其资源与数据抽象 |
| UI | shadcn/ui 思路与可复制组件 | 按需引入，不绑定封闭组件库 |
| 后端 | NestJS | 直接作为模块化 API 框架 |
| 数据库与登录 | Supabase + PostgreSQL | 直接使用 Auth、Postgres、RLS、Storage |
| 参数校验 | Zod | 前后端共享 Schema |
| Agent | DeepSeek Harness | 通过自有 AgentRuntime 适配，不直接暴露默认工具 |
| 模型 | DeepSeek OpenAI 兼容 API | 通过 ModelProvider 接口调用 |
| Android | Capacitor 8 | 当前 MVP 的主要交付方式 |
| Web/PWA | Vite | 开发、管理和应急入口 |
| Windows | Tauri | 移动端 MVP 稳定后再评估 |
| 测试 | Vitest | 单元、集成和 Agent 回归 |
| CI | GitHub Actions | 自动安装、检查、测试和构建 |

必须自研：

- 生活业务数据模型。
- Agent 白名单工具与风险分级。
- 确认、软删除、撤销和审计流程。
- 首页、快速记录和生活模块界面。
- 用户数据最小化与模型上下文选择。
- 统一 API 合约和跨平台交互。

## 6. 仓库结构

```text
life-assistant/
├── apps/
│   ├── client/              # React、PWA与Capacitor共享客户端
│   │   └── capacitor.config.ts
│   └── api/                 # NestJS模块化后端
├── packages/
│   ├── contracts/           # 前后端共享Zod合约
│   ├── api-client/          # 后续统一API客户端
│   ├── ui/                  # 后续共享UI组件
│   ├── agent-runtime/       # 可替换Agent接口
│   └── life-tools/          # Agent白名单工具
├── supabase/
│   └── migrations/          # 不可变的数据库迁移
├── docs/                    # 设计、安全、维护和决策
└── .github/                 # CI与依赖维护
```

## 7. 通过手机指挥开发的工作流

手机不承担编译工作，只作为开发控制台。完整流程：

1. 用户在 ChatGPT App 中描述一个小而明确的功能。
2. 开发 Agent 读取 GitHub 仓库、MVP、架构和安全文档。
3. 为非文档性功能创建短期分支，例如 `feat/supabase-auth`。
4. 实现代码并运行类型检查、测试和生产构建。
5. 推送分支并创建 Pull Request。
6. GitHub Actions 再次验证。
7. 自动生成 Android APK 和校验文件。
8. 用户用手机下载、安装并反馈。
9. 修复后重新测试，用户确认再合并。

推荐需求格式：

```text
目标：要解决什么问题
用户操作：希望如何使用
完成标准：看到什么算完成
限制：不能做什么
提交方式：只开PR / 可以合并
```

如果用户没有指定，默认规则：

- 小文档修改可以直接提交 `main`。
- 功能、依赖升级、数据库迁移使用分支和 Pull Request。
- 未经明确授权不部署生产、不购买服务、不永久删除数据。
- 每轮完成内容必须提交 GitHub，不能只留在临时开发环境。

## 8. 分支与提交规范

| 类型 | 示例 |
| --- | --- |
| 功能 | `feat/supabase-auth` |
| 修复 | `fix/transaction-timezone` |
| 重构 | `refactor/agent-runtime` |
| 文档 | `docs/deployment-guide` |
| 安全 | `security/jwt-validation` |

提交信息：

```text
feat: add Supabase authentication
fix: prevent duplicate agent writes
test: cover transaction restore flow
docs: update mobile development plan
```

`main` 必须保持可构建。数据库迁移、业务代码、测试和文档应在同一个 Pull Request 中同步提交。

## 9. 开发环境

### Development

- Windows本地、Codex开发环境或CI。
- 可以使用内存仓库与 `AUTH_MODE=dev`。
- 不允许连接生产数据库。
- Android 真机测试使用独立 HTTPS Preview API，不连接明文局域网服务。

### Preview

- 每个 Pull Request 生成临时预览。
- 使用独立Supabase测试项目或独立Schema。
- 使用测试模型Key和消费限额。
- 只放测试数据。

### Production

- HTTPS。
- Supabase JWT和RLS。
- 独立数据库、密钥和备份。
- 禁止 `AUTH_MODE=dev`。
- 禁止客户端包含高权限密钥。

## 10. 阶段一：持久化与真实登录

这是当前下一开发阶段。

### 工作项

- [ ] 创建Supabase开发项目。
- [ ] 执行现有数据库迁移。
- [ ] 前端接入邮箱密码登录与退出。
- [ ] NestJS实现Supabase JWT Guard。
- [ ] 删除生产环境中的 `x-user-id`信任路径。
- [ ] 实现 `SupabaseTransactionsRepository`。
- [ ] 将审计日志写入数据库。
- [ ] 增加RLS集成测试。
- [ ] 增加会话过期和无权限测试。
- [ ] 更新环境变量与本地运行说明。

### 验收标准

- 登录用户只能读取和修改自己的账目。
- API重启后数据仍存在。
- 无效、过期或其他用户Token被拒绝。
- 前端和构建产物不存在Service Role Key。
- 创建、修改、软删除和恢复均产生审计日志。
- 本地测试与GitHub CI全部通过。

## 11. 阶段二：手动记录模块

按纵向切片逐个完成，不同时铺开所有模块。

### 11.1 随手记

- 类型：生活、日记、工作、备忘。
- 标题、正文、标签、发生时间。
- 搜索、筛选、软删除和恢复。

### 11.2 待办与目标

- 标题、说明、状态、优先级、截止时间。
- 完成、重新打开、软删除。
- 目标第一版可作为长期待办类型。

### 11.3 身体指标

- 首先支持体重。
- 使用通用 `measurements` 表预留睡眠、步数等指标。
- 显示最近值与变化趋势。

### 11.4 首页

- 今日支出和收入。
- 待完成事项。
- 最近记录。
- 最近体重。
- 快速记录入口。

每个模块的完成标准：数据库迁移、RLS、共享合约、Nest模块、前端页面、审计、软删除、测试和文档全部完成。

## 12. 阶段三：模型客户端与Agent

### 12.1 ModelProvider

定义自有接口，不让业务代码直接依赖DeepSeek：

```ts
interface ModelProvider {
  chat(request: ModelRequest): Promise<ModelResponse>;
}
```

支持配置：

- `baseURL`。
- `apiKey`。
- `model`。
- 超时。
- 最大重试次数。
- 最大输出Token。

API Key只保存在后端。

### 12.2 AgentRuntime

- 固定DSH版本或Commit。
- 使用自定义最小权限Profile。
- 禁用Shell、文件系统、Git、浏览器、子Agent和任意网络请求。
- 业务层只依赖自有 `AgentRuntime`。
- DSH升级单独进行并运行回归测试。

### 12.3 MVP白名单工具

```text
get_dashboard_summary
search_notes
create_note
update_note
create_task
update_task
complete_task
record_transaction
update_transaction
record_weight
get_recent_records
propose_delete_record
confirm_delete_record
```

### 12.4 风险分级

| 级别 | 操作 | 规则 |
| --- | --- | --- |
| 读取 | 查询、汇总 | 可直接执行，最小化返回字段 |
| 低风险写入 | 新增单条记录 | 执行后展示结果与撤销 |
| 中风险修改 | 修改明确单条记录 | 展示修改结果，保留审计 |
| 高风险 | 删除、批量修改、长期记忆 | 必须二次确认 |
| 禁止 | 开发、Shell、GitHub、SQL | 永不提供工具 |

### Agent验收标准

- “午饭18元”能够创建且只创建一条支出。
- 重试不会重复写入。
- 不明确目标时不会猜测修改。
- 删除和批量操作必须确认。
- Agent无法访问未注册工具。
- 每次工具调用拥有用户、参数、结果和追踪记录。

## 13. 阶段四：知识与长期记忆

MVP早期不引入复杂向量系统。顺序：

1. 建立用户可编辑的“关于我”。
2. 保存经过用户确认的偏好、目标和限制。
3. 为日记和记录生成可重建摘要。
4. 加入pgvector语义检索。
5. 需求证明后再评估Mem0。

原则：

- 原始结构化数据仍在业务表。
- 摘要、Embedding和向量索引都是派生数据。
- 长期记忆修改必须可查看、可编辑、可删除。
- 不把完整用户数据库发送给模型。

## 14. 阶段五：提醒与定时任务

- 待办截止日期。
- 应用内提醒。
- 定时任务持久化。
- 失败重试与幂等性。
- 后续接入系统通知。
- 每日总结必须由用户主动开启。

初期可以使用数据库计划任务；需要复杂队列后再引入BullMQ，避免过早增加Redis等依赖。

## 15. 阶段六：跨平台交付

### Android APK 优先

- 使用 Capacitor 封装共享 React 客户端。
- GitHub Actions 在 Linux Runner 生成内部测试 APK。
- APK 的 API 地址必须是完整 HTTPS 地址。
- 稳定后配置用户持有的正式签名密钥。
- iOS需要macOS构建与Apple签名，不属于当前MVP。

### Web/PWA 辅助

- Windows和手机浏览器共用。
- 支持添加到桌面。
- 更新无需重新安装。
- 不缓存敏感API响应。

### Windows（延后）

- 使用Tauri封装共享客户端。
- GitHub Actions Windows Runner构建安装包。
- 本地安全存储会话信息。
- 后端地址通过配置切换。

第一版不做多设备离线数据库合并；正式数据始终写入同一个后端。

## 16. 阶段七：部署

### 本地开发

```text
Windows 11
├── PWA客户端
├── NestJS API
└── PostgreSQL/Supabase本地环境
```

本地模式只用于开发和浏览器验证。正式安装到手机的 APK 不依赖 Windows 常开，必须连接 HTTPS 测试或正式后端。

### 预览环境

- 前端预览网址。
- 测试后端。
- 测试数据库。
- 自动随Pull Request更新。
- 用户可用手机直接验收。

### 正式环境

```text
Windows / 手机 / 浏览器
           ↓ HTTPS
       NestJS API
           ↓
Supabase Auth + PostgreSQL
           ↓
   加密备份与监控
```

正式部署前必须完成：真实认证、RLS测试、HTTPS、日志脱敏、备份恢复、限流、CORS白名单和密钥管理。

## 17. API规划

统一前缀：`/api/v1`。

| 模块 | 主要端点 |
| --- | --- |
| 健康 | `GET /health` |
| 账目 | `GET/POST /transactions` |
| 账目 | `PATCH/DELETE /transactions/:id` |
| 恢复 | `POST /transactions/:id/restore` |
| 汇总 | `GET /transactions/summary` |
| 随手记 | `GET/POST /notes` |
| 待办 | `GET/POST /tasks` |
| 完成待办 | `POST /tasks/:id/complete` |
| 身体指标 | `GET/POST /measurements` |
| 首页 | `GET /dashboard` |
| Agent | `POST /agent/chat` |
| 确认 | `POST /confirmations/:id/confirm` |
| 审计 | `GET /audit-logs` |

所有请求和响应Schema放入 `packages/contracts`，客户端通过统一API Client访问。

## 18. 数据库规划

| 表 | 作用 |
| --- | --- |
| `profiles` | 用户资料、时区、货币和偏好 |
| `notes` | 日记、生活、工作和备忘 |
| `tasks` | 待办与目标 |
| `transactions` | 收入与支出 |
| `measurements` | 体重等身体指标 |
| `chat_threads` | Agent会话 |
| `chat_messages` | 聊天消息 |
| `agent_runs` | Agent运行 |
| `tool_calls` | 工具调用 |
| `audit_logs` | 业务审计 |
| `confirmation_requests` | 危险操作确认 |

通用要求：

- `user_id`。
- `created_at`、`updated_at`。
- `deleted_at`软删除。
- `created_by`区分用户和Agent。
- 必要的幂等键。
- 用户范围索引。
- RLS。

## 19. 前端页面规划

| 页面 | MVP内容 |
| --- | --- |
| 登录 | 登录、退出、会话过期处理 |
| 首页 | 汇总卡片、快速记录、最近内容 |
| 记录中心 | 类型、标签、时间和关键词筛选 |
| 待办 | 状态、优先级、截止时间 |
| 财务 | 收支列表与基础汇总 |
| 身体 | 体重记录和趋势 |
| Agent | 聊天、工具结果、确认和撤销 |
| 关于我 | 长期资料和Agent限制 |
| 设置 | 模型状态、数据导出、隐私说明 |

界面要求：

- 优先适配竖屏手机。
- Windows宽屏使用双栏或多栏。
- 重要按钮可触摸区域不小于44px。
- 加载、空状态、错误、离线和权限失败均有明确反馈。
- 不用颜色作为唯一状态提示。

## 20. 测试方案

| 层级 | 内容 |
| --- | --- |
| Schema测试 | Zod校验、金额、日期和枚举 |
| 单元测试 | 领域规则、幂等、权限、汇总 |
| Repository测试 | PostgreSQL读写、用户隔离和软删除 |
| API集成测试 | JWT、RLS、错误响应和审计 |
| Agent回归 | 自然语言到正确工具，禁止越权 |
| E2E | 登录→记录→首页→删除→恢复 |
| 平台测试 | Android APK、浏览器/PWA；Windows Tauri 延后 |

每次合并至少运行：

```text
pnpm typecheck
pnpm test
pnpm build
```

修复重要Bug时必须先增加能够复现该Bug的测试。

## 21. CI/CD方案

### 当前CI

- 安装锁定依赖。
- 类型检查。
- 单元和端到端测试。
- 生产构建。
- 生成 Android 调试 APK、SHA-256，并上传私人构建产物。

### 后续增加

- 数据库迁移检查。
- 依赖漏洞扫描。
- Secret扫描。
- 前端预览部署。
- 测试后端部署。
- Windows Tauri构建。
- 发布版本和Changelog。

CI只使用测试密钥，不能连接生产数据库。

## 22. 安全与隐私

- API Key和Service Role Key只保存在后端或平台Secrets。
- 客户端不包含高权限密钥。
- 模型请求只发送当前任务所需信息。
- 日记、健康和财务数据默认不写入普通调试日志。
- 正式环境强制HTTPS。
- Agent工具必须验证身份、资源归属和参数。
- 删除默认软删除。
- 批量、高风险和长期资料修改必须确认。
- Agent越权时禁用工具，不能只修改提示词。
- 第三方模型会接收选中的上下文，界面应向用户明确说明。

详细规则见 [SECURITY.md](SECURITY.md)。

## 23. 备份与迁移

### 本地阶段

- 重要迁移前备份。
- 备份不进入Git。
- 至少验证一次恢复。

### 服务器阶段

- 每日加密备份。
- 保留7个每日备份和4个每周备份。
- 每月恢复演练。
- 备份存储与生产服务器分离。

从本地开发数据库迁移服务器时：

1. 停止写入。
2. 创建并校验备份。
3. 在服务器执行同版本迁移。
4. 恢复数据。
5. 校验数量、用户归属和关键汇总。
6. 切换 `API_BASE_URL`。
7. 保留旧环境作为短期回滚。

## 24. 版本与发布

- MVP使用 `0.x.y`。
- 新功能增加MINOR。
- 修复增加PATCH。
- 不兼容数据或API变化增加MAJOR。
- 每次发布更新 `CHANGELOG.md`。
- 正式版本创建Git Tag。
- 后端先保持兼容，再发布客户端，避免旧手机App立即失效。

发布顺序：测试→备份→后端→迁移→客户端→冒烟测试→观察→Tag。

## 25. 主要风险

| 风险 | 影响 | 控制方式 |
| --- | --- | --- |
| DSH仍在快速变化 | Agent层破坏性升级 | 固定版本、适配层、回归测试 |
| Agent重复写入 | 重复账目和任务 | 幂等键、审计和重试策略 |
| Agent误删数据 | 私人数据损失 | 软删除、确认、恢复 |
| 多客户端数据冲突 | 数据不一致 | 单一后端，不做多主离线数据库 |
| 密钥进入客户端 | 账户或费用风险 | 后端代理、Secrets扫描 |
| 第三方模型接触隐私 | 隐私风险 | 最小化上下文、明确提示、可选模型 |
| 依赖项目停止维护 | 长期维护困难 | 接口隔离、数据自有、可替换组件 |
| 服务器故障 | 无法访问或丢失数据 | 备份、恢复演练、回滚 |

## 26. 功能完成定义

一项功能只有满足以下条件才算完成：

- [ ] 用户场景完整可用。
- [ ] 前后端共享Schema。
- [ ] 权限和用户归属正确。
- [ ] 输入、错误和边界情况经过处理。
- [ ] 写操作有审计。
- [ ] 删除可恢复。
- [ ] 自动测试覆盖主要与失败路径。
- [ ] Android 真机和浏览器界面可用。
- [ ] 数据库迁移可重复执行。
- [ ] CI通过。
- [ ] 相关文档已更新。
- [ ] 未引入客户端密钥或新的Agent越权能力。

## 27. MVP完成标准

MVP完成时必须能够：

1. 用户在 Android App 登录。
2. 手动记录随手记、待办、账目和体重。
3. 首页正确展示汇总。
4. Agent通过自然语言新增和查询四类数据。
5. Agent修改立即反映到面板。
6. 删除和批量操作需要确认。
7. 所有工具调用可审计。
8. 错误操作可以撤销或恢复。
9. 数据持久化并且用户隔离。
10. 用户可以安装受控分发的 APK，并通过 HTTPS 使用。

## 28. 当前下一迭代

建议下一分支：`feat/supabase-auth-persistence`。

按以下顺序实施：

1. 建立Supabase开发环境并执行迁移。
2. 前端Supabase登录。
3. 后端JWT Guard。
4. PostgreSQL持久化记账Repository。
5. 数据库审计日志。
6. RLS与HTTP集成测试。
7. Android登录与记账端到端测试。
8. 由GitHub Actions生成APK，并在真机验收。

完成这一迭代后，项目将从“可运行原型”进入“数据不会因重启丢失、具备真实身份边界的可用基础”。

## 29. 需要用户参与的决策点

以下事项到达对应阶段时再确认，不提前增加成本：

- 创建或连接Supabase项目。
- 选择预览和正式服务器。
- 绑定域名。
- DeepSeek或其他模型供应商密钥。
- Android正式签名。
- 是否发布iOS。
- 是否允许Agent保存长期记忆。
- 是否开启每日主动总结或通知。

其他技术细节在既定安全与架构边界内由开发流程自行完成。

## 30. 项目连续性

用户更换手机、关闭当前聊天或以后继续开发时，只需说明：

> 继续开发 `shidifu/life-assistant`，先读取README和docs，再对照开发方案继续下一迭代。

GitHub代码、迁移、测试和文档是项目状态的权威来源；聊天记录不是唯一依据。
