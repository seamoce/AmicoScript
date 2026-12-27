package org.amicoscript.phase0

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ReaderNotesTest {
    @Test fun readerDownloadUsesThePinnedFileAndDiscardsBadOrCanceledBytes() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as PhaseApp
        val dir = File.createTempFile("reader-model-", ".test", app.cacheDir).apply { check(delete()) }
        try {
            val model = ReaderModel(app, dir) { url, _, read ->
                assertEquals("https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/ee5aff3ceb300961612fa38b314dd4ff8dfabea0/gemma-4-E2B-it.litertlm", url)
                read(byteArrayOf(42).inputStream())
            }
            assumeTrue(model.supported)
            suspend fun attempt() = runCatching { model.install(null, {}, { fail("Invalid weights must never reach the runtime") }) }.exceptionOrNull()
            assertEquals(R.string.download_integrity, (attempt() as ReaderGenerationError).messageId)
            assertFalse(model.ready)
            assertTrue(dir.listFiles().orEmpty().isEmpty())

            val dropped = ReaderModel(app, dir) { _, _, _ -> throw IOException("connection lost") }
            val error = runCatching { dropped.install(null, {}, {}) }.exceptionOrNull() as ReaderGenerationError
            assertTrue(error.messageId in listOf(R.string.reader_model_download_failed, R.string.reader_model_offline))

            val endless = ReaderModel(app, dir) { _, _, read ->
                read(object : InputStream() {
                    override fun read() = 0
                    override fun read(b: ByteArray, off: Int, len: Int) = len
                })
            }
            val job = launch(Dispatchers.IO) { endless.install(null, {}, { fail("Canceled files must never reach the runtime") }) }
            while (dir.listFiles().orEmpty().none { it.length() > 0 }) delay(5)
            job.cancelAndJoin()
            assertTrue(dir.listFiles().orEmpty().isEmpty())
        } finally { dir.deleteRecursively() }
    }

    @Test fun cancelingAfterProgressKeepsTheSavedSummary() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as PhaseApp
        val clip = UUID.randomUUID().toString()
        val line = Line(.4, 1.8, "The delivery is on Friday.", id = 0)
        val run = app.journal.create(clip, 2.0, "test-model", "test-revision")
            .let { app.journal.commit(it, Stitched(listOf(line), emptyList()), Decoded(listOf(line)), Window.at(0, 2.0), 1.0) }
        val saved = SummaryNotes(listOf(SummaryPoint(line.text, line.id, line.start, excerpt = true)), partial = false)
        assertTrue(app.journal.saveSummary(run.id, 0, saved))
        val entered = CompletableDeferred<Unit>()
        val generation = ReaderGeneration(app) { lines, progress ->
            assertEquals(listOf(line), lines)
            progress(1, 2)
            entered.complete(Unit)
            awaitCancellation()
        }
        val wasVisible = app.visible
        try {
            instrumentation.runOnMainSync { app.visible = true; generation.generate(run, 0, summary = true) }
            withTimeout(5_000) { entered.await() }
            assertEquals(app.getString(R.string.summary_pass, 1, 2), app.operation.value?.message)
            instrumentation.runOnMainSync(generation::cancel)
            withTimeout(5_000) { app.operation.first { it == null } }
            assertEquals(saved, app.journal.readerNotes(run.id).summary)
        } finally {
            instrumentation.runOnMainSync { generation.cancel(); app.visible = wasVisible }
            app.journal.removeClip(clip)
            app.changed()
        }
    }

    @Test fun numbersAreSpelledOutAsSpeechModelsWriteThem() {
        assertEquals("trecento", spellOut(300, Locale.ITALIAN).replace("\u00ad", ""))
        assertEquals("forty-two thousand", spellOut(42_000, Locale.ENGLISH))
    }

    @Test fun notesSurviveReopenAreVersionSpecificAndRejectStalePublication() {
        val file = File.createTempFile("reader-notes-", ".sqlite", InstrumentationRegistry.getInstrumentation().targetContext.cacheDir)
        val summary = SummaryNotes(listOf(SummaryPoint("Corrected figures stay verbatim.", 0, 0.4, true)), partial = true)
        try {
            val (older, newer) = Journal(file).use { journal ->
                val run = journal.create("clip", 2.0, "first-model", "rev")
                assertFalse(journal.saveSummary(run.id, 0, summary))
                assertFalse(journal.saveSuggestedTitle(run.id, 0, "Unfinished title"))
                val line = Line(.4, 1.8, "The cost is 40 euros.", id = 0)
                val done = journal.commit(run, Stitched(listOf(line), emptyList()), Decoded(listOf(line)), Window.at(0, 2.0), 1.0)
                assertTrue(journal.saveSummary(done.id, 0, summary))
                assertTrue(journal.saveSuggestedTitle(done.id, 0, "Cost of delivery"))
                assertTrue(journal.declineSummary(done.id, 0))
                val other = journal.create("clip", 2.0, "other-model", "rev")
                done.id to other.id
            }
            Journal(file).use { journal ->
                assertEquals(ReaderNotes(summary = summary, title = "Cost of delivery", summaryDeclined = true), journal.readerNotes(older))
                assertEquals(ReaderNotes(), journal.readerNotes(newer))
                journal.correct(older, 0, "The cost is 40 euros.") // A no-op is not a new edit revision.
                assertEquals(summary, journal.readerNotes(older).summary)
                journal.correct(older, 0, "The cost is 30 euros.")
                assertEquals(ReaderNotes(edit = 1), journal.readerNotes(older))
                assertFalse(journal.saveSummary(older, 0, summary))
                assertTrue(journal.saveSummary(older, 1, summary))
                journal.correct(older, 0, null)
                assertEquals(ReaderNotes(edit = 2), journal.readerNotes(older))
                journal.removeClip("clip")
                assertEquals(ReaderNotes(), journal.readerNotes(older))
                assertFalse(journal.saveSummary(older, 2, summary))
            }
        } finally { file.delete() }
    }
}
