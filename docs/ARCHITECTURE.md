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

- `App.tsx`：可视化面板和交互。
- `storage/transactions-store.ts`：稳定的数据访问接口。
- `storage/native-sqlite-transactions-store.ts`：Android 加密 SQLite。
- `storage/indexeddb-transactions-store.ts`：浏览器开发回退。
- `scripts/configure-android.mjs`：关闭 Android 自动备份和设备迁移复制。

Android SQLite 使用 SQLCipher。首次启动时生成随机数据库口令，并由插件安全存储；业务代码不保存固定口令。

## 5. 数据所有权

- 当前设备是正式数据的唯一事实来源。
- 业务删除默认软删除。
- 每次写操作产生本地审计记录。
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
