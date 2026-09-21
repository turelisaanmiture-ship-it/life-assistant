# 生活小助手（Life Assistant）MVP 设计方案

> 状态：Draft v0.2（Android APK 优先）  
> 目标：先完成一个安全、可用、可扩展的生活记录与 Agent 管理闭环。

## 1. 产品定位

生活小助手是一个前后端分离的个人信息管理平台。用户既可以在可视化面板中手动记录，也可以通过与 Agent 对话，让 Agent 代为整理、查询和管理生活数据。

MVP 聚焦以下闭环：

> 用户手动记录或告诉 Agent 一件事 → 系统安全写入结构化数据 → 面板立即展示 → 所有修改可追踪、可确认、可撤销。

第一版不追求“万能生活平台”，先验证 Agent 是否能安全、准确地管理个人记录。

## 2. MVP 范围

### 2.1 核心模块

| 模块 | MVP 功能 |
| --- | --- |
| 随手记 | 生活、日记、工作、备忘；支持标签和日期 |
| 待办 | 新建、修改、完成、截止日期、优先级 |
| 记账 | 收入、支出、金额、分类、备注、日期 |
| 身体记录 | 首先支持体重，后续扩展睡眠、运动、饮食 |
| Agent 管家 | 对话、查询、归纳、建议、代为写入生活数据 |
| 审计与回收 | 操作日志、软删除、确认、撤销 |

目标、工作记录、日记等暂时统一归入“随手记”，通过记录类型和标签区分，避免 MVP 建立过多重复模块。

### 2.2 核心用户故事

- 用户可以手动记录一笔支出、一篇日记、一个待办或一次体重。
- 用户可以说“午饭花了 18 元”，Agent 自动创建餐饮支出记录。
- 用户可以说“下周一交房租”，Agent 创建带截止日期的待办。
- 用户可以说“今天体重 70.8 公斤”，Agent 写入体重并比较上次数据。
- 用户可以让 Agent 总结今天的记录、支出和未完成事项。
- 用户可以查看 Agent 做过什么，并撤销错误操作。
- 删除、批量修改或目标不明确时，Agent 必须先征求确认。

## 3. 技术架构

```mermaid
flowchart TD
    MOBILE["Android APK / Capacitor"] --> API["NestJS HTTPS API"]
    WEB["浏览器 / PWA 辅助入口"] --> API
    API --> DB["PostgreSQL / Supabase"]
    API --> AGENT["受限 AgentRuntime"]
    AGENT --> LLM["DeepSeek API"]
```

### 3.1 技术选型

| 位置 | 选型 | 说明 |
| --- | --- | --- |
| 共享客户端 | React + Refine Core + Vite | Android APK 和浏览器共用业务页面 |
| Android 外壳 | Capacitor 8 | 当前 MVP 主要交付方式 |
| 后端 | NestJS | 模块化 API、参数校验、权限和业务服务 |
| 登录与数据库 | Supabase Auth + PostgreSQL | 用户认证、关系数据、RLS、文件存储 |
| Agent Runtime | DeepSeek Harness（DSH） | 固定版本，放在可替换适配层后面 |
| 模型 | DeepSeek OpenAI 兼容接口 | API Key 只保存在后端 |
| 参数校验 | Zod | 校验 Agent 工具和 API 输入 |
| 项目组织 | pnpm workspace | 前端、后端和共享包统一管理 |

第一版暂不引入 LiteLLM、Mem0、Langfuse 和 BullMQ，但为这些能力预留接口。

## 3.2 跨平台与部署约束

本项目以 Android APK 为第一交付物，浏览器/PWA 保持可用，Windows 安装包延后。

### 开发模式

- Codex、Windows 或 CI 可以运行 NestJS 后端和测试数据库。
- 浏览器开发使用本机 API 和 Vite 代理。
- 调试 APK 由 GitHub Actions 云端构建。
- DeepSeek API Key 始终由后端保存，不能打包进 APK。

### APK 可用模式

- NestJS 和 PostgreSQL 部署到支持 HTTPS 的服务器。
- Android APK 和浏览器连接同一个服务器 API。
- Android 版本拒绝相对地址和非 HTTPS API。
- 本地数据库通过受控备份与迁移流程迁往服务器。
- 正式签名由用户持有的 Android Keystore 完成。

详细构建、签名和真机验收流程见 [MOBILE.md](MOBILE.md)。

### MVP 不实现的跨端能力

- 不实现多设备各自保存数据库后的自动冲突合并。
- 不承诺完全离线使用；只允许后续增加少量离线草稿。
- 正式数据始终以同一个后端数据库为唯一事实来源。

## 4. 系统模块

### 4.1 前端

负责：

- 登录与会话状态。
- 首页数据概览。
- 手动创建、修改、查询生活记录。
- Agent 聊天界面。
- 危险操作确认。
- 操作成功后的撤销入口。

前端不得保存 DeepSeek API Key、Supabase Service Role Key 或数据库密码。

### 4.2 NestJS 后端

采用模块化单体，MVP 不拆微服务。

建议模块：

