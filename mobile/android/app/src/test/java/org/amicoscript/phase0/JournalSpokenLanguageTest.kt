package org.amicoscript.phase0

import android.database.sqlite.SQLiteDatabase
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class JournalSpokenLanguageTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun anExistingRunAndItsCheckpointAreKeptAndDefaultToAutomatic() {
        val file = folder.newFile("journal.db")
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            // Schema before the spoken-language choice (no user_version set).
            db.execSQL("CREATE TABLE runs(id TEXT PRIMARY KEY, clip TEXT NOT NULL, model TEXT NOT NULL, revision TEXT NOT NULL, version INTEGER NOT NULL, duration REAL NOT NULL, cursor INTEGER NOT NULL DEFAULT 0, nextID INTEGER NOT NULL DEFAULT 0, seconds REAL NOT NULL DEFAULT 0)")
            db.execSQL("CREATE TABLE windows(run TEXT NOT NULL, ordinal INTEGER NOT NULL, payload TEXT NOT NULL, PRIMARY KEY(run,ordinal))")
            db.execSQL("INSERT INTO runs VALUES ('old','clip',?,'pin',1,52,1,1,1.25)", arrayOf(ModelGuide.Base.id))
            db.execSQL("INSERT INTO windows VALUES ('old',0,?)", arrayOf(
                """{"segments":[{"id":0,"start":1,"end":2,"text":"Original text"}],"language":"en","deferred":[]}"""))
        }
        Journal(file).use { journal ->
            val old = journal.runsFor("clip").single()
            assertEquals(1, old.cursor)
            assertEquals(1, old.nextID)
            assertEquals(CHECKPOINT_VERSION, old.version)
            assertEquals("pin", old.revision)
            assertNull(old.requestedLanguage)
            assertEquals("Original text", journal.lines(old.id).single().text)
            assertEquals("en", journal.checkpoints(old.id).single().getString("language"))
        }
        // Opening an already-migrated database does not repeat the ALTER TABLE.
        Journal(file).use { assertNull(it.run("old")!!.requestedLanguage) }
    }

    @Test fun aNewVersionKeepsItsOwnLanguageWhenReopenedAndResumed() {
        val file = folder.newFile("journal.db")
        val clip = "clip"
        val model = ModelGuide.Cohere.id
        val (original, retry) = Journal(file).use { journal ->
            val original = journal.create(clip, 40.0, model, "pin")
            advance(journal, original, "Original text")
            val retry = journal.create(clip, 40.0, model, "pin", requestedLanguage = "it")
            advance(journal, retry, "Prima riga")
            original.id to retry.id
        }
        Journal(file).use { journal ->
            val paused = requireNotNull(journal.run(retry))
            assertEquals(26.0, paused.completedSeconds, 0.0)
            assertArrayEquals(intArrayOf(13764, 7, 4, 5, 221, 97), coherePrompt(paused.requestedLanguage))
            val completed = advance(journal, paused, "Seconda riga")
            assertTrue(completed.done)
            assertEquals("it", completed.requestedLanguage)
            assertEquals(listOf("Prima riga", "Seconda riga"), journal.lines(retry).map(Line::text))
            assertEquals("Original text", journal.lines(original).single().text)
            assertNull(journal.run(original)!!.requestedLanguage)
            assertThrows(IllegalArgumentException::class.java) {
                journal.create(clip, 40.0, ModelGuide.Parakeet.id, "pin", requestedLanguage = "it")
            }
        }
    }

    private fun advance(journal: Journal, run: Run, text: String): Run {
        val window = Window.at(run.cursor, run.duration)
        val line = Line(window.start + 1, window.start + 2, text, id = run.nextID)
        return journal.commit(run, Stitched(listOf(line), emptyList()), Decoded(listOf(line)), window, 1.0)
    }
}
