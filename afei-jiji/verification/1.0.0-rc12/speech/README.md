# rc12 中文识别对照证据

本目录保存原始转写、样本音频指纹、来源版本及评分规则。公开数据集音频、模型与合成音频不提交，也不随 App 打包。App 内只有一个 SenseVoiceSmall int8 识别模型和一个 Silero 语音检测模型，沿用 sherpa-onnx 2.0.1 原生引擎。

## 真人公开音频

使用固定随机种子 20261109，从 MInDS-14 中文电话音频和 FLEURS 普通话测试集中分别取 120 条。原始 8 kHz 电话录音统一转换为 16 kHz；所有候选识别相同 PCM，未按模型替换或删选失败句子。逐条音频 SHA-256、原始参考和转写在各模型 JSON 中。

| 模型 | MInDS 120 条原始 CER | FLEURS 120 条原始 CER |
| --- | ---: | ---: |
| rc11 Zipformer 14M | 825 / 2912 = 28.33% | 1038 / 4463 = 23.26% |
| SenseVoiceSmall 2024，本版选用 | 437 / 2912 = 15.01% | 331 / 4463 = 7.42% |
| Paraformer 2023 | 447 / 2912 = 15.35% | 380 / 4463 = 8.51% |
| SenseVoiceSmall 2025 | 437 / 2912 = 15.01% | 434 / 4463 = 9.72% |

原始 CER 仅做 NFKC、大小写、空白/标点归一化，不根据业务含义修正文句。`rescore.py` 另给出繁简及中文/阿拉伯数字等价计分，并保留仅汉字与数字的辅助指标；后者排除了拉丁文字，不能用来表示完整中英混说成绩，也不能冒充整体验收通过。`rescored.json` 为当前可重算结果，原始 JSON 不被覆盖。

MInDS 部分参考标签缺少停顿词或句尾，FLEURS 有外国地名及拉丁拼写等标注。没有人工改写参考来降低错误率。两套文件缺少逐条说话人身份，未核实至少三名真人说话人，也没有按安静/生活噪声分组；这 240 条是公开真人对照，不满足设计中全部手机、说话人及噪声分层验收要求。

FLEURS 使用模型完整文件推理的桌面热态 p95 约 0.72 秒；这不是手机松手到文字出现的延迟，也不是峰值内存、温升或手势流畅度数据。

## 合成业务口述回归

30 条固定口述，每条使用三种 Edge TTS 声音，共 90 条，明确标为合成。包括炸鸡/五十与十五、多个金额、退款/转账、日期、否定、更正、提醒与健身等句型。`synthetic/manifest.json` 保存文本、声音及音频指纹。

| 模型 | 关键词字段 | 数值字段 | 关键词及数值均正确的完整口述 |
| --- | ---: | ---: | ---: |
| Zipformer 14M | 200 / 219 | 108 / 126，额外数值 0 | 66 / 90 |
| SenseVoiceSmall 2024 | 218 / 219 | 126 / 126，额外数值 0 | 89 / 90 |
| Paraformer 2023 | 216 / 219 | 126 / 126，额外数值 0 | 87 / 90 |
| SenseVoiceSmall 2025 | 217 / 219 | 126 / 126，额外数值 0 | 88 / 90 |

字段评分用相同规则处理参考与识别：忽略“记一下”“一共”里的非金额数字；“两块五”与“2.5块”等价；数值按出现顺序比较。数值差异、否定和更正关键词不忽略。旧版合成报告保留了早期“记一下”计数方式，当前规则及分子分母以 `rescore.py` / `rescored.json` 为准，不改任何原始假设文本。

选用模型的唯一关键词错误为 Yunxi 声音将“简洁自然的回答”识别成“简介自然的回答”，仍保留为失败。合成字段 344/345 正确和完整口述 89/90 正确是不同指标；不能据此宣称真人业务字段已达 99%，黄金真人集仍待录制验证。

用户原话“帮我记一下今天吃了炸鸡五十块钱”在三种合成声音中都保留了炸鸡、今天和 50 块钱，并作为三段 PCM16 WAV 的真实生产 JNI 回归。旧模型在这三段合成音频上也识别正确，因此不能把用户现场错误单独归因于模型。本版同时修复了采集循环：收音不等待模型推理或界面绘制，只在松手后解码完整录音。

## 无语音输入

直接让识别模型处理纯静音/随机噪声/DC 偏置时，可能输出“我。”。仅凭音量高低不足以阻止这种内容。生产解码前增加 Silero VAD，判断整段录音是否包含语音；通过后仍识别完整 PCM，不裁剪首尾、否定词和金额。

`vad-checks.json` 为真实检测器的六例检查；实际 App 解码类还在 JNI 测试中验证静音、随机噪声、DC 返回空文本，以及上述三段炸鸡/五十录音通过。它不代表所有环境噪声、背景人声、音乐都已被穷尽验证。

## 来源与复算

- [PolyAI/MInDS-14](https://huggingface.co/datasets/PolyAI/minds14)，CC BY 4.0；固定版本、文件和 SHA-256 见 `minds-source.json`。
- [Google/FLEURS](https://huggingface.co/datasets/google/fleurs)，[官方许可确认](https://huggingface.co/datasets/google/fleurs/discussions/2)，CC BY 4.0；版本和文件见 `fleurs-source.json`。转换分支未重复提供许可字段，许可依据以上官方说明。
- [SenseVoice](https://github.com/QwenAudio/SenseVoice)、[sherpa-onnx SenseVoice 接入](https://k2-fsa.github.io/sherpa/onnx/sense-voice/pretrained.html)；2024 模型固定 HF 提交 `2365baeacb507f821a0c8120fcee3d484dba7a07`。模型权重许可和代码许可分别随 App 收录。
- Paraformer / SenseVoice2025 对照模型及提交分别在 `paraformer2023.json` / `sensevoice2025.json`。未在本轮实际运行 whisper.cpp，不把项目调研写成运行成绩。
- [Silero VAD](https://github.com/snakers4/silero-vad)，MIT；具体模型 SHA-256 在 `tools/bootstrap_speech.py`，完整许可在 `android-app/licenses/Silero-VAD-MIT.txt`。

重新计分不需要音频或引擎：安装 `cn2an==0.5.23 opencc-python-reimplemented==0.1.7`，运行 `python rescore.py`。

重新识别需在单独临时目录复制本目录的 `download_assets.py`、`more_assets.py`、四份模型/数据来源 JSON 和 `core_speech.py`。前两脚本使用已存档的固定版本下载，运行 `tools/assess_speech.py --cache <临时目录> --output <新报告目录> --dataset minds --models zipformer,sensevoice,paraformer,sensevoice2025`，再将 dataset 改为 fleurs。默认每集 120 条、固定种子；评测前重新验证全部模型与数据 SHA-256。不要在存档目录生成新报告覆盖原始证据。

识别依赖：`sherpa-onnx==2.0.1 soundfile==0.13.1 pyarrow==21.0.0`；合成额外使用 `edge-tts==7.3.1 scipy==1.17.0` 和上述评分依赖。合成服务可能更新声音，原有音频指纹与转写仍是本轮证据；只将三段核心 WAV 文本编码作为源码测试资源，发布 APK 不包含测试音频。
