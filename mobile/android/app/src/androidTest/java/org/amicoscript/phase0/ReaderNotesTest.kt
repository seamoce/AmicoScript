package org.amicoscript.phase0

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class ReaderNotesTest {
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
