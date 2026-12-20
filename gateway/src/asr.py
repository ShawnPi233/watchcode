"""One length-prefixed PCM16LE utterance in, one JSON line out."""
import json
from pathlib import Path
import sys

base = Path.home() / '.local/share/ocw-asr'
sys.path.insert(0, str(base / 'python'))
import numpy as np
import sherpa_onnx

model = base / 'sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25'
recognizer = sherpa_onnx.OfflineRecognizer.from_qwen3_asr(
    conv_frontend=str(model / 'conv_frontend.onnx'),
    encoder=str(model / 'encoder.int8.onnx'),
    decoder=str(model / 'decoder.int8.onnx'),
    tokenizer=str(model / 'tokenizer'), num_threads=6, max_new_tokens=192,
)

# Trim thinking pauses and leading/trailing silence before decoding.
SAMPLE_RATE = 16000
VAD_STEP = 512
PAD = int(0.45 * SAMPLE_RATE)

vad_config = None
try:
    vad_config = sherpa_onnx.VadModelConfig()
    vad_config.silero_vad.model = str(base / 'silero_vad.onnx')
    vad_config.silero_vad.threshold = 0.25
    vad_config.silero_vad.min_silence_duration = 0.25
    vad_config.silero_vad.min_speech_duration = 0.09
    vad_config.silero_vad.window_size = VAD_STEP
    vad_config.sample_rate = SAMPLE_RATE
    vad_config.num_threads = 1
except Exception:
    vad_config = None


def trim_silence(samples):
    """Trim only the outer edges of speech, or None when there is no speech."""
    if vad_config is None:
        return samples
    try:
        vad = sherpa_onnx.VoiceActivityDetector(vad_config, buffer_size_in_seconds=30)
        for i in range(0, len(samples) - VAD_STEP + 1, VAD_STEP):
            vad.accept_waveform(samples[i:i + VAD_STEP])
        tail = len(samples) % VAD_STEP
        if tail:
            frame = np.zeros(VAD_STEP, dtype=np.float32)
            frame[:tail] = samples[-tail:]
            vad.accept_waveform(frame)
        vad.flush()
        ranges = []
        while not vad.empty():
            segment = vad.front
            start = segment.start
            end = start + len(segment.samples)
            vad.pop()
            start = max(0, start - PAD)
            end = min(len(samples), end + PAD)
            if ranges and start <= ranges[-1][1]:
                ranges[-1][1] = max(ranges[-1][1], end)
            else:
                ranges.append([start, end])
        if not ranges:
            return None
        return samples[ranges[0][0]:ranges[-1][1]]
    except Exception:
        return samples


def decode(audio):
    samples = np.frombuffer(audio, dtype='<i2').astype(np.float32) / 32768
    peak = float(np.max(np.abs(samples)))
    if not peak:
        return ''
    samples *= min(12.0, max(1.0, 0.6 / peak))
    speech = trim_silence(samples)
    if speech is None:
        return ''
    stream = recognizer.create_stream()
    stream.accept_waveform(SAMPLE_RATE, speech)
    recognizer.decode_stream(stream)
    return stream.result.text.split('<asr_text>')[-1].strip()


while header := sys.stdin.buffer.read(4):
    size = int.from_bytes(header, 'little')
    if len(header) != 4 or not 9600 <= size <= 640000 or size % 2:
        sys.exit(2)
    audio = sys.stdin.buffer.read(size)
    if len(audio) != size:
        break
    print(json.dumps(decode(audio)), flush=True)
    del audio
