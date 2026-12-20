package io.ocwatch.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.wear.compose.material3.Icon
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.animation.core.*
import io.ocwatch.app.net.Api
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import androidx.compose.ui.platform.LocalView

internal sealed interface VoiceHint {
    data object None : VoiceHint
    data object Cancelled : VoiceHint
    data object Recording : VoiceHint
    data class Elapsed(val seconds: Int) : VoiceHint
    data object BacklogStopped : VoiceHint
    data object Tail : VoiceHint
    data object BacklogDone : VoiceHint
    data object NoSpeech : VoiceHint
    data object AsrInterrupted : VoiceHint
    data object CaptureInterrupted : VoiceHint
    data object MicPermission : VoiceHint

    fun text(lang: String): String = when (this) {
        None -> ""
        Cancelled -> tr(lang, "Recording cancelled", "已取消录音")
        Recording -> tr(lang, "Tap stop · hold cancel", "点停 · 长按取消")
        is Elapsed -> tr(lang, "%02d:%02d · Hold to cancel", "%02d:%02d · 长按取消").format(seconds / 60, seconds % 60)
        BacklogStopped -> tr(lang, "Recognition behind; stopped", "识别积压，已停录")
        Tail -> tr(lang, "Finishing the last part…", "正在整理尾段…")
        BacklogDone -> tr(lang, "Backlog processed, please record again", "积压已处理，请重新录音")
        NoSpeech -> tr(lang, "Didn't catch that, try again", "没有听清，请重试")
        AsrInterrupted -> tr(lang, "Recognition interrupted; draft kept", "识别中断，已保留草稿")
        CaptureInterrupted -> tr(lang, "Recording interrupted, try again", "录音中断，请重试")
        MicPermission -> tr(lang, "Microphone permission needed", "需要麦克风权限")
    }
}

/** Chinese characters and English/number words count as one unit each, for typing-speed comparison. */
internal fun speechUnits(text: String): Int {
    var units = 0
    var inWord = false
    for (ch in text) {
        when {
            ch.isWhitespace() || !ch.isLetterOrDigit() -> inWord = false
            ch.code >= 0x2E80 -> { units++; inWord = false }
            else -> if (!inWord) { units++; inWord = true }
        }
    }
    return units
}

internal class Dictation {
    var active by mutableStateOf(false)
    var hint by mutableStateOf<VoiceHint>(VoiceHint.None)
    var recording by mutableStateOf(false)
    /** Units recognised from this dictation and how long the microphone listened, for the speed badge. */
    var spokenChars by mutableStateOf(0)
    var speakingMs by mutableStateOf(0L)
    var discard = false
    var job: Job? = null
    @Volatile var finish = false
}

@android.annotation.SuppressLint("MissingPermission") // Checked immediately before launching capture.
private suspend fun capture(v: Dictation, parts: Channel<SpeechPart>) = withContext(Dispatchers.IO) {
    val mono = AudioFormat.CHANNEL_IN_MONO
    val pcm = AudioFormat.ENCODING_PCM_16BIT
    val min = AudioRecord.getMinBufferSize(16000, mono, pcm)
    check(min > 0)
    val mic = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000, mono, pcm, maxOf(min, 6400))
    try {
        mic.startRecording()
        check(mic.recordingState == AudioRecord.RECORDSTATE_RECORDING)
        val frame = ByteArray(1600)
        val windows = SpeechWindows { part ->
            if (!parts.trySend(part).isSuccess) {
                v.finish = true
                mic.stop()
                throw BacklogFull(part)
            }
        }
        while (!v.finish) {
            ensureActive()
            val count = mic.read(frame, 0, frame.size)
            check(count > 0)
            windows.feed(frame, count)
        }
        windows.finish()
    } finally {
        mic.release()
    }
}

private class BacklogFull(val last: SpeechPart) : Exception()

