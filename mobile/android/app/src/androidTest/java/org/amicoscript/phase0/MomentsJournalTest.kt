package org.amicoscript.phase0

import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class MomentsJournalTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private fun work(test: (File) -> Unit) {
        val root = File.createTempFile("moments-", ".test", instrumentation.targetContext.cacheDir)
        check(root.delete() && root.mkdir())
        try { test(root) } finally { root.deleteRecursively() }
    }

    @Test fun momentsRoundTripSurviveANewRunAndGoWithTheirClip() = work { root ->
        val file = File(root, "journal")
        Journal(file).use { journal ->
            journal.create("clip", 30.0, "whisper", "pin")
            val bookmark = requireNotNull(journal.saveMoment(Moment(clip = "clip", at = 2.5, bookmarked = true, name = "  Port  ")))
            assertEquals("Port", bookmark.name)
            journal.saveMoment(Moment(clip = "clip", at = 1.0, bookmarked = false, note = "Call back"))
            journal.saveMoment(Moment(clip = "other", at = 1.0, bookmarked = true))
            assertNull("an empty moment is not kept", journal.saveMoment(Moment(clip = "clip", at = 3.0, bookmarked = false, note = " ")))
            // A new transcription of the same recording keeps its moments.
            journal.create("clip", 30.0, "parakeet", "pin")
        }
        Journal(file).use { journal ->
            val saved = journal.moments("clip")
            assertEquals(listOf(1.0, 2.5), saved.map(Moment::at))
            assertEquals(listOf("Call back", null), saved.map(Moment::note))
            assertTrue(saved[1].bookmarked && saved[1].name == "Port")

            // Removing the bookmark keeps the note; removing both deletes the row.
            journal.saveMoment(saved[1].copy(note = "Check the date"))
            val kept = requireNotNull(journal.saveMoment(saved[1].copy(note = "Check the date", bookmarked = false)))
            assertNull(kept.name)
            assertEquals("Check the date", journal.moments("clip")[1].note)
            journal.saveMoment(kept.copy(note = null))
            assertEquals(1, journal.moments("clip").size)

            journal.removeClip("clip")
            assertTrue(journal.moments("clip").isEmpty())
            assertEquals(1, journal.moments("other").size)
        }
    }

    @Test fun anOlderJournalGainsTheMomentsTable() = work { root ->
        val file = File(root, "journal")
        Journal(file).use { it.create("clip", 30.0, "whisper", "pin") }
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { it.execSQL("DROP TABLE clip_moments") }
        Journal(file).use { journal ->
            assertEquals(1, journal.runsFor("clip").size)
            journal.saveMoment(Moment(clip = "clip", at = 1.0, bookmarked = true))
            assertEquals(1, journal.moments("clip").size)
        }
    }
}
