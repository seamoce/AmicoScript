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
