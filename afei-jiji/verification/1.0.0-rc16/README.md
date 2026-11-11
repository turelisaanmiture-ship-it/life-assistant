# rc16 修复与交付证据

构建源码：`f6d64e5fc3b3204b906aaff8f86a417abb78db6a`，分支 `afei-jiji`。
[CI 42934558201](https://github.com/shidifu/life-assistant/actions/runs/42934558201) 全部成功，验证日期 2026-11-11（Asia/Shanghai）。

344 项测试通过，0 失败、0 错误、0 跳过；相对 rc15 新增25项，另有1项上下文测试更名并扩展。Debug/Release Lint 各 0 错误、21 警告。56张原生截图均有指纹，新增两张已目视检查：零写入仅显示一次错误并提供主动重试；大字体下滚动计划列表，日历仍位于页签下方。日/全部数量由界面断言核对。

Room schema 1—10 与提交一致；163个构建输入与该提交的 Git blob 全部匹配；运行依赖及完整许可仍为118项。五年合成压力检查包含10万账目、100001条用户消息、20001条印象，索引重建、历史查询、精确汇总、一次提交防重及备份恢复通过。性能数值见 `long-term-stress.json`，代表 CI 运行环境。

原签名 ARM64 Release：`afei-jiji-1.0.0-rc16-arm64.apk`，版本 `1.0.0-rc16` / code16，275697493 字节。

- APK SHA-256：`409e494df07472809db43f7b052b2056ce0dc37ac5fe9f1eed7aca31dcc31bd1`
- 原证书 SHA-256：`79699828ea4e7d1fb943a0bcc4dec827bce8c2c78114b1f919494320db01721d`
- v2/v3、CRC、16 KiB ZIP/ARM64 ELF 对齐、固定模型指纹及许可通过。
- 132个包内文件与本次CI未签名Release逐项相同；签名不改变业务负载。包中无签名私钥、测试音频或候选语音模型。
- Manifest：包名 `cn.afei.jiji`、minSdk26、targetSdk36、compileSdk37、非 Debug，仅ARM64。

受控响应测试验证 App 协议、真实 Room 写入、范围与回执，不等于真实服务商模型的意图理解、长期召回或自然对话质量已经验收。手机覆盖安装、录音、真实交互及长期多轮效果仍待实际使用核对；没有把CI截图当成真机截图。

`collect_checks.py` 可重算 Gradle 报告；`verify_package.py` 校验交付包与CI原包。复算需要对应CI产物及官方Android build-tools 36.0.0；仓库不保存私钥。设计阶段 `../rc16-design/logical-probes.py` 固定复现旧基线缺陷，不是新版通过用例。
