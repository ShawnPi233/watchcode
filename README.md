<img src="design/watchcode.svg" width="104" alt="WatchCode">

# WatchCode

**简体中文** · [English](README.en.md) · [Agent 安装指南](AGENTS.md)

用 Wear OS 手表给电脑上的 OpenCode 写消息：语音识别在自己的电脑上完成，结果先进入草稿，确认后再发送。

本项目是 [wjxssb/watch · OpenCode Watch v1.6.15](https://github.com/wjxssb/watch/tree/v1.6.15) 的独立源码 fork，保留上游版权、[原始说明](UPSTREAM.md) 和 [GPL-3.0 许可证](LICENSE)。本仓库维护语音输入与手表交互改动。

## 手表上的语音输入

| 录音中 · 长按取消 | 检查草稿 · 确认后发送 | 选中单词 · 语音替换 |
| :---: | :---: | :---: |
| <img src="docs/screenshots/voice-record.png" width="230" alt="录音中 · 长按取消"> | <img src="docs/screenshots/voice-draft.png" width="230" alt="检查草稿 · 确认后发送"> | <img src="docs/screenshots/voice-select.png" width="230" alt="选中单词 · 语音替换"> |

真机截图使用预填测试句 `Review the login tests.`。选中 `login` 后，点麦克风说出新词即可替换。

## 改动

- 手表分段录音，电脑端 sherpa-onnx + Qwen3-ASR INT8 和 Silero VAD，强制切段时重叠去重。模型按需加载，空闲卸载。
- 原生编辑框、长按选择及双手柄、剪切、键盘或语音替换。滑动进入全屏阅读，轻点恢复按钮，支持 Wear OS 表圈旋转与触感反馈。
- 语速倍率、清空确认、部分新增界面中英切换；当前模型与思考强度置顶。

## 安装

依赖 Linux 电脑、Bun、可用的 OpenCode 服务、Tailscale 与 Wear OS 手表。工具链版本、配对和上游可选串流功能见[完整安装指南](docs/INSTALL.md)。

```bash
git clone https://github.com/ShawnPi233/watchcode.git
cd watchcode
scripts/install-pc.sh --check
# 先阅读安装指南；下面会安装当前用户的网关和服务
scripts/install-pc.sh --no-games
# 可选：语音识别模型与 Python 依赖，仅下载到电脑用户目录
scripts/install-asr.sh
```

[模型直链、手动安装及验证](docs/ASR.md)。仓库不含权重、APK 或本机配置。语音会经配对网关传给电脑；识别文本只有在发送后才进入对话。短句、噪声、重叠去重和息屏可能影响结果。

### 手表端

先按 [安装指南第 7 节](docs/INSTALL.md#7-从源码构建) 配置 SDK、NDK、Go、gomobile，构建 `tsnode.aar` 并拉取 Moonlight 依赖。随后从项目根目录运行：

```bash
(cd wear && ./gradlew :app:assembleDebug -Pandroid.injected.build.abi=armeabi-v7a)
APK=$(find wear/app/build -name 'app-armeabi-v7a-debug.apk' -print -quit)
adb install -t -r "$APK"
```

按手表 ABI 调整命令。debug 包名 `io.ocwatch.app.voice`，与原版共存。首次配对后授予麦克风权限，点麦克风开始录音。短按停止键保留转写，长按取消本轮录音并恢复录音前的草稿和选区。等待识别时也可长按取消。不要用上游 release 包替代此构建。

## 维护

[交互复盘、排错及回归清单](docs/WATCH-RETROSPECTIVE.zh-CN.md) · [上游测试命令](UPSTREAM.md)。克隆后运行 `git config core.hooksPath .githooks` 启用单文件 1 MiB 提交上限。模型、凭据、录音和构建产物不要提交。
