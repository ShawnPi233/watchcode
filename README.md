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
- 工作台（Workbench）顶部就是当前电脑：点一行进入「Another PC」，列出 tailnet 上的机器并探测网关，选中即切换，不必再进设置。
- 同一行下方可远程锁定或关闭电脑。锁屏一步完成；关机先在手表上确认，再交给系统逐个询问未保存的程序。

## 工作台的电脑与电源

| 想做的事 | 手表上的位置 |
| :--- | :--- |
| 换一台电脑 | 工作台 →「另一台电脑」→ 选列表中的机器（显示「网关就绪」才可点） |
| 让电脑上的 OpenCode 自动就绪 | 设置 →「自动启动 OpenCode」（默认开）：连上电脑时发现它没在运行，就在那台电脑上启动并等着接上 |
| 锁定电脑屏幕 | 工作台 →「锁定」 |
| 唤醒已锁定的电脑 | 锁屏后原按钮变为「解锁」→ 唤醒到登录界面 |
| 关闭电脑 | 工作台 →「关机」→ 确认页 |

这一步对应网关的 `POST /watch/opencode {action:"start"}`：以你本人的身份执行 `opencode serve --service`（与桌面启动方式相同，端口和密码写进 `service.json`，网关随后照常找到它），并等它第一次应答后才报告结果。已经在运行时不会重复启动；没装 OpenCode 的电脑返回「未安装」。工作台不再有这个按钮——OpenCode 在跑时，只在其列表最下面用一行淡字写出版本；手表每分钟最多自动尝试一次，设置关掉后完全不动它。日志在 `~/.local/state/opencode-watch/opencode-serve.log`。OpenCode 装在别处用 `OCW_OPENCODE_BIN` 指定；它的端口或注册文件不在默认位置时，用 `OCW_OPENCODE_PORT`、`OCW_OPENCODE_REG`（空值表示不读注册文件）告诉网关去哪找。

电源按钮只在这台电脑明确回答支持时出现，由网关的 `GET /watch/power` 决定：

- **Windows（WSL）** 使用 `rundll32.exe user32.dll,LockWorkStation` 与 `shutdown.exe /s /t 0`。两者都作用于调用者所在的 console 会话，也就是你正对着的那块屏；不需要管理员权限。锁屏状态由 `LogonUI` 进程判断，「解锁」通过 `SetThreadExecutionState` 唤醒到 Windows 登录界面，仍需在电脑上输入 PIN/密码。
- **macOS** 锁屏走 `CGSession -suspend`；macOS 15+ 已移除该程序，此时在锁屏设置把「屏幕保护程序开始或显示器关闭后需要密码」设为「立即」后改用 `pmset displaysleepnow`。关机走 `System Events` 的「关闭系统」，应用会被逐个询问是否保存。锁屏状态读取 `IOConsoleLocked`，「解锁」通过 `caffeinate -u` 唤醒到密码界面（macOS 不允许后台进程代输密码）。
- **Linux** 使用 `loginctl lock-sessions` 与 `systemctl poweroff`，是否允许由 polkit 决定。锁屏状态读取当前活跃会话的 `LockedHint`，「解锁」尝试 `loginctl unlock-session(s)`（同样由 polkit 决定）。

Windows 上刻意不用带倒计时的关机：`/t` 大于 0 会隐式开启 `/f`，程序来不及询问保存。确认这一步放在手表自己的确认页。

**每台电脑都要更新网关。** 电源接口随网关一起发布：电脑上的网关比手表 APK 旧时，工作台仍显示这两个按钮，下面会写「Not confirmed by this PC」，点按时提示更新。更新电脑端：

```bash
cd watchcode && git pull && scripts/install-pc.sh --in-place --no-games
```

（`--in-place` 让网关直接从这份 checkout 运行；不加则装到 `$XDG_DATA_HOME/opencode-watch/app`，同样需要先 `git pull`。）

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
