# 阶段 1：模块化与移动端骨架

> 本文保留阶段 1 基线记录。后续增加的彻底删除与自动清理见 [阶段 1.1](PHASE_1_1.md)。

实施日期：2026-09-22。基线：PR #6 / `bd960cd754fc2b27332fa04051377f75da73c7d6`。

## 范围

这一阶段把已有离线记账变成可扩展的移动端 App，不宣称已经实现整份改造方案。

| 页面 | 已实现 | 明确未实现 |
| --- | --- | --- |
| 今天 | 今日收支、快速记账、最近 8 笔 | 计划卡片、提醒 |
| 记录 | 全部收支、分类/备注关键词过滤、回收站恢复 | 日记、计划、统一日期检索、审计浏览 |
| 管家 | 能力边界与后续说明 | 聊天、LLM 请求、API Key |
| 我的 | 平台存储说明、记录数、隐私与丢失风险提示 | 备份、导出、同步 |

没有新建账号系统、服务器或远程数据服务；没有改数据库名称、表结构、版本或应用 ID。没有合并 PR #6、更新发布标签或上传新的正式 APK。

## 复用与依赖

- `@ionic/react / @ionic/react-router 8.8.0`：导航、页面生命周期、确认弹窗、Toast、Spinner。
- `react-router / react-router-dom 5.3.4`：遵循 Ionic 8.8 的 peerDependencies；使用 Hash 路由以保持静态离线入口。
- `ionicons 8.1.0`：与 Ionic 已解析的图标依赖对齐，避免双版本。
- `@capacitor/app 8.1.1`：Ionic Android 硬件返回键事件的原生支持；行为仍需真机验证。
- `@playwright/test 1.63.0`：仅开发与 CI 使用，不打进 APK。
- 保留原 React / Vite / TypeScript / Capacitor / SQLite 版本；移除仅作为根包装器、没有提供业务数据管理的 Refine。
- 没有为了简单字段提前加入第二套表单/全局状态管理库；沿用 React 状态和现有 Zod 合约。

说明：Ionic 和 Capacitor 并不要求主版本号一致，版本选择依据实际依赖与验证，而不是号码相同。

参考：[Ionic 8 路由](https://ionicframework.com/docs/v8/react/navigation)、[Ionic 8 返回键](https://ionicframework.com/docs/v8/developing/hardware-back-button)、[8.8.0 路由依赖声明](https://github.com/ionic-team/ionic-framework/blob/v8.8.0/packages/react-router/package.json)。

## 关键行为

1. UI 通过应用服务读写 Repository；SQLite / IndexedDB 的表结构和审计写入保持不变。
2. 同一应用服务的写命令串行执行，界面另有同步互斥，避免连点产生并行事务。
3. 金额用十进制字符串拆分为整数分；拒绝负数、零、科学计数法、超过两位小数和越界金额。
4. 同一表单内容失败后重试沿用幂等键；修改表单内容会产生新键。键不会跨进程重启持久保存。
5. 成功写入后如刷新失败，显示读取错误而不是把已经成功的写入报告成失败。
6. 阶段 1 基线删除先确认，采用已有软删除；可 Toast 撤销，也可重启后从回收站恢复。阶段 1.1 在此基础上增加永久清理。
7. 今日统计每 30 秒重算本地日期，回到前台时重读；日界线使用本地日历，不固定加 24 小时。
8. 离线缓存包含构建的所有静态资源，缓存键随内容变化；新 Worker 等旧页面关闭后激活，不中途强换资源。只删除本 App 的旧静态缓存，不接触 IndexedDB。
9. 浏览器 IndexedDB 未加密，界面明确提示；Android 延续原 SQLCipher 配置。回收站不是备份。

## 验证记录

| 检查 | 本地结果 |
| --- | --- |
| 改造前 `pnpm check` | 通过，10 项测试 |
| 改造后 `pnpm check` | 通过，34 项测试；含客户端 27、合约 3、API 原型 4 |
| `TZ=America/New_York pnpm --filter @life-assistant/client test` | 通过，27 项；覆盖夏令时日界线 |
| `pnpm mobile:init`、`pnpm mobile:sync` | 通过；不等于 APK 原生编译或真机验收 |
| Android 隐私配置 | 已核对 allowBackup=false、dataExtractionRules、androidIsEncryption=true |
| 浏览器测试 | 已加入 CI；本地 Chromium 下载超时，暂未完成执行 |
| 真机/签名升级 | 未执行，无连接设备 |

最新远端执行结果以本 PR 的 CI / Android APK checks 为准；本文不将未运行项目标为通过。

当前生产主 JS 约 1.43 MB / gzip 326 KB（构建仍有大 chunk 提示）。后续按实际冷启动数据决定拆包，不能通过单纯调高警告阈值“解决”性能问题。

## 启动与回归

```bash
pnpm install --frozen-lockfile
pnpm check
TZ=America/New_York pnpm --filter @life-assistant/client test
pnpm --filter @life-assistant/client exec playwright install --with-deps chromium
pnpm --filter @life-assistant/client test:e2e
pnpm mobile:init   # 首次生成 Android；已有工程则使用 mobile:sync
```

浏览器套件覆盖：四标签/草稿保留/返回、金额精度、关键词过滤、取消删除、软删除与重启恢复、断网重载和断网写入、外部请求检查、本地午夜切换。浏览器上下文均使用隔离测试数据。

## 合并/发布前仍需人工验收

- [ ] 用与已装版本相同签名执行覆盖升级；旧记录与审计仍可读取。不得卸载绕过签名冲突。
- [ ] 新安装在飞行模式下首次启动，完成收入/支出各一笔。
- [ ] 杀进程后重开，记录和统计正确。
- [ ] 删除后重启，再进入回收站恢复。
- [ ] Android 返回键优先关闭确认弹窗，导航不意外丢失草稿。
- [ ] 数字键盘、底部安全区、系统字体放大、横竖屏无阻挡。
- [ ] Android 13–16 中至少目标日用设备完成验证。
- [ ] 核对 APK 包名、版本号、签名和 SHA-256；下载到的是 APK 而不是登录网页或 ZIP。

阶段 0 的真机门槛尚未完成，因此此阶段可开发、可评审，但不应直接宣布正式可用或自动合并发布。

## 后续切片

下一阶段按方案接入计划模块：任务契约与数据库迁移、勾选完成、重复规则、本地通知，并复用这次建立的应用服务与 Repository 边界。备份必须在存入不可替代数据和启用 AI 写操作之前完成。
