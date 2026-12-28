package org.amicoscript.phase0

import org.junit.Assert.*
import org.junit.Test

class PreflightTest {
    @Test fun readerRejectsSve2ReportedWithoutBaseSve() {
        assertFalse(supportsReaderCpu(sequenceOf("processor : 0", "Features : asimd sve2 svei8mm")))
        assertTrue(supportsReaderCpu(sequenceOf("Features : asimd sve sve2")))
        assertTrue(supportsReaderCpu(sequenceOf("Features : asimd asimddp")))
    }

    @Test fun estimatesOnlyRemainingSpeechProcessingFromAVerifiedDuration() {
        val measured = TranscriptionPace(audioSeconds = 32.0, processingSeconds = 22.0)
        assertEquals(25.0, measured.estimate(32.0)!!, 0.0)
        assertEquals(70.0, measured.estimate(100.0)!!, 0.0)
        assertNull(measured.estimate(0.0))
        assertNull(TranscriptionPace(0.0, 10.0).estimate(20.0))
        assertNull(TranscriptionPace(50.0, Double.NaN).estimate(20.0))
    }

    @Test fun olderRunsLeaveOutWindowsSlowedInTheBackground() {
        fun windows(vararg seconds: Double) = seconds.map { WindowPace(26.0, it, hasText = true) }
        // Seconds from one phone: a few windows with the app open, then the background.
        val mixed = unthrottledPace(windows(3.67, 3.27, 2.73, 2.35, 4.42, 18.79, 28.08, 49.15))!!
        assertEquals(5 * 26.0, mixed.audioSeconds, 0.0)
        assertEquals(16.44, mixed.processingSeconds, 1e-9)
        // With the app open, heat alone never drops a window.
        assertEquals(4 * 26.0, unthrottledPace(windows(1.69, 2.39, 3.05, 3.87))!!.audioSeconds, 0.0)
        // Skipped silence is not a pace.
        val silence = WindowPace(26.0, 0.01, hasText = false)
        assertEquals(TranscriptionPace(26.0, 2.0), unthrottledPace(listOf(silence) + windows(2.0)))
        assertNull(unthrottledPace(listOf(silence)))
        assertNull(unthrottledPace(emptyList()))
    }

    @Test fun readerEligibilityNeedsFiveGiBTotalAndEnoughAvailableMemoryOnlyAtGeneration() {
        val gib = 1024L * 1024 * 1024
        assertFalse(ReaderMemory.supported(5 * gib - 1))
        assertTrue(ReaderMemory.supported(5 * gib))
        assertTrue(ReaderMemory.canGenerate(6 * gib, 2 * gib, lowMemory = false))
        assertFalse(ReaderMemory.canGenerate(6 * gib, 2 * gib - 1, lowMemory = false))
        assertFalse(ReaderMemory.canGenerate(6 * gib, 3 * gib, lowMemory = true))
        assertFalse(ReaderMemory.canGenerate(4 * gib, 3 * gib, lowMemory = false))
    }
}
