package io.ocwatch.app.ui

internal data class SpeechPart(val audio: ByteArray, val overlaps: Boolean)

/** PCM16 LE at 16 kHz. Prefer a pause; reuse context only across forced cuts. */
internal class SpeechWindows(private val emit: (SpeechPart) -> Unit) {
    private val buffer = ByteArray(320000)
    private var used = 0
    private var prefix = 0
    private var quiet = 0
    private var speech = false

    fun feed(frame: ByteArray, count: Int) {
        var energy = 0L
        for (i in 0 until count step 2) {
            val sample = (frame[i].toInt() and 255) or (frame[i+1].toInt() shl 8)
            energy += sample * sample
        }
        val voiced = energy > 110L * 110 * (count / 2)
        var offset = 0
        while (offset < count) {
            val n = minOf(count - offset, buffer.size - used)
            frame.copyInto(buffer, used, offset, offset + n)
            used += n
            offset += n
            quiet = if (voiced) 0 else quiet + n
            speech = speech || energy > 0
            if (used >= 128000 && quiet >= 22400) flush(false)
            else if (used == buffer.size) flush(true)
        }
    }

    fun finish() = flush(false)

    private fun flush(forced: Boolean) {
        if (speech && used > prefix) emit(SpeechPart(buffer.copyOf(used).copyOf(maxOf(16000, used)), prefix > 0))
        prefix = if (forced && speech) 25600 else 0
        if (prefix > 0) buffer.copyInto(buffer, 0, used - prefix, used)
        used = prefix
        quiet = 0
        speech = false
    }
}

/** Keep punctuation in the draft but ignore it when matching the shared audio. */
internal fun speechSuffix(previous: String, next: String, overlap: Boolean): String {
    if (!overlap) return next
    val end = previous.takeLast(60).filter { it.isLetterOrDigit() }.lowercase()
    val indexes = next.indices.filter { next[it].isLetterOrDigit() }.take(16)
    for (n in indexes.size downTo 2) {
        val head = next.take(indexes[n-1] + 1).filter { it.isLetterOrDigit() }.lowercase()
        if (end.endsWith(head)) return next.drop(indexes[n-1] + 1).trimStart { it in " ，。！？、,.!?" }
    }
    return next
}
