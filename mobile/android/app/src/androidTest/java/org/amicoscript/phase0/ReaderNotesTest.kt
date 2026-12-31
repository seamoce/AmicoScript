package org.amicoscript.phase0

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.Locale
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ReaderNotesTest {
    @Test fun readerDownloadResumesThePinnedFileAndDiscardsWrongBytes() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as PhaseApp
        val dir = File.createTempFile("reader-model-", ".test", app.noBackupFilesDir).apply { check(delete()) }
        val pack = ReaderModel.PACK
        val size = pack.bytes
        try {
            val model = ReaderModel(app, dir)
            assumeTrue(model.supported)
            suspend fun attempt(on: ReaderModel, source: RangeSource) =
                runCatching { on.download(pack, {}, {}, source) { fail("Unverified weights must never reach the runtime") } }.exceptionOrNull()

            // The connection drops after three bytes.
            assertTrue(attempt(model) { url, offset, _, read ->
                assertEquals("https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/ee5aff3ceb300961612fa38b314dd4ff8dfabea0/gemma-4-E2B-it.litertlm", url)
                assertEquals(0L, offset)
                read(TransferResponse(200, null, byteArrayOf(1, 2, 3).inputStream()))
            } is IOException)
            assertFalse(model.ready)
            assertTrue(model.removable)

            // After a restart it asks only for the rest.
            val reopened = ReaderModel(app, dir)
            assertEquals(size - 3, reopened.remaining(pack))
            var asked = -1L
            attempt(reopened) { _, offset, _, read ->
                asked = offset
                read(TransferResponse(206, "bytes 3-${size - 1}/$size", byteArrayOf(4).inputStream()))
            }
            assertEquals(3L, asked)
            assertEquals(size - 4, reopened.remaining(pack))

            // A file of the right length with the wrong contents is thrown away.
            RandomAccessFile(dir.listFiles()!!.single(), "rw").use { it.setLength(size) }
            assertTrue(attempt(reopened) { _, _, _, _ -> fail("Nothing is left to download") } is InvalidWeights)
            assertEquals(size, reopened.remaining(pack))
            assertFalse(reopened.removable)
        } finally { dir.deleteRecursively() }
    }

    @Test fun cancelingAfterProgressKeepsTheSavedSummary() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as PhaseApp
        val clip = UUID.randomUUID().toString()
        val line = Line(.4, 1.8, "The delivery is on Friday.", id = 0)
        val run = app.journal.create(clip, 2.0, "test-model", "test-revision")
            .let { app.journal.commit(it, Stitched(listOf(line), emptyList()), Decoded(listOf(line)), Window.at(0, 2.0), 1.0) }
        val saved = mapOf(SummaryKind.Points to SummaryNotes(listOf(SummaryPoint(line.text, line.id, line.start, excerpt = true)), partial = false))
        assertTrue(app.journal.saveSummaries(run.id, 0, saved))
        val entered = CompletableDeferred<Unit>()
        val generation = ReaderGeneration(app) { kind, lines, _, progress ->
            assertEquals(SummaryKind.Points, kind)
            assertEquals(listOf(line), lines)
            progress(1, 2)
            entered.complete(Unit)
            awaitCancellation()
        }
        val wasVisible = app.visible
        try {
            instrumentation.runOnMainSync { app.visible = true; generation.generate(run, 0, SummaryKind.Points) }
            withTimeout(5_000) { entered.await() }
            assertEquals(app.getString(R.string.summary_pass, 1, 2), app.operation.value?.message)
            assertEquals(.5f, app.operation.value?.fraction)
            assertEquals(SummaryKind.Points, generation.writing)
            instrumentation.runOnMainSync(generation::cancel)
            withTimeout(5_000) { app.operation.first { it == null } }
            assertEquals(saved, app.journal.readerNotes(run.id).summaries)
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
        val summary = mapOf(SummaryKind.Points to SummaryNotes(listOf(SummaryPoint("Corrected figures stay verbatim.", 0, 0.4, true)), partial = true))
        val brief = mapOf(SummaryKind.Brief to SummaryNotes(listOf(SummaryPoint("It is about a cost.", 0, 0.4, false)), partial = false))
        try {
            val (older, newer) = Journal(file).use { journal ->
                val run = journal.create("clip", 2.0, "first-model", "rev")
                assertFalse(journal.saveSummaries(run.id, 0, summary))
                assertFalse(journal.saveSuggestedTitle(run.id, 0, "Unfinished title"))
                val line = Line(.4, 1.8, "The cost is 40 euros.", id = 0)
                val done = journal.commit(run, Stitched(listOf(line), emptyList()), Decoded(listOf(line)), Window.at(0, 2.0), 1.0)
                assertTrue(journal.saveSummaries(done.id, 0, summary))
                assertTrue(journal.saveSummaries(done.id, 0, brief))
                assertTrue(journal.saveSuggestedTitle(done.id, 0, "Cost of delivery"))
                assertTrue(journal.declineSummary(done.id, 0))
                val other = journal.create("clip", 2.0, "other-model", "rev")
                done.id to other.id
            }
            Journal(file).use { journal ->
                assertEquals(ReaderNotes(summaries = summary + brief, title = "Cost of delivery", summaryDeclined = true), journal.readerNotes(older))
                assertEquals(ReaderNotes(), journal.readerNotes(newer))
                journal.correct(older, 0, "The cost is 40 euros.") // A no-op is not a new edit revision.
                assertEquals(summary + brief, journal.readerNotes(older).summaries)
                journal.correct(older, 0, "The cost is 30 euros.")
                assertEquals(ReaderNotes(edit = 1), journal.readerNotes(older))
                assertFalse(journal.saveSummaries(older, 0, summary))
                assertTrue(journal.saveSummaries(older, 1, summary))
                journal.correct(older, 0, null)
                assertEquals(ReaderNotes(edit = 2), journal.readerNotes(older))
                journal.removeClip("clip")
                assertEquals(ReaderNotes(), journal.readerNotes(older))
                assertFalse(journal.saveSummaries(older, 2, summary))
            }
        } finally { file.delete() }
    }
}
