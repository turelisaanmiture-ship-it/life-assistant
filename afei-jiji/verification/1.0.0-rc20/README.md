# rc20 记账卡片与导航同步验证

实际构建源码：`c63db290a961c5aef3256e95a800b904d861efa2`，树：`40f085c5435b9f556f565d450e3f28238a312208`。

[成功的 CI 43290914122](https://github.com/shidifu/life-assistant/actions/runs/43290914122)，原生任务 `131436598272`。此目录的文档提交晚于构建提交，不改变已验证安装包的源码。

## 最终行为

1. 日期与今日/本月/本年范围控件作为一组居中，控件保持同排；窄屏先适配日期字号，大字情况下日期内部可换行。
2. 日、月、年卡片统一显示“支出”，保留按所选期间统计的真实金额。
3. 去掉卡片中的配额截止日期等说明小字。
4. 超细分隔线位于卡片外框高度的三分之二处。下方保留总配额、已花金额、分类超额状态与细进度条；完整分类配额使用情况保留在右上角配额表单。
5. 导航与页面共用 240 毫秒切换时长。导航进度在 Scaffold 外启动，凹槽接力与图标浮起使用同一进度，快速切换从当前形态继续；减少动态效果时直接完成。

保留 rc19 确认后立即补回复的状态竞态修复；不提高数据库版本，不增加运行依赖。

## 验证结果

| 项目 | 结果 |
| --- | --- |
| 完整自动测试 | 404 通过，0 失败、0 错误、0 跳过 |
| 相对 rc19 | 新增 2 项，移除 0 项；原有 402 项保留 |
| 原生 UI 与导航检查 | 55 项通过 |
| Debug / Release Lint | 0 / 0 错误，29 / 28 警告 |
| 双变体组装 | Debug 与 Release 成功 |
| 构建输入与 Git blob | 219 项匹配，0 缺失、0 差异 |
| Room schema | 1—12 与 CI 一致，当前版本 12 |
| 原生截图 | 76 张有指纹；本次新增 8 张已目视检查 |
| 运行组件与完整许可 | 118 项 |
| 包内容来源 | 159 个签名包成员与同一 CI 未签名包逐项一致 |

新回归覆盖卡片宽度 320/393/432 dp 与字号 1/1.3/1.5/2 倍、有无配额的分隔线比例和内容边界，以及实际主页面与底栏的逐帧切换。64 毫秒确认页面和导航都已开始变化；288 毫秒画面与 608 毫秒停稳参考一致，单通道仅允许 2/255 的绘制舍入差异。每次推进 16 毫秒后等待原生布局/绘制，不把测试虚拟时钟等同于 Android 布局时钟。

五年合成压力检查含 100000 条账目、100001 条用户消息、20001 条印象。汇总、历史索引、提交防重、备份导出/恢复通过。耗时只代表该 CI 环境。

Lint 仍有非阻断建议，详细类别与位置保存在 `lint-summary.json`，未将警告称为全部清零。构建日志未发现未捕获后台异常标记；日志 SHA-256 保存在 `build-log-checks.json`。

## 安装包

- 文件：`afei-jiji-1.0.0-rc20-arm64.apk`
- 应用：`cn.afei.jiji`，versionName `1.0.0-rc20` / versionCode `20`
- 大小：275830077 字节
- SHA-256：`5325b39ab52882d720a830b8d06c5f54fd8c5826ac58ce0715ec0f804a4e43c3`
- 原证书 SHA-256：`79699828ea4e7d1fb943a0bcc4dec827bce8c2c78114b1f919494320db01721d`
- 原签名 v2/v3 通过，非 Debug，仅 ARM64，minSdk 26 / targetSdk 36 / compileSdk 37。
- ZIP CRC、16 KiB ZIP/ELF 对齐、固定语音模型和 118 项许可检查通过。
- 签名工具与本次 CI 携带工具字节一致；工具哈希见 `verification-tools.json`。

私钥和密码未进入仓库、验证记录或 APK。手机上的覆盖安装、实际字体/密度和手势下的动效观感仍需实际使用验收；原生 CI 截图和自动检查不等于真机性能测试。

## 复算入口

原始 XML、Lint、截图与双变体构建证据来自本轮 CI 的 verification 产物；未签名包来自同轮 unsigned-release 产物。归档 ID、摘要与过期时间见 `ci-artifacts.json`。二进制原始截图不重复放入 Git，可由 CI 产物和指纹对应。

在仓库项目目录运行下列脚本，按下载解压位置填写路径：

```bash
python3 verification/1.0.0-rc20/collect_checks.py --root artifacts/rc20-verification/build --output verification/1.0.0-rc20
python3 verification/1.0.0-rc20/collect_supplement.py --reports artifacts/rc20-verification --project . --baseline verification/1.0.0-rc19/test-cases.json --output verification/1.0.0-rc20 --log artifacts/rc20-job.log
python3 verification/1.0.0-rc20/verify_package.py --apk deliverables/afei-jiji-1.0.0-rc20-arm64.apk --unsigned artifacts/rc20-unsigned/android-app/app/build/outputs/apk/release/app-release-unsigned.apk --signing verification/1.0.0-rc20/signing-verification.json --tools .android-dev/tools --speech tools/bootstrap_speech.py --output verification/1.0.0-rc20/package-verification.json --notices-sha 212cadfb49159174de9b97cf009a93131755343d --source c63db290a961c5aef3256e95a800b904d861efa2 --ci 43290914122
```

`--tools` 应指向含 `aapt2`、`zipalign` 和 `lib/apksigner.jar` 的实际 build-tools 目录。原始 CI 产物也包含该签名工具。
