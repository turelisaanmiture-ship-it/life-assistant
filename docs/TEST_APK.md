# 阶段 1 真机测试包

本次按用户要求交付可直接下载的 APK，基于已通过 34 项单元/接口测试、12 项浏览器测试及 Android 编译的阶段 1 提交。

- 测试版本：0.3.0-alpha.1，Android versionCode 301。
- 显示名称：生活小助手·阶段1测试。
- 独立包名：com.shidifu.lifeassistant.preview.phase1。
- 原包名 com.shidifu.lifeassistant 保持默认，不更改正式构建身份。
- 测试版与旧版并存，使用独立的数据库和 Android Keystore 空间；不会读取、迁移或覆盖旧数据。
- 此版仍用临时调试签名，仅作内部功能验证。之前工作流没有保存旧调试私钥，不能假定新旧包可覆盖升级。
- 不将签名私钥写入 Git、日志或构建产物。后续固定签名应通过用户持有的 Keystore 和 Actions Secrets 配置。

## 发布检查

Release APK 工作流在发布前检查 ZIP 完整性、Android 签名、16 KB ZIP 对齐、包名、版本号、ARM64 原生库和禁用系统备份配置；同时将旧版公开签名指纹记录到验证报告，便于诊断。

附件名称为 life-assistant.apk，另附 SHA-256 与验证报告。创建独立预发布版本，不覆盖已发布标签或旧附件。发布前从 GitHub 重新下载附件，核对内容哈希、文件大小与 MIME 类型。

私人仓库的下载链接需要登录有权限的 GitHub 账号。若浏览器下载的文件实际是登录网页，即使改名为 .apk 也无法安装；请从已登录的系统浏览器打开原下载链接。

## 构建

在没有生成过 Android 工程的独立工作目录：

```bash
pnpm install --frozen-lockfile
pnpm --filter @life-assistant/contracts build
LIFE_BUILD_VARIANT=phase1-preview pnpm mobile:init
```

后续同步也必须使用同一 LIFE_BUILD_VARIANT；脚本遇到包名不匹配会停止，避免把正式与测试工程混用。

## 手机实测

1. 保留旧应用，安装后打开“生活小助手·阶段1测试”。
2. 开飞行模式，新增一笔支出和一笔收入，核对今日汇总。
3. 从最近任务中划掉应用，再打开，检查数据仍在。
4. 取消删除后立即再次删除，重启后从回收站恢复。
5. 检查四个标签、返回键、软键盘与底部导航。

计划、日记、备份和 AI 尚未接入。此包不用于覆盖升级验证；升级和跨版本数据迁移须等固定签名后另测。
