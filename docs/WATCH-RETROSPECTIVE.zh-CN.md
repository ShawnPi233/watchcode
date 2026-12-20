# OpenCode Watch 语音测试版｜开发复盘与复用手册

更新：2026-12-20 · 基线 1.6.15 · Samsung SM-L305N / Wear OS · 432 × 432

测试包 `io.ocwatch.app.voice`，原版 `io.ocwatch.app`。项目根目录 `<checkout>`。下文的 Kotlin 文件默认位于 `wear/app/src/main/java/io/ocwatch/app/ui/`。本文是本轮实现快照，后续升级先对照实际源码。

## 1. 下次遇到问题，先查这里

| 现象 | 优先检查 | 如何判定 |
|---|---|---|
| 改完手表没变化 | 包名、设备、安装时间 | 编译成功不代表安装成功；核对 `lastUpdateTime`，不要只看版本号 |
| 正文能滑，摸表圈不动 | 旋转焦点和 `rotaryScrollable` | 单独发送 `rotaryencoder` 事件，对比首行文字 |
| 进度条动了，正文没动 | `DraftEditor.turnBy`、正文实际行高和可视高度 | 以正文编号为准，不以动画或震动为准 |
| 正文拖动没震动 | 竖滑与沿圈转动是两条路径 | 分开测试，按手表时间筛选本次 `TOUCH` 记录 |
| 松手就弹键盘或按钮 | `ACTION_UP`、`dragged`、`reading` | 松手等待 3 秒仍全屏，轻点一次只恢复按钮 |
| 能选中但不能改范围 | 手柄命中、触摸拦截、选区回写 | 先只移左端，再只移右端，检查文字范围 |
| 连接页一直转圈 | 电脑网关、Tailscale、手表网络 | 本机 `/watch/hello` 成功只证明本地服务可用 |
| 语音为空、漏字 | 录音生命周期、分段、VAD、解码、拼接 | 用同一份有参考文本的音频逐层对照，见第 4 节 |
| 模型要翻很久 | 当前选择来源、供应商和模型 ID、筛选条件 | 草稿覆盖优先；当前项只出现一次 |

## 2. 最值得复用的案例：三星表圈

**误判经过**：最初复用了上下文用量环 `Bezel`，随后换成阅读位置环 `ReadingRing`，最终按「更多」页面改用右侧 `ScrollIndicator`。后三者都涉及显示；画出进度或看到震动，不能证明系统表圈事件已经送到正文。

**原版调用链**：`Compose.kt` 的更多页 → `Components.kt / ListScreen` → Wear `TransformingLazyColumn`。项目显式挂了 `turnToScroll`；列表库内部还调用 `requestFocusOnHierarchyActive`、`RotaryScrollableDefaults.behavior`、`rotaryScrollable`。查项目源码时只搜显式手势，会漏掉库的默认行为。

| 输入 | 编辑页接收方式 | 单独验证 |
|---|---|---|
| 正文上下滑 | 原生 `DraftEditor`；父层观察竖滑并提供触感 | 手指从正文中央起滑，检查文字、键盘、触感 |
| 正文外上下滑 | 全屏 `scrollable` | 从右上、底部等空白区起滑 |
| 沿圆周切向拖动 | `turnToScroll`，按角度计算位移和惯性 | 顺逆时针都试，注意左侧返回区和顶部系统手势 |
| 系统表圈旋转 | 旋转焦点 + `rotaryScrollable` | 用系统旋转事件，再由佩戴者实际转动表圈 |

编辑页的外层手势共用 `turnState` → `DraftEditor.turnBy` → `scrollTo`。实际可滚距离取排版高度减可视高度，最小为零。`onScrollChanged` 和尺寸变化回报位置与可视比例，右侧指示条镜像正文状态。**不要让指示条自身的位置反过来成为正文位置的唯一依据。**

### 回归实验（已验证）

使用 `000` 至 `109` 的编号文本，每次从相同位置开始。以下为 Windows PowerShell 示例，先按第 6 节选定设备，确保测试版已进入编辑页且没有需要保留的草稿。

