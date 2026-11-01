# 啊飞记记：工程来源记录

工程构建骨架和依赖组织参考 Google 官方 `android/architecture-templates` 的 `base`：

- 固定提交：`5467a8dcca30a81b4e31fda5863dd6c65836de0d`
- 来源：https://github.com/android/architecture-templates/tree/5467a8dcca30a81b4e31fda5863dd6c65836de0d
- 参考文件：`app/build.gradle.kts`、`settings.gradle.kts`、`gradle/libs.versions.toml`
- 已按本项目修改应用标识、SDK 范围、持久化、网络和自动检查配置。
- 官方来源采用 Apache-2.0，完整许可保存在 `licenses/architecture-templates-APACHE-2.0.txt`。

本项目未复制 RikkaHub、Cashew、Ivy Wallet 或 Quillpad 的业务代码。

直接依赖的固定版本见 `gradle/libs.versions.toml`。交付前还需根据最终依赖解析结果汇总第三方许可与构建清单；此文件不声称该项已完成。
