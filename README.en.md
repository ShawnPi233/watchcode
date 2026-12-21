<img src="design/watchcode.svg" width="104" alt="WatchCode">

# WatchCode

[简体中文](README.md) · **English** · [Agent installation guide](AGENTS.md)

Dictate messages to OpenCode from a Wear OS watch. Your paired computer transcribes the audio. Review the draft and send it when ready.

WatchCode is an independent source fork of [wjxssb/watch · OpenCode Watch v1.6.15](https://github.com/wjxssb/watch/tree/v1.6.15). See the [upstream documentation](UPSTREAM.md) and [GPL-3.0 license](LICENSE).

## Voice input on the watch

| Recording · hold to cancel | Review before sending | Select a word to replace |
| :---: | :---: | :---: |
| <img src="docs/screenshots/voice-record.png" width="230" alt="Recording · hold to cancel"> | <img src="docs/screenshots/voice-draft.png" width="230" alt="Review before sending"> | <img src="docs/screenshots/voice-select.png" width="230" alt="Select a word to replace"> |

These watch screenshots use the prefilled sample `Review the login tests.` Select `login`, then tap the microphone and dictate a replacement.

## On the watch

- Tap the microphone to start. Tap stop to keep the transcript. **Hold stop to cancel** and restore the previous draft and selection, including text replaced by earlier chunks. You can also hold while the final result is pending.
- Select text with a long press, adjust either handle, then cut, type or dictate a replacement. Scroll to read full screen; tap to restore controls. Rotary scrolling and haptic feedback are supported.
- The active model and thinking level appear first. New controls include English and Chinese labels, a speech speed indicator and confirmation before clearing text.
- The workbench opens on the current PC: one row lists the machines on the tailnet (each probed for its gateway) and switches to the one you pick, without a trip through Settings.
- Below it, two buttons power that PC: lock at once, shut down after a confirmation on the watch.

## The workbench's PC and power

| What you want | On the watch |
| :--- | :--- |
| Use another PC | Workbench → "Another PC" → pick a machine ("gateway ready" ones only) |
| Keep OpenCode ready on the PC | Settings → "Start OpenCode" (on by default): when it is not running as the watch connects, start it there and wait for it |
| Lock its screen | Workbench → "Lock" |
| Wake a locked PC | After locking, the same button becomes "Unlock" → wake to the sign-in screen |
| Shut it down | Workbench → "Shut down" → the confirmation page |

That is `POST /watch/opencode {action:"start"}` on the gateway: it runs `opencode serve --service` as you, the way the desktop would (port and password registered in `service.json`, which the gateway reads as usual), and answers only after the server has responded. Called while it runs, it reuses the live process. There is no button in the workbench any more: when OpenCode is up, the foot of that screen gives its version in one faint line, and the watch tries to start it at most once a minute (nothing at all with the setting off). A PC without OpenCode installed answers "not installed". The server's log is `~/.local/state/opencode-watch/opencode-serve.log`. Point `OCW_OPENCODE_BIN` at an OpenCode installed elsewhere, and `OCW_OPENCODE_PORT` / `OCW_OPENCODE_REG` at a port or registration file that are not where they usually are (an empty `OCW_OPENCODE_REG` reads no registration file).

The power buttons appear only when that PC says it can (`GET /watch/power` on the gateway):

- **Windows (WSL)** uses `rundll32.exe user32.dll,LockWorkStation` and `shutdown.exe /s /t 0`. Both act on the caller's console session — the screen in front of you — and need no administrator rights. Lock state comes from the `LogonUI` process; "Unlock" wakes the display with `SetThreadExecutionState` to the Windows sign-in screen, where the PIN/password is still entered on the PC.
- **macOS** locks with `CGSession -suspend`; macOS 15+ removed that helper, so with Lock Screen → Require password set to Immediately it falls back to `pmset displaysleepnow`. Shutdown goes through System Events' "shut down", so each app is asked to save. Lock state reads `IOConsoleLocked`; "Unlock" wakes to the password screen with `caffeinate -u` (macOS does not let a background process type the login password).
- **Linux** uses `loginctl lock-sessions` and `systemctl poweroff`; polkit decides whether the seat may. Lock state reads `LockedHint` of the active session; "Unlock" tries `loginctl unlock-session(s)` (again subject to polkit).

Windows deliberately gets no countdown: a `/t` above 0 turns `/f` on by itself and programs cannot ask about unsaved work. The deliberate step lives on the watch's own confirmation page.

**Update the gateway on every PC.** The power endpoint ships with the gateway: when a PC's gateway is older than the watch app, the workbench still offers both buttons, says "Not confirmed by this PC" under them, and a tap tells you to update. To update the PC side:

```bash
cd watchcode && git pull && scripts/install-pc.sh --in-place --no-games
```

(`--in-place` runs the gateway from that checkout; without it the app is copied to `$XDG_DATA_HOME/opencode-watch/app`, so pull first either way.)

## Install

Use a Linux host with Bun, a running OpenCode service, Tailscale and a Wear OS watch. Review the [installation notes](docs/INSTALL.md) before installing user services.

```bash
git clone https://github.com/ShawnPi233/watchcode.git
cd watchcode
scripts/install-pc.sh --check
scripts/install-pc.sh --no-games
# Optional voice input: download models and Python packages on the host
scripts/install-asr.sh
```

[ASR downloads and checks](docs/ASR.md). The repository excludes weights, APKs and personal configuration. The gateway loads Qwen3-ASR INT8 and Silero VAD on demand via sherpa-onnx. Overlapping chunks reduce boundary errors; quiet speech, noise and sleep interruptions can still affect results.

### Watch build

Follow [the toolchain and build steps](docs/INSTALL.md#7-从源码构建) for Android SDK/NDK, Go, gomobile, `tsnode.aar` and Moonlight. Adjust the ABI to your watch.

```bash
(cd wear && ./gradlew :app:assembleDebug -Pandroid.injected.build.abi=armeabi-v7a)
APK=$(find wear/app/build -name 'app-armeabi-v7a-debug.apk' -print -quit)
adb install -t -r "$APK"
```

Pair the debug app (`io.ocwatch.app.voice`) and grant microphone access. It can coexist with upstream's release build.

## Maintenance

[Regression notes](docs/WATCH-RETROSPECTIVE.zh-CN.md) · [Upstream tests](UPSTREAM.md). Enable the 1 MiB file guard with `git config core.hooksPath .githooks`. Keep credentials, recordings, models and build outputs local.
