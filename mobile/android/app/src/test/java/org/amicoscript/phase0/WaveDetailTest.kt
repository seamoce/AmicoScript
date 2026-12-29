package org.amicoscript.phase0

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WaveDetailTest {
    @Test fun barsSplitAsTheyGetFarApart() {
        assertEquals(0, barDepth(3600.0, 3600.0))
        assertEquals(1, barDepth(3600.0, 1800.0))
        for (length in listOf(10.0, 47.0, 600.0, 3000.0)) {
            val apart = 4 * 3600 / length / (1 shl barDepth(4 * 3600.0, length)) // Times the usual distance.
            assertTrue("$length: $apart", apart > .84 && apart <= 1.71)
        }
    }

    @Test fun onlyTheBarsOnScreenAreDrawn() {
        assertEquals(0..49, barsIn(TimeRange(0.0, 100.0), 100.0, 50))
        assertEquals(5..9, barsIn(TimeRange(10.0, 20.0), 100.0, 50))
        assertEquals(49..49, barsIn(TimeRange(99.0, 100.0), 100.0, 50))
        val depth = barDepth(4 * 3600.0, 10.0)
        assertTrue(barsIn(TimeRange(7000.0, 7010.0), 4 * 3600.0, 50 shl depth).count() < 70)
    }

    @Test fun savedLevelsKeepTheirHeightAtAnyWidth() {
        val sums = WaveSums(listOf(1f, 1f, 0f, .5f))
        assertEquals(1f, sums.level(0, 2), .001f)
        assertEquals(1f, sums.level(1, 8), .001f)
        assertEquals(0f, sums.level(4, 8), .001f)
        assertEquals(.5f, sums.level(7, 8), .001f)
        assertEquals(0f, WaveSums(emptyList()).level(0, 8), 0f)
    }

    @Test fun finerBarsShowWhatTheSavedWaveFlattens() {
        // Silence with a sound in the third second.
        val rate = SAMPLE_RATE
        val samples = ShortArray(rate * 8) { if (it / rate == 2) (if (it % 2 == 0) 8000 else -8000).toShort() else 0 }
        val file = File.createTempFile("detail", ".pcm")
        try {
            file.writeBytes(ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN).apply { samples.forEach(::putShort) }.array())
            RandomAccessFile(file, "r").use {
                val bars = readBars(it, samples.size.toLong(), 8, 0..7, 8000 / 32768f)
                assertEquals(listOf(0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f), bars.map { level -> Math.round(level * 100) / 100f })
                assertEquals(1f, readBars(it, samples.size.toLong(), 32, 9..9, 8000 / 32768f).single(), .001f)
                assertEquals(0f, readBars(it, 3L, 8, 0..7, 1f).max(), 0f) // Shorter than its bars.
            }
        } finally { file.delete() }
    }
}