```text
AuthModule
NotesModule
TasksModule
TransactionsModule
MeasurementsModule
DashboardModule
AgentModule
ToolModule
AuditModule
ConfirmationModule
```

后端是生活数据的唯一业务入口。前端和 Agent 都不能绕过业务服务直接修改数据库。

### 4.3 AgentRuntime 适配层

业务代码不直接依赖 DSH 内部实现，而是通过统一接口调用：

```ts
interface AgentRuntime {
  chat(input: ChatInput): Promise<AgentResponse>;
  runTool(call: LifeToolCall): Promise<ToolResult>;
}
```

这样可以固定 DSH 版本，并在未来替换成其他 Agent 框架而不重写业务层。

## 5. 页面设计

### 5.1 登录页

- 邮箱和密码登录。
- MVP 只服务一个主要用户，但数据结构保留多用户能力。

### 5.2 首页

- 今日支出。
- 待完成事项。
- 最近记录。
- 最近体重。
- 快速记录入口。
- “今日总结”按钮。
- Agent 聊天入口。

### 5.3 快速记录

统一表单选择记录类型：

- 随手记。
- 待办。
- 收支。
- 体重。

### 5.4 记录中心

- 全部、生活、日记、工作、备忘分类。
- 关键词、日期、标签筛选。
- 编辑、软删除和恢复。

### 5.5 待办事项

- 待完成和已完成。
- 截止时间、优先级。
- 修改、完成、软删除。

### 5.6 财务记录

- 收入与支出。
- 金额、分类、日期、备注。
- 本月收入、支出和结余。

### 5.7 Agent 管家

- 独立聊天页面。
- 全局可打开的侧边聊天框。
- 工具执行结果卡片。
- 危险操作确认卡片。
- 撤销最近操作。

## 6. 数据库设计

### 6.1 核心表

| 表 | 用途 |
| --- | --- |
| `profiles` | 用户资料、时区、货币单位和 Agent 使用偏好 |
| `notes` | 日记、生活、工作和备忘 |
| `tasks` | 待办与目标 |
| `transactions` | 收入与支出 |
| `measurements` | 体重等身体指标 |
| `chat_threads` | Agent 会话 |
| `chat_messages` | 聊天消息 |
| `agent_runs` | 每次 Agent 运行结果 |
| `tool_calls` | Agent 工具调用记录 |
| `audit_logs` | 所有增删改操作 |
| `confirmation_requests` | 等待用户确认的危险操作 |

### 6.2 通用字段

业务表统一包含：

```text
id
user_id
created_at
updated_at
deleted_at
created_by    // user 或 agent
```

即使 MVP 暂时只有一个用户，也保留 `user_id`，避免以后扩展多用户时重构。

### 6.3 数据原则

- 结构化生活记录以 PostgreSQL 为唯一事实来源。
- 删除默认为软删除。
- 任何数据只能属于一个明确用户。
- 数据库启用行级安全策略（RLS）。
- Agent 不获得数据库原始 SQL 能力。
- 聊天记录与工具调用分开保存。

## 7. Agent 工具

MVP 白名单工具：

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

每个工具必须具备：

- 明确的 Zod 参数结构。
- 用户身份和资源归属校验。
- 输入长度与数值范围限制。
- 幂等性处理。
- 审计日志。
- 统一错误返回。

### 7.1 可直接执行

- 新增单条记录。
- 新建待办。
- 记录收入或支出。
- 记录体重。
- 完成一项明确的待办。

执行完成后提供撤销入口。

### 7.2 必须确认

- 删除记录。
- 批量修改或批量删除。
- 一次操作影响多条数据。
- 用户表达不明确，可能匹配多条记录。
- Agent 无法确定用户真实意图。

## 8. Agent 权限边界

Agent 只允许使用经过审核的生活工具。

明确禁止：

- Shell 和代码执行。
- 文件系统访问。
- Git 或 GitHub 写权限。
- 修改项目源码或配置。
- 数据库原始 SQL。
- 浏览器自动控制。
- 任意网络请求。
- 子 Agent。
- 未审核 MCP 工具。
- 读取其他用户的数据。

DSH 必须使用自定义最小权限 Profile，不加载默认开发工具集。

## 9. 隐私与安全

- DeepSeek API Key 只保存在后端环境变量或密钥服务中。
- 前端只获得用户会话令牌。
- 发送给模型的数据必须按当前任务最小化提取。
- 不把完整数据库、完整用户档案或无关聊天历史发送给模型。
- 日志默认不记录 API Key 和完整敏感内容。
- Agent 工具执行必须写入 `tool_calls` 和 `audit_logs`。
- 修改操作记录修改前后内容，便于审计和撤销。
- 生产环境强制 HTTPS。
- GitHub 仓库保持 Private，但不能把“私有仓库”等同于“部署后页面私有”。

## 10. 简化知识层

MVP 不接完整向量知识库，先提供“关于我”页面：

- 基本情况。
- 饮食偏好。
- 健身目标。
- 工作状态。
- 当前生活目标。
- 不希望 Agent 执行的事情。

