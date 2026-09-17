# 架构说明

> 本文描述长期稳定的系统边界。具体功能范围以 [MVP.md](MVP.md) 为准。

## 1. 架构目标

- 同一套核心代码支持 Windows 11、手机和浏览器。
- 后端可以先在 Windows 本地运行，未来平滑迁移到服务器。
- Agent 框架、模型供应商和客户端封装均可替换。
- 生活业务数据不依赖模型或向量数据库才能正常使用。
- 安全边界由后端强制执行，不能只依赖提示词。

## 2. 组件关系

```mermaid
flowchart TD
    CLIENT["共享 React 客户端"] --> API["NestJS API"]
    DESKTOP["Tauri Windows 外壳"] --> CLIENT
    MOBILE["Capacitor 手机外壳"] --> CLIENT
    API --> DATA["PostgreSQL / Supabase"]
    API --> RUNTIME["AgentRuntime 接口"]
    RUNTIME --> DSH["受限 DSH 实现"]
    DSH --> MODEL["OpenAI 兼容模型"]
```

## 3. 依赖方向

允许的依赖方向：

```text
客户端 -> API 合约
API 控制器 -> 应用服务 -> 领域服务 -> 数据访问层
AgentRuntime -> 生活工具接口 -> 应用服务
应用服务 -> 审计与确认服务
```

禁止的依赖：

- 客户端直接连接高权限数据库。
- Agent 直接执行 SQL。
- 生活业务模块依赖 DSH 内部类型。
- 领域服务依赖具体模型供应商。
- UI 组件包含数据库或模型调用逻辑。

## 4. 客户端边界

`apps/client` 保存共享 React 应用。PWA、Tauri 和 Capacitor 只负责平台封装，不复制业务页面。

客户端职责：

- 展示和输入。
- 保存短期会话状态。
- 调用统一 API Client。
- 展示确认、错误、撤销和同步状态。

客户端不负责：

- 保存 DeepSeek API Key。
- 决定 Agent 是否有权执行工具。
- 直接写入数据库。
- 执行不可恢复的删除。

## 5. 后端边界

NestJS 使用模块化单体。MVP 不拆微服务，避免增加部署和排错成本。

主要模块：

```text
Auth
Notes
Tasks
Transactions
Measurements
Dashboard
Agent
Tools
Audit
Confirmation
```

模块之间通过公开服务接口调用，不直接访问其他模块的数据库实现。

## 6. AgentRuntime 边界

业务代码只依赖自有接口：

```ts
interface AgentRuntime {
  chat(input: ChatInput): Promise<AgentResponse>;
  runTool(call: LifeToolCall): Promise<ToolResult>;
}
```

DSH 只是该接口的一种实现。升级或替换 DSH 时，不改变生活业务服务、数据库表和前端 API。

DSH 必须固定版本或 Commit，不跟随浮动的 `latest`。

## 7. 数据所有权

- PostgreSQL 是结构化记录的唯一事实来源。
- 向量索引、摘要和长期记忆均为可重建的派生数据。
- 聊天消息、Agent 运行、工具调用和业务审计分别存储。
- 所有用户数据必须包含 `user_id`。
- 业务删除默认为软删除。

## 8. 运行模式

### 本地模式

- Windows 11 运行 API 和数据库。
- Windows 客户端访问本机地址。
- 手机在同一局域网访问 Windows API。
- 适用于开发和 MVP 验证。

### 服务器模式

- API 和数据库部署在服务器。
- 所有客户端通过 HTTPS 访问。
- 客户端仅更换 `API_BASE_URL`。
- 数据通过 PostgreSQL 标准备份与恢复流程迁移。

## 9. API 合约

- 所有外部 API 使用版本前缀，例如 `/api/v1`。
- 请求和响应类型放入 `packages/contracts`。
- 客户端只能通过 `packages/api-client` 调用后端。
- 破坏性字段变更必须增加新版本或提供迁移期。
- 错误响应统一包含错误码、用户可读信息和追踪 ID。

## 10. 可替换接口

需要保持可替换：

| 能力 | 当前实现 | 可替换接口 |
| --- | --- | --- |
| Agent Runtime | DSH | `AgentRuntime` |
| 模型 | DeepSeek | `ModelProvider` |
| 数据访问 | PostgreSQL/Supabase | Repository 接口 |
| 桌面封装 | Tauri | 共享 Web 构建产物 |
| 手机封装 | Capacitor | 共享 Web 构建产物 |
| 定时任务 | 暂不实现 | `JobScheduler` |
| 长期记忆 | 暂不实现 | `MemoryStore` |

## 11. 架构决策记录

影响长期维护的重大决定应新增到 `docs/decisions/`，采用简短 ADR：

```text
背景
决定
选择理由
替代方案
影响
日期
```

以下变化必须记录 ADR：数据库更换、Agent 框架更换、认证方案变化、离线同步、微服务拆分以及客户端技术更换。
