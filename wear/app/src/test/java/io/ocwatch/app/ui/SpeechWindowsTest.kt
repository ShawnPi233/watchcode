package io.ocwatch.app.ui

import org.junit.Assert.*
import org.junit.Test

class SpeechWindowsTest {
    @Test fun longSpeechKeepsEverySample() {
        val parts = mutableListOf<SpeechPart>()
        val windows = SpeechWindows { parts.add(it) }
        val frames = List(1234) { ByteArray(1600) { j -> if (j % 2 == 0) it.toByte() else 5 } }
        frames.forEach { windows.feed(it, it.size) }
        windows.finish()
        assertTrue(parts.size > 6)
        val combined = java.io.ByteArrayOutputStream()
        for (part in parts) {
            val skip = if (part.overlaps) 25600 else 0
            combined.write(part.audio, skip, part.audio.size - skip)
        }
        assertArrayEquals(java.io.ByteArrayOutputStream().apply { frames.forEach { write(it) } }.toByteArray(), combined.toByteArray())
    }

    @Test fun pauseAndSilentTail() {
        val parts = mutableListOf<SpeechPart>()
        val windows = SpeechWindows { parts.add(it) }
        repeat(90) { windows.feed(ByteArray(1600) { 4 }, 1600) }
        repeat(200) { windows.feed(ByteArray(1600), 1600) }
        windows.finish()
        assertEquals(1, parts.size)
        assertEquals("下一句", speechSuffix("语音识别。", "识别，下一句", true))
        assertEquals("识别，下一句", speechSuffix("语音识别。", "识别，下一句", false))
    }
}
