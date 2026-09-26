# 架构说明

> 本文描述长期稳定的系统边界。具体范围以 [MVP.md](MVP.md) 为准。

## 1. 架构目标

- Android APK 无账号、无服务器也能完整管理生活记录。
- 默认不联网；只有用户主动调用 LLM 时访问所配置的模型服务商。
- Android 使用加密 SQLite 作为唯一事实来源。
- Agent 只能通过本地白名单工具访问生活数据，不能直接执行 SQL。
- 模型、Agent Runtime 和存储实现保持可替换。

## 2. 组件关系

```mermaid
flowchart TD
    USER["用户"] --> APP["React + Capacitor APK"]
    APP --> STORE["本地 Repository"]
    STORE --> DB["加密 SQLite"]
    APP --> BACKUP["版本化加密备份"]
    APP --> AGENT["受限 AgentRuntime"]
    AGENT --> MODEL["OpenAI 兼容 LLM API"]
```

浏览器开发入口复用 React 页面，但以 IndexedDB 代替 SQLite。两者不自动同步。

## 3. 依赖方向

```text
界面 -> 应用服务 -> Repository 接口 -> SQLite / IndexedDB
AgentRuntime -> 白名单生活工具 -> 应用服务
ModelProvider -> 用户主动配置的 OpenAI 兼容 API
```

禁止的依赖：

- UI 直接拼接 SQL。
- Agent 获得原始 SQL、Shell、文件系统或 GitHub 权限。
- 日常数据读写依赖网络或模型可用性。
- 模型调用默认携带完整数据库或完整聊天历史。
- API Key 硬编码到源码、构建变量或 APK。

## 4. 客户端与存储边界

`apps/client` 是当前可运行产品：

- `App.tsx`：Ionic 四标签路由与依赖装配，使用 Hash 路由兼容离线入口。
- `pages/`：今天、记录、管家、我的。
- `features/transactions/`：记账表单和记录列表。
- `features/notes/`：随手记表单、编辑和记录列表。
- `features/tasks/`：待办与长期目标表单、状态操作和记录列表。
- `features/weights/`：体重表单、变化列表和最近趋势图。
- `app/TransactionsProvider.tsx`：共享加载状态、写操作互斥、确认弹窗和 Toast。
- `application/transactions-service.ts`：手动记账用例、输入校验、串行写入。
- `domain/transactions-repository.ts`：与存储技术无关的 Repository 接口。
- `domain/ledger.ts`：金额精确解析、本地日界线、过滤和汇总。
- `storage/transactions-store.ts`：选择平台适配器；初始化失败可重试。
- `storage/native-sqlite-transactions-store.ts`：Android 加密 SQLite。
- `storage/indexeddb-transactions-store.ts`：浏览器开发回退。
- `backup/`：版本化备份合约、认证加密、备份/恢复应用服务，以及系统文件读写端口。
- `scripts/configure-android.mjs`：关闭 Android 自动备份和设备迁移复制，并注册受限的系统文档树 Capacitor 插件。
- `scripts/build-service-worker.mjs`：按资源内容生成版本化离线缓存，不缓存业务请求。

阶段 3.1 将两个存储实现升级为数据库版本 2 并新增 `notes`，阶段 3.2 升级为版本 3 并新增 `tasks`。阶段 3.3 升级为版本 4，新增以整数克保存的 `weights`，并扩展 SQLite 审计约束以支持 `weight` 目标；IndexedDB 在升级事务中新增同名对象仓库。已经发布的 v1/v2/v3 迁移保持不变。应用层写入队列避免同一 SQLite 连接上的事务重叠；它不是跨进程/多 WebView 的数据库锁。未来多写入来源须另行实现数据库级并发控制。

Ionic 与 Capacitor 的主版本号不要求相同。此阶段固定 Ionic 8.8.0 是为了控制引入范围；路由按其 peerDependencies 固定 React Router 5.3.4，不套用 Ionic 9 的路由示例。

Android SQLite 使用 SQLCipher。首次启动时生成随机数据库口令，并由插件安全存储；业务代码不保存固定口令。

