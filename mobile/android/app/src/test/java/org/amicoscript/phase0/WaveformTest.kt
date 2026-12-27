package org.amicoscript.phase0

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WaveformTest {
    private fun pcm(samples: ShortArray, use: (File) -> Unit) {
        val file = File.createTempFile("wave", ".pcm")
        try {
            file.writeBytes(ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN).apply { samples.forEach(::putShort) }.array())
            use(file)
        } finally { file.delete() }
    }

    @Test fun waveFollowsTheWholeRecording() = pcm(ShortArray(300_000) { if (it < 150_000) 0 else if (it % 2 == 0) 8000 else -8000 }) {
        val bytes = waveBytes(it, 300_000, 10)
        assertEquals(List(5) { 0 } + List(5) { 255 }, bytes.map { b -> b.toInt() and 255 })
    }

    @Test fun silenceAndVeryShortAudioStayFlatAndSafe() {
        pcm(ShortArray(5_000) { 20 }) { assertTrue(waveLevels(waveBytes(it, 5_000)).all { level -> level < .15f }) }
        pcm(ShortArray(3) { 9000 }) { assertEquals(512, waveBytes(it, 3).size) }
        pcm(ShortArray(3) { 9000 }) { RandomAccessFile(it, "r").use { file -> assertTrue(levelAt(file, 99, ByteArray(1600)) > 0f) } }
    }

    @Test fun barsKeepEveryStep() {
        assertEquals(0, waveBars(emptyList(), 50).size)
        assertEquals(3, waveBars(listOf(.1f, .2f, .3f), 50).size)
        assertTrue(waveBars(List(512) { if (it == 200) 1f else 0f }, 60).max() > .3f)
    }

    @Test fun levelsKeepOnlyTheRecentPastAndSurviveAResume() {
        val levels = LiveLevels()
        levels.begin("a")
        repeat(200) { levels.add(it / 200f) }
        assertEquals(199 / 200f, levels[199])
        assertNull(levels[200]); assertNull(levels[10])
        levels.begin("a"); assertEquals(200, levels.count)
        levels.begin("b"); assertEquals(0, levels.count)
    }

    @Test fun onlyADeadMicrophoneCountsAsSilent() {
        val levels = LiveLevels()
        levels.begin("a")
        repeat(49) { levels.add(0f) }
        assertFalse(levels.silent)
        levels.add(0f); assertTrue(levels.silent)
        levels.add(.006f); assertFalse(levels.silent) // A quiet room.
        repeat(100) { levels.add(.006f) }; assertFalse(levels.silent)
        repeat(60) { levels.add(.0005f) }; assertTrue(levels.silent)
        levels.begin("a"); assertFalse(levels.silent)
    }

    @Test fun glideIsEvenWithBurstyReadsAndNeverPassesTheMicrophone() {
        var shown = 0f
        val steps = (1..900).mapNotNull { frame ->
            val measured = frame / 90 * 10 / 2 * 2 + frame % 90 / 18 * 2 // Two levels at once, every fifth of a second.
            val next = glide(shown, measured, 1 / 90f)
            assertTrue(next >= shown && next <= measured)
            (next - shown).also { shown = next }.takeIf { frame > 270 }
        }
        assertTrue(steps.max() < .3f)
        assertTrue(shown > 96f)
    }
}
