# 啊飞记记：工程来源记录

工程构建骨架和依赖组织参考 Google 官方 `android/architecture-templates` 的 `base`：

- 固定提交：`5467a8dcca30a81b4e31fda5863dd6c65836de0d`
- 来源：https://github.com/android/architecture-templates/tree/5467a8dcca30a81b4e31fda5863dd6c65836de0d
- 参考文件：`app/build.gradle.kts`、`settings.gradle.kts`、`gradle/libs.versions.toml`
- 已按本项目修改应用标识、SDK 范围、持久化、网络和自动检查配置。
- 官方来源采用 Apache-2.0，完整许可保存在 `licenses/architecture-templates-APACHE-2.0.txt`。

本项目未复制 RikkaHub、Cashew、Ivy Wallet 或 Quillpad 的业务代码。

直接依赖的固定版本见 `gradle/libs.versions.toml`。Release运行依赖、版本及各制品SHA-256记录在 `licenses/release-runtime.tsv`，对应的官方POM地址、开发者和许可声明见 `licenses/runtime-dependencies.json`。当前共114个制品；测试和构建工具不计入APK运行组件。

`tools/build_notices.py`根据实际解析清单读取Google Maven或Maven Central发布的POM；Apache-2.0全文及DataStore内嵌Protocol Buffers制品中原样提取的BSD-3-Clause全文随包保存。SQLite原生引擎为公共领域，AndroidX驱动按其Apache-2.0许可。

打包后的许可内容位于 `app/src/main/assets/open-source-notices.txt`，可从“我的”底部“版本 · 开源许可”查看。Release构建校验实际运行依赖和许可清单一致，改变依赖后应重新生成清单，不能沿用旧版本声明。


## Reicon Outline icons

The interface uses canonical Reicon Outline geometry exported as Android vector drawables. Source: https://github.com/dqev/reicon. The subset and pinned dataset blob are recorded in `licenses/reicon-icons.tsv`; license and upstream credits are in `licenses/reicon-MIT.txt` and the in-app notices.

## Microsoft Fluent Emoji

The money flight decoration uses the unmodified Microsoft Fluent Emoji Money with wings Color artwork, rendered to a transparent native PNG. Source and pinned blob: `licenses/fluent-emoji-source.txt`; full MIT license: `licenses/fluent-emoji-MIT.txt`. The attribution and full license are also bundled in the in-app notices.

## Fonts: Noto Serif SC and ZCOOL KuaiLe

Titles, section headings and amounts use Noto Serif SC (Regular, Bold, Black); handwritten notes use ZCOOL KuaiLe. Both are Google Fonts under the SIL Open Font License 1.1, taken from the npm packages `@expo-google-fonts/noto-serif-sc` 0.4.4 and `@expo-google-fonts/zcool-kuaile` 0.4.2. Noto Serif SC is subset with fontTools to the characters in the app's own strings (other characters fall back to the system serif); hinting is removed from both. Full licenses: `licenses/noto-serif-sc-OFL-1.1.txt` and `licenses/zcool-kuaile-OFL-1.1.txt`; they are also bundled in the in-app notices.

## Decorative artwork

The washi tape textures, paper texture, paper clip, pressed flowers, paper heart and portrait in `app/src/main/res/drawable-nodpi` (`tape_tex_*`, `paper_texture`, `deco_*`, `avatar_drawn`) are cropped from the project owner's own 奶油杂志 reference boards, at the owner's request. They are not third-party material.
