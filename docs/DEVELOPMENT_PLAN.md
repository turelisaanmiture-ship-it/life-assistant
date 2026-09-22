# 生活小助手完整开发方案

> 文档版本：v0.3（Android、本地优先）  
> 更新日期：2026-09-21  
> 项目仓库：`shidifu/life-assistant`  
> 目标平台：Android APK；浏览器为开发入口；Windows 安装包延后

## 1. 已确认的产品方向

生活小助手是单用户、本地优先的生活信息管理 App：

- 不注册、不登录。
- 不依赖 Supabase、业务服务器或持续联网。
- 收支、日记、待办、体重、聊天和审计均保存在当前设备。
- 除 AI 外所有功能必须在飞行模式下工作。
- 只有用户主动调用 LLM 时才联网。
- 用户通过手机 ChatGPT App 指挥开发，代码、测试和 APK 构建保存在私人 GitHub 仓库。

2026-09-21 的 Supabase 登录与远程持久化尝试已经停止，不进入 MVP。决定记录见 [ADR 0001](decisions/0001-local-first.md)。

## 2. 核心闭环

> 用户手动输入或告诉 Agent 一件事 → App 本地验证 → 写入加密 SQLite → 面板立即展示 → 操作可审计、可撤销。

模型不可用、网络中断或用户没有配置 API Key 时，手动记录功能不受影响。

## 3. 当前状态

### 已完成

- [x] 私人 GitHub 仓库和可持续维护文档。
- [x] pnpm Monorepo、共享 TypeScript 和 Zod 合约。
- [x] React、Refine Core、Vite 响应式客户端。
- [x] Capacitor 8 Android 基础和 GitHub Actions APK 构建。
- [x] 首个调试 APK 已成功安装并启动。
- [x] 记账纵向切片：新增、查询、日期汇总、软删除和恢复。
- [x] 金额整数化和创建幂等键。
- [x] Android 加密 SQLite Repository。
- [x] 浏览器 IndexedDB 开发回退。
- [x] 本地写操作审计表。
- [x] Android 自动云备份与设备迁移复制禁用脚本。
- [x] AgentRuntime 和白名单生活工具接口骨架。
- [x] 单元测试、生产构建和 Android CI。

### 当前限制

- [ ] 新的 SQLite APK 尚待 Android 真机运行验收。
- [ ] 尚未完成加密备份、恢复和导出。
- [ ] 尚未完成随手记、待办、体重等生活模块。
- [ ] 尚未实现模型设置和 Android Keystore Key 存储。
- [ ] 尚未接入 LLM 和 Agent 对话。
- [ ] 尚未配置 Android 正式签名。
- [ ] Windows 安装包不属于当前 MVP。

## 4. 总体架构

```mermaid
flowchart TD
    USER["Android 用户"] --> APP["Capacitor + React"]
    APP --> REPO["领域 Repository"]
    REPO --> SQLITE["SQLCipher SQLite"]
    APP --> RUNTIME["受限 AgentRuntime"]
    RUNTIME --> MODEL["用户配置的 LLM API"]
    RUNTIME --> TOOLS["本地白名单工具"]
    TOOLS --> REPO
```

约束：

- SQLite 是 Android 数据的唯一事实来源。
- 浏览器 IndexedDB 与手机不自动同步。
- UI 和 Agent 通过同一应用服务访问 Repository。
- Agent 不接触原始 SQL、Shell、GitHub或任意网络。
- 模型请求和本地工具执行分离。
- NestJS 原型不参与 APK 运行。

## 5. 成熟框架与自研模块

| 能力 | 采用项目 | 使用方式 |
| --- | --- | --- |
| 客户端 | React 19 + Vite 8 | 直接使用 |
| 数据资源抽象 | Refine Core | 按需使用 |
| Android | Capacitor 8 | APK 外壳和原生插件桥接 |
| Android 数据 | `@capacitor-community/sqlite` 8.1.1 | SQLCipher、事务、导入导出 |
| Web 开发数据 | IndexedDB | 浏览器本地回退 |
| 参数校验 | Zod 4 | 领域对象、表单和工具调用 |
| Agent | 自有 `AgentRuntime` 适配层 | 后续评估 DSH，不直接耦合 |
| 模型 | OpenAI 兼容接口 | DeepSeek 等供应商可替换 |
| 测试 | Vitest 5 | 单元和领域回归 |
| CI | GitHub Actions | 检查和 Android 原生构建 |

必须自研：生活数据模型、Repository、迁移、审计、确认与撤销、备份恢复、模型上下文选择和 Agent 白名单工具。

## 6. 开发工作流

1. 用户在 ChatGPT App 描述一个小而明确的功能。
2. 开发 Agent读取 MVP、架构、安全、维护文档和 ADR。
3. 功能使用短期分支和 Pull Request。
4. 本地执行 `pnpm check` 和 `pnpm mobile:sync`。
5. GitHub Actions 从干净检出生成 APK。
6. 用户安装 APK，按真机验收清单反馈。
7. 修复后再次构建，用户确认再合并。

