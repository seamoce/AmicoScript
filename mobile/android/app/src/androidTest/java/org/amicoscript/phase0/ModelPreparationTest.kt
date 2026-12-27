package org.amicoscript.phase0

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.InputStream
import java.util.concurrent.CancellationException

@RunWith(AndroidJUnit4::class)
class ModelPreparationTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun store(test: (Models, Model, File) -> Unit) {
        val root = File.createTempFile("download-", ".test", context.cacheDir)
        check(root.delete() && root.mkdir())
        try {
            val models = Models(context, root)
            test(models, models.get("whisper-base-q5_1"), root)
        } finally { root.deleteRecursively() }
    }

    @Test fun guideCoversEveryTranscriberAndStartsWithTheSmallestDownload() = store { models, _, _ ->
        val choices = models.items.inGuideOrder()
        val transcribers = choices.filterNot(Model::speakers)
        assertEquals(ModelGuide.entries, transcribers.map { it.guide })
        assertEquals(ModelGuide.Base, transcribers.first().guide)
        assertEquals(transcribers.minOf { it.bytes }, transcribers.first().bytes)
        assertNull(choices.single(Model::speakers).guide)
    }

    @Test fun failsClosedOnTruncationOrWrongDigest() = store { models, model, root ->
        val sources = listOf(byteArrayOf(42).inputStream(), object : InputStream() {
            var left = model.bytes
            override fun read(): Int = if (left-- > 0) 0 else -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                val count = minOf(left, len.toLong()).toInt()
                if (count == 0) return -1
                b.fill(0, off, off + count)
                left -= count
                return count
            }
        })
        for (stream in sources) {
            val source = ModelSource { url, _, read ->
                assertEquals("https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-base-q5_1.bin", url)
                stream.use(read)
            }
            assertThrows(InvalidWeights::class.java) {
                models.download(model, {}, { fail("Invalid weights must never reach JNI") }, {}, source)
            }
            assertFalse(models.ready(model))
            assertTrue(root.listFiles().orEmpty().isEmpty())
        }
    }

    @Test fun cancellationRemovesUnpublishedBytesAndKeepsExistingRevisions() = store { models, model, root ->
        val old = File(root, "${model.id}-${"0".repeat(64)}").apply { mkdir() }
        File(old, "receipt.json").writeText("old receipt")
        val stale = File(root, ".stage-interrupted").apply { mkdir() }
        assertTrue(models.cleanStaging())
        assertFalse(stale.exists())
        var received = 0L
        var closed = false
        val source = ModelSource { _, _, read ->
            object : InputStream() {
                override fun read() = 0
                override fun read(b: ByteArray, off: Int, len: Int) = len
                override fun close() { closed = true }
            }.use(read)
        }
        assertThrows(CancellationException::class.java) {
            models.download(model, { received = it }, { fail("Canceled files must never reach JNI") },
                { if (received > 0) throw CancellationException() }, source)
        }
        assertTrue(received > 0 && closed)
        assertFalse(models.ready(model))
        assertEquals(listOf(old), root.listFiles()?.toList())
        assertEquals("old receipt", File(old, "receipt.json").readText())
    }

    @Test fun sessionReportIsBoundedAndUsesOnlyFixedEvents() {
        val session = SessionDiagnostics()
        session.note(SessionEvent.Hidden)
        repeat(128) { session.note(SessionEvent.PlaybackStarted) }
        val report = session.snapshot()
        assertEquals(128, report.length())
        for (event in report.list { it }) {
            assertEquals(setOf("elapsedMs", "event"), event.keys().asSequence().toSet())
            assertEquals("playback_started", event.getString("event"))
            assertTrue(event.getLong("elapsedMs") >= 0)
        }
    }

    @Test fun licensesAreBundledAndReadableOffline() {
        for (license in License.entries) assertTrue(license.file, context.assets.open(license.file).bufferedReader().use { !it.readLine().isNullOrEmpty() || it.readText().isNotBlank() })
    }
}
