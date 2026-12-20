# WatchCode — Agent 安装指南 / Installation runbook

Work from the repository root. Follow [INSTALL](docs/INSTALL.md) for the full toolchain and [ASR](docs/ASR.md) for model checks. Report missing dependencies and the last verified step in the user's language.

## 1. Inspect before changing anything

```bash
git status --short
scripts/install-pc.sh --check
tailscale status
curl -fsS --max-time 5 http://127.0.0.1:29380/watch/hello
adb devices -l
```

An absent gateway is expected on first install. Identify any existing listener, checkout, startup wrapper and user account before upgrading. Keep existing pairings and model symlinks. Do not overwrite a working deployment or start a second gateway. Never commit keys, personal paths, recordings or weights.

## 2. Host

Use the account running OpenCode. Verify Bun, OpenCode service, Tailscale and user systemd. For a new Linux installation review `scripts/install-pc.sh --dry-run --no-games`, then run `scripts/install-pc.sh --no-games`. Use `--in-place` only when the checkout should stay the runtime source. For WSL without user systemd use `--no-enable` and the existing supervisor; for a foreground check run `(cd gateway && bun src/main.ts)` only if port 29380 is free. Have the user complete account sign-in and pairing locally.

For dictation check `realpath ~/.local/share/ocw-asr` before downloading. If missing, install prerequisites from docs/ASR.md and run `scripts/install-asr.sh`. Run the silence check in that guide. Verify the hello endpoint again and verify the watch can actually connect.

## 3. Wear OS debug app

Set up the SDK, NDK, JDK and Go versions in section 7 of INSTALL. Use `source env.sh` only if its paths match this host. Fetch missing build dependencies:

```bash
mkdir -p wear/app/libs
(cd tsnode && gomobile bind -target=android/arm,android/arm64,android/amd64 -androidapi 30 -ldflags='-s -w' -o ../wear/app/libs/tsnode.aar .)
scripts/fetch-moonlight.sh
```

Use the paired device serial and ABI, not a remembered transport ID. Ask the user to enable wireless debugging and complete `adb pair` if needed.

```bash
: "${SERIAL:?Set SERIAL from adb devices -l}"
ABI=$(adb -s "$SERIAL" shell getprop ro.product.cpu.abi | tr -d '\r')
(cd wear && ./gradlew :app:assembleDebug -Pandroid.injected.build.abi="$ABI")
APK=$(find wear/app/build -name "app-$ABI-debug.apk" -print -quit)
test -s "$APK" && adb -s "$SERIAL" install -t -r "$APK"
adb -s "$SERIAL" shell dumpsys package io.ocwatch.app.voice | grep lastUpdateTime
```

On signature mismatch, stop rather than uninstalling user data. The release installer targets a different package.

## 4. Acceptance

Confirm the paired app opens, selected model is visible, and the microphone permission is granted by the wearer. With a disposable draft, test tap-to-stop, then long-press cancellation after one chunk has appeared. Verify the old text and selection return and no late response changes them. Do not send a message. Report separately what was built, installed and verified on the watch.
