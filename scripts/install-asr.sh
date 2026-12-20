#!/usr/bin/env bash
# Run as the account that starts the gateway, outside the checkout.
set -euo pipefail
base="$HOME/.local/share/ocw-asr"
name=sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25
url=https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models
mkdir -p "$base"
work=$(mktemp -d "$base/.download.XXXXXXXX")
trap 'rm -rf "$work"' EXIT
cd "$work"
if [[ ! -d "$base/$name" ]]; then
  curl -fL --retry 3 -o model.tar.bz2 "$url/$name.tar.bz2"
  echo '393f8a14e2f5fb96746aaab342997a40641001fbd5bf9592a080a8329178ee96  model.tar.bz2' | sha256sum -c -
  tar --no-same-owner -xjf model.tar.bz2
  mv "$name" "$base/"
fi
curl -fL --retry 3 -o silero_vad.onnx "$url/silero_vad.onnx"
echo '9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6  silero_vad.onnx' | sha256sum -c -
mv silero_vad.onnx "$base/"
/usr/bin/python3 -m pip install --target "$base/python" --upgrade numpy==2.2.6 sherpa-onnx==2.0.4
