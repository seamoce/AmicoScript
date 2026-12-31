package org.amicoscript.phase0

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CancellationException
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ImportCancellationTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    @get:Rule val folder = TemporaryFolder(context.cacheDir)

    @Test fun cancelEachPhaseDeletesStaging() {
        val audio = wavHeader(16000) + ByteArray(32000)
        listOf("copy", "prepare", "finish").forEach { target ->
            val root = folder.newFolder(target)
            val cancellation = ImportCancellation()
            var reached = false
            assertThrows(CancellationException::class.java) {
                Clips(root).import("invented.wav", cancellation = cancellation, onProgress = { phase ->
                    if (when (target) {
                        "copy" -> phase is ImportPhase.Copying
                        "prepare" -> phase is ImportPhase.Preparing
                        else -> phase is ImportPhase.Finishing
                    }) { reached = true; cancellation.request() }
                }) { audio.inputStream() }
            }
            assertTrue(reached)
            assertTrue(root.listFiles().orEmpty().isEmpty())
        }
    }
}