@Composable
internal fun VoiceKey(v: Dictation, modifier: Modifier, disabled: Boolean, api: Api, onBegin: () -> Unit, rollback: () -> Unit, insert: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val owner = LocalLifecycleOwner.current
    val permission = Manifest.permission.RECORD_AUDIO
    val view = LocalView.current
    DisposableEffect(view, v.active) {
        val before = view.keepScreenOn
        if (v.active) view.keepScreenOn = true
        onDispose { if (!before) view.keepScreenOn = false }
    }
    DisposableEffect(owner, v) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) v.job?.cancel()
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer); v.job?.cancel() }
    }
    fun begin() {
        if (disabled || v.active || !owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        val previousUnits = v.spokenChars
        val previousMs = v.speakingMs
        v.discard = false
        onBegin()
        v.job = scope.launch {
            v.active = true
            v.finish = false
            v.recording = true
            v.hint = VoiceHint.Recording
            v.spokenChars = 0
            v.speakingMs = 0
            val started = android.os.SystemClock.elapsedRealtime()
            try {
                val parts = Channel<SpeechPart>(16)
                var tail = ""
                var overloaded = false
                coroutineScope {
                    launch {
                        try { capture(v, parts) }
                        catch (e: BacklogFull) {
                            overloaded = true
                            v.recording = false
                            v.hint = VoiceHint.BacklogStopped
                            parts.send(e.last)
                        } finally {
                            v.speakingMs = (android.os.SystemClock.elapsedRealtime() - started).coerceAtLeast(0L)
                            parts.close()
                            v.recording = false
                            if (!overloaded) v.hint = VoiceHint.Tail
                        }
                    }
                    for (part in parts) {
                        val words = api.postBytes("/watch/asr", part.audio).decodeToString().trim()
                        ensureActive()
                        val add = speechSuffix(tail, words, part.overlaps)
                        if (add.isNotBlank()) {
                            insert(add)
                            v.spokenChars += speechUnits(add)
                            tail = (tail + add).takeLast(60)
                        }
                    }
                }
                v.hint = when {
                    overloaded -> VoiceHint.BacklogDone
                    tail.isEmpty() -> VoiceHint.NoSpeech
                    else -> VoiceHint.None
                }
            } catch (e: CancellationException) {
                v.hint = VoiceHint.None; throw e
            } catch (_: java.io.IOException) {
                v.hint = VoiceHint.AsrInterrupted
            } catch (_: Exception) {
                v.hint = VoiceHint.CaptureInterrupted
            } finally {
                v.recording = false
                if (v.discard) {
                    v.hint = VoiceHint.Cancelled
                    v.spokenChars = previousUnits
                    v.speakingMs = previousMs
                }
                v.active = false
            }
        }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) begin() else v.hint = VoiceHint.MicPermission
    }
    val tint = when {
        disabled -> T.c.faint
        v.recording -> T.c.red
        else -> T.c.accent
    }
    val label = when {
        v.recording -> tr("Stop recording", "结束录音")
        v.active -> tr("Recognizing", "正在识别")
        else -> tr("Start voice input", "开始语音输入")
    }
    val restore by rememberUpdatedState(rollback)
    val cancelRecording: () -> Unit = remember(v) {
        {
            if (v.active && !v.discard) {
                v.discard = true
                v.finish = true
                v.job?.cancel()
                restore()
                v.hint = VoiceHint.Cancelled
            }
        }
    }
    Box(modifier.size(48.dp).clip(CircleShape)
        .semantics { contentDescription = label }
        .combinedClickable(
            enabled = !disabled,
            onLongClickLabel = tr("Cancel recording", "取消录音"),
            onLongClick = if (v.active) cancelRecording else null,
        ) {
            when {
                v.recording -> v.finish = true
                v.active -> Unit
                ctx.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED -> begin()
                else -> ask.launch(permission)
            }
        }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(34.dp).background(tint.copy(alpha = .12f), CircleShape), contentAlignment = Alignment.Center) {
            when {
                v.recording -> {
                    LaunchedEffect(v) {
                        val start = android.os.SystemClock.elapsedRealtime()
                        while (v.recording) {
                            delay(1000)
                            if (!v.recording) break
                            val ms = android.os.SystemClock.elapsedRealtime() - start
                            v.speakingMs = ms
                            v.hint = VoiceHint.Elapsed((ms / 1000).toInt())
                        }
                    }
                    Canvas(Modifier.size(32.dp)) {
                        val ring = Stroke(2.dp.toPx(), cap = StrokeCap.Round)
                        drawCircle(tint.copy(alpha = .65f), style = ring)
                        val half = 5.dp.toPx()
                        drawRoundRect(tint, center - Offset(half, half), Size(2 * half, 2 * half), CornerRadius(2.dp.toPx()))
                    }
                }
                v.active -> {
                    val angle = rememberInfiniteTransition(label = "识别").animateFloat(
                        0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "转动")
                    Canvas(Modifier.size(17.dp)) {
                        drawArc(tint, angle.value, 240f, false, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
                    }
                }
                else -> Icon(Ic.Mic, null, Modifier.size(22.dp), tint = tint)
            }
        }
    }
}
