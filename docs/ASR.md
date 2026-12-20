# 在网关电脑上安装语音识别

所有依赖都在电脑端。以运行网关的同一 Linux 用户执行。需要 `/usr/bin/python3`（建议 3.11 或 3.12）、pip、curl、tar、bzip2、sha256sum。Ubuntu 可安装 `python3-pip curl bzip2`。建议预留 4 GB 磁盘。模型及依赖遵循各自的许可条款。

## 推荐安装

在仓库根目录运行 `scripts/install-asr.sh`。脚本从 [sherpa-onnx 发布页](https://github.com/k2-fsa/sherpa-onnx/releases/tag/asr-models) 获取两个文件并校验 SHA-256。模型压缩包约 838 MiB，已存在的同名模型目录会跳过。若校验失败，请先核对发布文件和脚本中的校验值。

## 手动安装

- [Qwen3-ASR 0.6B INT8 模型包](https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25.tar.bz2)
- [Silero VAD](https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx)

将下载文件置于 `~/Downloads`，对照脚本核对 `sha256sum`，再执行：

```bash
base="$HOME/.local/share/ocw-asr"
mkdir -p "$base"
tar -xjf ~/Downloads/sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25.tar.bz2 -C "$base"
cp ~/Downloads/silero_vad.onnx "$base/"
/usr/bin/python3 -m pip install --target "$base/python" numpy==2.2.6 sherpa-onnx==2.0.4
```

模型目录应直接包含 `conv_frontend.onnx`、`encoder.int8.onnx`、`decoder.int8.onnx`、`tokenizer/`。网关以隔离模式启动 Python，仅装到其他虚拟环境不会生效。

## 验证

从仓库根目录发送 1 秒静音给本地工作进程，预期最后一行是 `""`。此检查验证进程与模型加载，不代表语音准确率。

```bash
/usr/bin/python3 -c 'import sys;sys.stdout.buffer.write((32000).to_bytes(4,"little")+bytes(32000))' | /usr/bin/python3 -I gateway/src/asr.py
```

再从已配对手表录一小段话，确认草稿回填。首次请求要加载模型。`429` 表示正忙，`503` 检查依赖、用户目录和超时。若替换了文件，等旧工作进程空闲退出再试。网关在 Python 前还会过滤峰值低于 99 的 PCM16 音频，极轻的声音可能直接返回空。
