package org.amicoscript.phase0

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class WhisperBackendTest {
    @Test fun baseUsesDotprodIfTheCpuAndLibrarySupportIt() {
        assertEquals(WhisperBackend.Dotprod, chooseWhisperBackend(WHISPER_BASE_MODEL_ID, null, { true }, { true }))
        assertEquals(WhisperBackend.Generic, chooseWhisperBackend(WHISPER_BASE_MODEL_ID, null, { true }, { false }))
    }

    @Test fun unsupportedCpuAndSmallNeverLoadTheOptimizedLibrary() {
        assertEquals(WhisperBackend.Generic, chooseWhisperBackend(WHISPER_BASE_MODEL_ID, null, { false }, { error("Unsupported CPU") }))
        assertEquals(WhisperBackend.Generic, chooseWhisperBackend("whisper-small-q5_1", null, { error("Small was not tested") }, { error("Small") }))
    }

    @Test fun olderAndExplicitlyGenericRunsKeepTheGenericBackendOnResume() {
        for (recorded in listOf(null, WhisperBackend.Generic.reportName)) {
            assertEquals(WhisperBackend.Generic, chooseWhisperBackend(WHISPER_BASE_MODEL_ID, WhisperBackend.forResume(recorded),
                { error("Already generic") }, { error("Already generic") }))
        }
    }

    @Test fun anOptimizedResumeNeverSilentlySwitchesToGeneric() {
        val pinned = WhisperBackend.forResume(WhisperBackend.Dotprod.reportName)
        assertEquals(WhisperBackend.Dotprod, chooseWhisperBackend(WHISPER_BASE_MODEL_ID, pinned, { true }, { true }))
        assertThrows(IllegalStateException::class.java) {
            chooseWhisperBackend(WHISPER_BASE_MODEL_ID, pinned, { true }, { false })
        }
        assertThrows(IllegalStateException::class.java) {
            chooseWhisperBackend(WHISPER_BASE_MODEL_ID, pinned, { false }, { error("Unsupported CPU") })
        }
    }
}
