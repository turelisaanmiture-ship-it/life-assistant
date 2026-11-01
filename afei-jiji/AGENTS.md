# 啊飞记记开发约定

- APP 展示名称为“啊飞记记”，应用 ID 为 `cn.afei.jiji`；工程位于 `android-app/`。
- 只修改本项目目录和本项目分支。仓库根目录的旧 React/Ionic 工程分别维护。
- 本项目 CI 文件为仓库根目录 `.github/workflows/afei-jiji-android.yml`，只监测 `afei-jiji` 分支的原生工程路径，不改旧项目的构建或发布流程。
- 开始编写、审查或重构代码时使用 `karpathy-guidelines`：明确假设、保持简单、限定改动范围、以可验证结果结束。
- 界面与交互以 `docs/原型基线/APP界面基线-20261030.html` 为主；业务规则和工程保障遵循 `docs/00-第一版设计方案.md` 至 `docs/04-设计审查与开发约束.md`。
- 原始设计文件不因实现而改写。实现状态和证据记入 `docs/05-开发进度与验证.md`。
- 采用原生 Kotlin、Compose、Room、Navigation 3、DataStore、Hilt。不得改成 WebView 套壳或搬入旧工程的业务存储。
- 业务写入走统一记录服务，金额用整数分，回执、审计和业务修改同事务；提交后回复失败不能重复保存。
- 版本与数据代次都要检查。计划进度递增父计划版本。撤销不得静默覆盖后来改动。
- 用户最新要求：开发中持续编译和自动检查，全部功能完成后才让用户下载并进行实机测试。设备验收延后不等于已通过。
- 不提供假业务结果、演示解析器或假 AI。未配置服务时明确说明需要配置。
- API 密钥、签名私钥、下载缓存、本机 SDK 配置不提交。
- 云端依赖网络入口与 JVM 不直接兼容时，使用本项目仅绑定回环地址的 Maven 缓存工具；远端下载仍限于官方仓库并保留 TLS 校验。

## 开发命令

```bash
python3 tools/bootstrap_android.py
bash tools/gradle.sh :app:testDebugUnitTest :app:assembleDebug
```

当前云端执行器使用 `AFEI_CLOUD_BUILD=1 bash tools/gradle.sh ...`，令缓存服务与构建运行在同一次执行会话。正常开发机直接使用默认官方仓库。