每轮必须同步代码、测试、变更记录和文档，不能只留在临时环境。

## 7. 阶段一：本地持久化记账

### 已实现

- 加密 SQLite 数据库和首版 Schema。
- 浏览器 IndexedDB 回退。
- 收支新增、列表、日期汇总。
- 幂等创建、软删除、恢复和本地审计。
- Android 自动备份禁用。

### 验收

- [ ] 飞行模式下新增收入和支出。
- [ ] 强制结束 App 后重开，数据仍存在。
- [ ] 今日收入、支出和结余正确。
- [ ] 删除后可以撤销。
- [ ] 覆盖升级 APK 后数据仍存在。
- [ ] Android 真机确认数据库加密初始化无错误。

## 8. 阶段二：备份与恢复

这是本地优先架构的最高优先级基础设施。

工作项：

- 定义版本化导出格式。
- 导出前创建一致性快照。
- 用户设置备份密码，使用现代 KDF 和认证加密。
- 生成完整性校验和元数据。
- 通过 Android 系统文件选择器保存和读取。
- 导入时先校验、预览和创建当前数据库安全副本。
- 恢复失败不得破坏现有数据库。
- 增加跨版本迁移和恢复测试。

完成标准：用户可以在不连接项目服务器的情况下，把备份文件复制到另一台设备并成功恢复。

## 9. 阶段三：手动生活模块

按纵向切片逐个完成：

1. 随手记：生活、日记、工作、备忘、标签和日期。
2. 待办：状态、优先级、截止日期、完成和重开。
3. 目标：先作为长期待办类型。
4. 身体指标：先支持体重，再扩展睡眠、步数和运动。
5. 首页：组合今日收支、待办、最近记录和体重。

每个模块必须同时完成 SQLite 迁移、Repository、界面、Zod 合约、审计、软删除、测试和文档。

## 10. 阶段四：模型设置

用户在 App 内配置：

```text
Base URL
API Key
模型名
超时
最大输出 Token
```

规则：

- API Key 保存到 Android Keystore，不进入普通数据库和备份。
- 只允许 HTTPS。
- 提供连通测试、删除和更换 Key。
- 建议使用独立、可撤销、有限额的 Key。
- 不在后台自动调用模型。

## 11. 阶段五：本地 Agent

### ModelProvider

业务代码只依赖：

```ts
interface ModelProvider {
  chat(request: ModelRequest): Promise<ModelResponse>;
}
```

### AgentRuntime

- 运行在 App 内部。
- 固定并审查 Agent 框架版本；必要时不用 DSH，自研最小循环。
- 禁止 Shell、文件系统、Git、浏览器、子 Agent和任意网络。
- 模型只能提出结构化工具调用。
- 本地工具执行前进行 Zod 校验、风险判断和确认。

### 风险分级

| 级别 | 操作 | 规则 |
| --- | --- | --- |
| 读取 | 查询、汇总 | 最小字段返回 |
| 低风险写入 | 新增单条记录 | 执行后展示并可撤销 |
| 中风险修改 | 修改明确单条记录 | 审计并展示差异 |
| 高风险 | 删除、批量、长期记忆 | 二次确认 |
| 禁止 | 开发、Shell、GitHub、SQL、任意网络 | 永不提供工具 |

Agent 验收示例：

- “午饭18元”只创建一条餐饮支出。
- 重试不会重复写入。
- 目标不明确时不猜测修改。
- 删除和批量操作必须确认。
- 发送给模型的上下文可见且最小化。
- 网络断开时手动功能完全可用。

## 12. 测试策略

| 层级 | 覆盖内容 |
| --- | --- |
| 单元 | 金额、日期、筛选、汇总、工具参数和权限规则 |
| Repository | SQLite CRUD、迁移、事务、审计、软删除 |
| 备份 | 加密、篡改检测、跨版本恢复和失败回滚 |
| Agent 回归 | 自然语言到工具和参数、越权拒绝 |
| Android | 原生编译、飞行模式、重启持久化、覆盖升级 |

CI 最低门槛：锁文件安装、类型检查、单元测试、生产构建、Android 原生编译和密钥扫描。

## 13. 发布与维护

- MVP 使用 `0.x.y` 语义化版本。
- Schema 升级只追加迁移，不修改已发布迁移。
- 发布前创建并实际恢复一份备份。
- Android Keystore 由用户持有并离线备份。
- 旧 APK 与新 Schema 保持前向迁移路径。
- 模型与 Agent 依赖升级必须单独 PR 和回归测试。

## 14. MVP 完成定义

- [ ] 无账号、无业务服务器即可使用。
- [ ] 所有非 AI 功能在飞行模式工作。
- [ ] 本地数据库加密且重启后数据不丢失。
- [ ] 加密备份和恢复经过真机验证。
- [ ] 手动支持记账、随手记、待办和体重。
- [ ] 用户可安全配置并删除模型 Key。
- [ ] Agent 只调用白名单本地工具。
- [ ] 所有写操作可审计、可确认、可撤销。
- [ ] 文档、测试、APK 和发布记录持续维护。