```powershell
$text = (0..109 | ForEach-Object { '{0:D3}' -f $_ }) -join ' '
.\adb.exe -t $tid shell "am start -W -n io.ocwatch.app.voice/io.ocwatch.app.MainActivity --es ocw_route compose --es ocw_arg '$text'"
# 确认编号正文可见；每条执行后停一下，记录首行。
.\adb.exe -t $tid shell input rotaryencoder scroll --axis SCROLL,5
.\adb.exe -t $tid shell input rotaryencoder scroll --axis SCROLL,5
.\adb.exe -t $tid shell input rotaryencoder scroll --axis SCROLL,-4
```

旧版首行 `090 → 090 → 090 → 090`；接入系统旋转后 `090 → 070 → 000 → 060`。用户随后确认实际表圈可用。不同字体、屏幕和惯性会改变行号，验收看方向、连续移动和反向可恢复。`input swipe` 只能验证触屏路径。

震动测试：先记录 `adb shell date +%T.%3N`，静止对照，再做一次手势并记录结束时间；用 `adb shell dumpsys vibrator_manager` 筛选该时间窗和测试包。历史总条数会误导。本轮静止无新增，正文上下及右侧沿圈各 800 ms 的测试每次有两条已完成反馈。次数不是固定规格，强弱仍需佩戴实测。

## 3. 编辑与模型选择：保留最终交互约定

- `Compose.kt`、`DraftEditor.kt`、`Root.kt`：拖动隐藏提示和两排按钮，松手保持阅读；第一次轻点恢复按钮，再点正文编辑。旧的 320 ms 自动恢复已废弃。编辑页隐藏顶部时钟。键盘弹出时返回先收键盘，再返回才离页。
- 普通模式：清空需确认，录音只回填，发送由用户触发；第二行是纯图标「更多」与语速倍率。新增文案支持英文、中文，默认英文。倍率 = `units × 60000 / speakingMs / 15`，汉字逐字计，英文或数字按词计；曾实测 `6.9×`。这是相对输入速度，不是播放速度。
- 长按选词：系统未产生选区时用 `BreakIterator` 兜底。橙色左右手柄独立拖动，命中后避免父级抢事件。已实测 `two → one two → one two three`。选区工具为剪切、语音、键盘、删除。输入法缓存旧光标时检查 `restartInput`、`updateSelection` 及延迟光标同步。
- 语音替换：录音开始保存 `TextFieldValue`，第一段有效文字替换选区，后续追加；空结果保留原文。测试时分别核对前缀、替换段、后缀和光标，确认未发送。键盘测试曾验证替换范围，仍应核对实际输入字符是否一致。
- `Pickers.kt / ModelsScreen`：草稿指定的模型优先，否则读取对应会话。按 `providerID + id` 匹配，当前项放在搜索框前，副标题显示强度和供应商；从原分组移除。筛选不匹配时不强行置顶。`VariantsScreen` 把默认值与可用强度去重，当前值排第一，其余保留相对顺序。仅改变显示顺序，不改变选择。

## 4. 语音链路与漏字排查

`VoiceKey.kt` 录音 → `SpeechWindows.kt` 分段 → `/watch/asr` → `gateway/src/asr.ts` 管理 Python 子进程 → `gateway/src/asr.py` 增益、Silero VAD、Qwen3-ASR 0.6B INT8 → `speechSuffix` 去重 → 编辑框。

| 环节 | 旧值或故障 | 当前配置 |
|---|---|---|
| 手表采集 | 低音量整段可能被丢弃 | 16 kHz 单声道 PCM16LE；非零能量段可提交，停顿判定仍有独立阈值 |
| 分段 | 静音 400 ms 即可切分 | 满 4 秒后优先在 700 ms 停顿切；10 秒强切，复用末尾 0.8 秒；无固定总时长上限，积压仍可能停止 |
| VAD | 阈值 0.35，最短语音 150 ms，前后各留 160 ms | 0.25、90 ms、450 ms；最短静音 250 ms；低音量增益上限 12 倍 |
| 段内停顿 | 分段拼接时只留 80 ms | 只裁首尾，保留首末语音之间的原声，纯静音返回空 |
| 模型进程 | 冷启动比热启动慢 | 懒加载、单并发、忙时 429；首次使用后空闲 5 分钟卸载，再次使用后 15 分钟 |

**漏字定位顺序**

