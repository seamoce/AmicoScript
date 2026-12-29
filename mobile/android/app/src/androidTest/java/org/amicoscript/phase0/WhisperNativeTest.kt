package org.amicoscript.phase0

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Opt-in smoke test with the pinned Base pack and 16 kHz mono PCM in files/whisper-test. */
@RunWith(AndroidJUnit4::class)
class WhisperNativeTest {
    @Test fun sameWeightsDecodeOnTheSelectedAndPinnedGenericBackends() {
        val expected = InstrumentationRegistry.getArguments().getString("whisperExpectedBackend")
        assumeTrue("Set whisperExpectedBackend on a device with the two fixtures", expected != null)
        val root = File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "whisper-test")
        val model = File(root, "ggml-base-q5_1.bin")
        val pcm = ByteBuffer.wrap(File(root, "italian.pcm").readBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val samples = FloatArray(pcm.remaining()) { pcm.get() / 32768f }
        assertTrue(samples.size in 1..480_000)

        WhisperDecoder.open(model, WHISPER_BASE_MODEL_ID, null, null).use { decoder ->
            assertEquals(expected, decoder.backend.reportName)
            val result = decoder.decode(samples)
            assertEquals("it", result.language)
            assertTrue(result.lines.any { it.text.contains("bambini", ignoreCase = true) })
        }
        WhisperDecoder.open(model, WHISPER_BASE_MODEL_ID, "it", WhisperBackend.Generic).use { decoder ->
            assertEquals(WhisperBackend.Generic, decoder.backend)
            val result = decoder.decode(samples)
            assertEquals(null, result.language)
            assertTrue(result.lines.any { it.text.contains("bambini", ignoreCase = true) })
        }
    }
}