Agent 可以读取这些资料。修改长期资料时，应先生成修改提议并由用户确认。

后续再增加：

- pgvector。
- 自动摘要。
- 长期记忆。
- 语义搜索。
- Mem0 适配器。

## 11. 典型流程

### 11.1 记录消费

用户输入：

> 今天午饭花了 18 元，吃了海南粉。

Agent 生成结构化调用：

```json
{
  "tool": "record_transaction",
  "arguments": {
    "type": "expense",
    "amount": 18,
    "category": "餐饮",
    "note": "午饭，海南粉"
  }
}
```

后端校验、写入、记录审计日志，然后返回记录卡片和撤销按钮。

### 11.2 创建待办

用户输入：

> 下周一提醒我交房租。

Agent 根据用户时区解析日期，创建带截止日期的待办。MVP 先在待办面板显示，系统推送通知放到后续版本。

### 11.3 记录体重

用户输入：

> 今天体重 70.8 公斤，比上次怎么样？

Agent 先记录体重，再查询上一条体重记录，并计算差值。

### 11.4 今日总结

Agent 只读取当天相关数据并输出：

- 今天记录了什么。
- 支出情况。
- 已完成和未完成事项。
- 一至三条简短生活建议。

## 12. 仓库结构

```text
life-assistant/
├── apps/
│   ├── client/              # React、PWA 与 Capacitor 共享客户端
│   │   └── capacitor.config.ts
│   └── api/                 # NestJS 后端
├── packages/
│   ├── contracts/           # 前后端共享类型
│   ├── ui/                  # 共享界面组件
│   ├── api-client/          # 统一 API 客户端
│   ├── agent-runtime/       # DSH 隔离适配层
│   └── life-tools/          # Agent 白名单工具
├── supabase/
│   ├── migrations/
│   └── seed.sql
├── docs/
│   ├── MVP.md
│   ├── ARCHITECTURE.md
│   ├── SECURITY.md
│   └── MAINTENANCE.md
├── pnpm-workspace.yaml
└── README.md
```
## 13. MVP 开发顺序

### 阶段一：项目基础

- 初始化 pnpm workspace。
- 创建 React 共享客户端、Capacitor 配置和 NestJS 后端。
- 建立 GitHub Actions APK 构建。
- 建立共享类型包。
- 配置 Supabase 本地开发环境。

### 阶段二：手动记录闭环

- 登录。
- 四类业务表和 RLS。
- 手动增删改查。
- 首页数据概览。
- 软删除和恢复。

### 阶段三：Agent 记录闭环

- OpenAI 兼容的 DeepSeek 客户端。
- AgentRuntime 接口。
- DSH 最小权限配置。
- 生活工具。
- 聊天界面。

### 阶段四：安全与验收

- 危险操作确认。
- 审计日志。
- 撤销功能。
- 隐私数据最小化。
- 手机端适配。
- 端到端测试。

### 阶段五：Android 交付与服务器部署

- 由 GitHub Actions 生成 Android 调试 APK。
- 部署 NestJS 和 PostgreSQL 到服务器。
- 在 Android 真机完成登录、记录、删除和撤销测试。
- 配置正式签名和受控分发。
- 执行备份恢复演练并迁移本地数据。
- 客户端只通过环境配置切换 `API_BASE_URL`。
## 14. MVP 暂不实现

- 银行账单自动导入。
- 高级预算和复式记账。
- 完整健身动作库。
- 营养与热量计算。
- 多 Agent 协作。
- 自动联网搜索。
- MCP 市场。
- 语音输入。
- 主动推送通知。
- 多模型路由。
- 完整向量知识库。
- Agent 主动修改用户数据。

## 15. 验收标准

MVP 完成必须满足：

- [ ] 用户可以在 Android App 中登录使用。
- [ ] GitHub Actions 可以从干净检出生成可安装调试 APK。
- [ ] 浏览器/PWA 保持可用，作为辅助入口。
- [ ] 本地后端与未来服务器后端使用同一套 API 合约。
- [ ] 客户端可以通过 `API_BASE_URL` 切换后端地址。
- [ ] 四类数据均可手动新增、查询、修改和软删除。
- [ ] 首页能够展示今日支出、待办、最近记录和最近体重。
- [ ] Agent 能根据自然语言新增和查询四类数据。
- [ ] Agent 修改的数据会立即出现在可视化面板。
- [ ] 删除、批量操作和不明确操作需要确认。
- [ ] 所有 Agent 工具调用具有审计日志。
- [ ] 错误操作可以撤销或从回收站恢复。
- [ ] DeepSeek API Key 不出现在前端代码、网络响应或普通日志中。
- [ ] Agent 无法接触源码、Shell、GitHub 和数据库原始 SQL。
- [ ] 不向模型发送与当前任务无关的隐私数据。

## 16. MVP 成功定义

当以下主线完整跑通，即可认为 MVP 成立：

> 登录 → 手动记录 → 首页展示 → Agent 代为记录 → 数据即时更新 → 审计与撤销。

这时产品已经是一个可使用的生活信息管理工具，而不只是一个聊天界面演示。