1. 先区分「完全没有回填」和「中间缺词」。曾遇到离腕息屏引起 `ON_STOP` 取消识别，保持亮屏后恢复。检查录音权限、请求状态、积压和超时。
2. 用同一段带参考稿的测试音频，覆盖轻声、停顿、连续快语和重复短语。分别对照原音、VAD 输出、每段解码文本、最终拼接文本。原音缺失先查采集；只在裁剪后缺失再调 VAD；分段都正确而拼接缺词则查 `speechSuffix` 的重叠匹配。
3. 本轮低音量样本旧版为空，新版有输出；纯静音都为空。**有字不等于识别正确**，仍需用人工参考稿比较漏字、错字及噪声误识别。改 `asr.py` 后确认常驻旧进程已空闲退出并重新加载。

## 5. 连接故障：分开看调试与业务网络

- **安装通道**：Windows 无线 ADB。手表与电脑使用同一 Wi-Fi，打开无线调试。设备列表为空时从手表获取当前连接端口；配对端口与连接端口不同。切网后不要沿用旧 IP、端口或 transport ID。若 mDNS 与 IP 同时列出同一块表，按 `-t` 指定一条在线连接。
- **业务通道**：手表 → Tailscale → WSL 网关 → OpenCode。手表业务在线不代表 ADB 已连；安装成功也不代表业务网络通。曾因切网后 Tailscale 长时间没收到网络映射而卡在连接页，也遇到过进程未运行。
- 自启动请参照 [安装指南](INSTALL.md) 的用户服务章节。个人 WSL 启动脚本不随仓库分发。

WSL 检查顺序：

```bash
tailscale status
curl --max-time 5 http://127.0.0.1:29380/watch/hello
ss -ltnp | grep 29380
tail -n 20 /tmp/opencode-watch-gateway.log
# 服务未启动时执行，再复查 Tailscale 与网关监听地址
scripts/install-pc.sh --check
```

## 6. 构建、安装与复测（示例路径需替换）

WSL 构建当前手表使用的测试包；仅在构建成功后复制：

```bash
cd wear
ANDROID_HOME=/opt/android-sdk ./gradlew :app:assembleDebug -Pandroid.injected.build.abi=armeabi-v7a --console=plain && \
  cp app/build/intermediates/apk/debug/app-armeabi-v7a-debug.apk "${APK_DEST:-../ocw-voice.apk}"
```

Windows PowerShell 安装：

```powershell
Set-Location $HOME\wear-tools\platform-tools
.\adb.exe devices -l
.\adb.exe mdns services
# 未列出已配对的表时，用无线调试页的实际地址连接，再查 devices -l
# .\adb.exe connect <IP:连接端口>
$tid = Read-Host '输入本次手表的 transport_id'
.\adb.exe -t $tid install -t -r ..\ocw-voice.apk
.\adb.exe -t $tid shell dumpsys package io.ocwatch.app.voice | Select-String 'versionName|lastUpdateTime'
```

复测前确认前台确实为测试版编辑页。曾在连接页执行顶部滑动，误开系统面板，整组结果无效。如果临时改了常亮和息屏时间，先记录原值，结束后恢复；本轮已恢复为 60000 ms 和 `stayon false`。

## 7. 下一轮验收与记录模板

- [ ] 模型与强度置顶：已构建安装，待逐页核对会话、草稿、默认强度、同名不同供应商、筛选清除后无重复。
- [ ] 编辑：手柄跨行、剪切后粘贴、键盘字符一致、语音多段替换、静音保留原文。
- [ ] 识别：用带参考稿的长录音复测，分别记录错误发生在采集、裁剪、解码还是拼接。
- [ ] 每次改动滚动或焦点后，重跑正文、边缘、系统旋转、打开键盘再关闭后的旋转，以及佩戴手感测试。

```text
日期 / 构建标识 / 安装时间：
设备 / 系统 / 网络 / 前台页面：
复现输入（触屏、旋转、录音样本等）：
预期 / 实际 / 对照组：
根因和证据 / 尚未证实的猜测：
改动文件和参数 / 回退方式：
复测结果 / 未覆盖项 / 临时设置是否恢复：
```

**后续独立项目**：语音记录应用仅完成 P0 范围确认，尚未实现。计划仅充电且连接 Wi-Fi 时常驻，电脑识别后保留文本和时间戳。待办提取与 Agent 指令属于后续阶段，不能视作当前测试版能力。
