# 生活小助手 MVP 设计方案

> 状态：Draft v0.3（Android、本地优先）  
> 目标：先完成无需账号和服务器、能够离线安全保存数据的生活记录与 Agent 管理闭环。

## 1. 产品定位

生活小助手是单用户、本地优先的个人信息管理 App。用户可以在可视化面板手动记录，也可以主动连接 LLM，让受限 Agent 代为整理、查询和修改本机数据。

核心闭环：

> 用户手动输入或告诉 Agent 一件事 → 本地校验参数与权限 → 写入加密 SQLite → 面板立即展示 → 操作可追踪、可撤销。

## 2. 隐私与联网原则

- 不注册、不登录，不依赖 Supabase 或业务服务器。
- 除模型调用外，App 所有功能离线可用。
- 所有生活记录、Agent 日志和配置默认留在设备上。
- 只有用户主动调用模型时才联网，并只发送完成当前任务所需的最少数据。
- 第三方模型服务商会收到本次请求内容，发送前必须向用户明确说明。
- 模型 API Key 由用户输入并保存到 Android 安全存储，不进入源码和 APK 固定资源。

## 3. MVP 模块

| 模块 | MVP 功能 | 状态 |
| --- | --- | --- |
| 记账 | 收入、支出、分类、备注、日期、今日汇总 | 已完成本地实现 |
| 审计与回收 | 软删除、撤销、永久清理、保留期限、本地操作日志 | 已完成本地实现 |
| 随手记 | 生活、日记、工作、备忘、标签 | 已完成本地实现并通过真机验收 |
| 待办 | 普通待办、长期目标、完成、截止日期、优先级 | 已完成并通过真机验收 |
| 身体记录 | 体重及变化 | 已完成本地实现，待真机验收 |
| 本地备份 | 加密导出、自动检索、导入、恢复验证 | v1–v3 已通过真机验收，v4 待回归 |
| 模型设置 | Base URL、API Key、模型名和连通测试 | 待开发 |
| Agent 管家 | 对话、查询、归纳、建议、本地工具调用 | 待开发 |

## 4. 技术架构

```mermaid
flowchart TD
    APK["Capacitor Android APK"] --> UI["React 界面"]
    UI --> REPO["本地 Repository"]
    REPO --> SQLITE["SQLCipher SQLite"]
    UI --> AGENT["受限 AgentRuntime"]
    AGENT --> LLM["OpenAI 兼容 API"]
```

| 位置 | 选型 | 说明 |
| --- | --- | --- |
| 共享客户端 | React + Ionic + Vite | Android 与浏览器共用页面 |
| Android 外壳 | Capacitor 8 | 当前主要交付方式 |
| Android 数据库 | `@capacitor-community/sqlite` + SQLCipher | 本地加密、事务和导入导出 |
| 浏览器数据 | IndexedDB | 开发与应急入口，不与手机同步 |
| 参数校验 | Zod | 表单、领域对象和 Agent 工具统一校验 |
| 模型 | OpenAI 兼容接口 | 用户主动配置，按需联网 |
| 测试 | Vitest + Android CI | 单元、构建和后续真机回归 |

## 5. 数据原则

- SQLite 是 Android 正式数据的唯一事实来源。
- 金额使用整数“分”。
- 所有业务表包含创建时间、更新时间、软删除时间和创建者。
- Agent 与用户写入使用同一应用服务和 Repository。
- 非破坏性写操作追加审计日志；用户确认永久删除时同步清除目标记录的审计快照。
- 数据库迁移必须版本化，已经发布的迁移不得修改。
- 正式使用前必须完成加密备份与恢复。

## 6. Agent 工具边界

计划中的本地白名单工具：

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

每个工具必须具备 Zod 参数校验、明确目标、幂等键、审计日志和统一错误返回。

必须确认的操作：删除、批量修改、长期记忆变更、目标不明确或影响多条数据的操作。

永不提供给 Agent：Shell、代码执行、任意文件系统、Git/GitHub、原始 SQL、浏览器控制、任意网络请求和子 Agent。

## 7. MVP 完成标准

- 新安装 APK 无账号即可开始记录。
- 飞行模式下可以新增、查看、汇总、软删除、恢复和确认后永久清理数据。
- App 重启后数据仍存在。
- 数据库在 Android 上加密，系统云备份默认关闭。
- 用户能创建加密备份并在另一安装中恢复。
- LLM 只在用户主动操作时联网。
- App 明确展示将发送给模型的数据范围。
- Agent 只能调用注册的本地生活工具。
- APK、源码和日志中不存在模型 API Key。