备份文件不是数据库口令或原始数据库文件的复制。加密容器仍为 v1；领域快照 v4 包含账目、随手记、待办、体重、审计和设置，同时继续读取快照 v1/v2/v3。经 Zod 校验的快照使用 PBKDF2-HMAC-SHA-256 派生 AES-256-GCM 密钥；随机 salt、IV、算法参数和可见元数据组成认证边界。明文快照另含 SHA-256 校验值，用于恢复前的协议级完整性检查。格式版本与数据库版本分别演进，未知版本拒绝导入。

创建备份时，应用服务先等待当前写入队列完成。SQLite 在一只显式事务中读取账目、随手记、待办、体重和审计；IndexedDB 在同一只读事务中读取对应对象仓库。快照生成后才执行加密和文件保存，因此目录授权界面停留期间不会占用数据库事务。Android 首次通过 `ACTION_OPEN_DOCUMENT_TREE` 获取一个父目录的持久读写授权，在其中创建或复用“生活小助手备份”；之后直接通过 `DocumentsContract` 写入日期命名的密文，不申请通用存储权限。浏览器入口使用普通下载。

启动、回到前台、创建备份和恢复完成后，应用都会校验目录授权并扫描直属 `.labackup` 文件。目录列表只返回文件标识和元数据，读取时原生层再次确认目标是该目录的直属文件。也可通过 `ACTION_OPEN_DOCUMENT` 从其他位置选择文件。

恢复时，应用在修改数据库前完成格式限制、版本检查、密码认证、AES-GCM 解密、快照 Schema 和校验和验证，并展示记录数量与设置。用户确认后先用同一密码把当前数据库自动写为 `restore-point` 恢复前快照；写入失败即终止，不再弹出第二次保存界面。SQLite 和 IndexedDB 都在一只事务中清空并写入账目、随手记、待办、体重与审计，任一约束或写入失败都会回滚原数据库。

## 5. 数据所有权

- 当前设备是正式数据的唯一事实来源。
- 业务删除默认软删除。
- 非破坏性写操作产生本地审计记录；用户明确执行永久删除时，业务记录与对应审计快照在同一事务中清除。
- 向量、摘要和长期记忆都是可重建派生数据。
- 卸载或清除 App 数据会删除数据库，因此加密备份/恢复是正式使用前的必做能力。

## 6. AgentRuntime 边界

业务代码只依赖自有接口：

```ts
interface AgentRuntime {
  chat(input: ChatInput): Promise<AgentResponse>;
  runTool(call: LifeToolCall): Promise<ToolResult>;
}
```

Agent 运行在 App 内部。它可以根据模型返回的结构化工具调用，调用本地生活工具；不能让模型直接操作数据库。

模型调用过程：

1. 用户主动发起对话。
2. App 选择完成任务所需的最少本地上下文。
3. 用户确认涉及敏感范围或高风险操作。
4. App 通过 HTTPS 调用用户配置的模型 API。
5. 返回的工具调用经过 Zod 校验和权限检查。
6. 本地工具执行并写入审计记录。

## 7. 可替换接口

| 能力 | 当前实现 | 可替换边界 |
| --- | --- | --- |
| Android 数据 | SQLCipher SQLite | `TransactionsStore` / 后续领域 Repository |
| 浏览器数据 | IndexedDB | 同一 Repository 接口 |
| Agent Runtime | 尚未启用 | `AgentRuntime` |
| 模型 | DeepSeek 等 OpenAI 兼容服务 | `ModelProvider` |
| Android 封装 | Capacitor 8 | 共享 React 构建产物 |
| Windows | 后续评估 Tauri + SQLite | 领域 Repository 不变 |

## 8. 保留的 API 原型

`apps/api` 是早期 NestJS 原型，不参与 Android App 的日常运行、存储或认证。保留它只用于复用测试过的领域规则，并为未来用户主动选择的同步功能预留参考；不得重新成为 MVP 的隐式依赖。

## 9. 架构决策记录

重大决定保存在 `docs/decisions/`。数据库更换、引入同步、改变模型密钥存储、启用远程服务或更换客户端技术时必须新增 ADR。
