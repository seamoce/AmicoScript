package org.amicoscript.phase0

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
class UncoveredLanguageTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun aShortMistakeSaysNothing() {
        assertNull(uncoveredLanguage(null))
        assertNull(uncoveredLanguage(HeardVoice(130.0)))
        assertNull(uncoveredLanguage(HeardVoice(130.0, mapOf("ro" to ForeignVoice(3.4, 3.4), "ca" to ForeignVoice(7.9, 7.9)))))
    }

    @Test fun anAccentThatOnlySoundsForeignSaysNothing() =
        assertNull(uncoveredLanguage(HeardVoice(1_920.0, mapOf("de" to ForeignVoice(40.0, 7.5), "fi" to ForeignVoice(14.6, 0.0)))))

    @Test fun someOfTheRecordingOrMostOfIt() {
        assertEquals(UncoveredLanguage("fr", most = false), uncoveredLanguage(HeardVoice(208.0, mapOf("sk" to ForeignVoice(5.0, 0.0), "fr" to ForeignVoice(14.7, 14.7)))))
        assertEquals(UncoveredLanguage("ca", most = true), uncoveredLanguage(HeardVoice(180.0, mapOf("ca" to ForeignVoice(139.0, 75.0)))))
    }

    @Test fun aPhraseAcrossTwoWindowsCountsOnce() {
        // 6.8 seconds of French from 22.6 to 29.4: each window hears what it reads, two seconds past its own part.
        val first = heardVoice(listOf(HeardPhrase(22.6, 28.0, 5.4, "fr", sure = true)), Window.at(0, 60.0))!!
        val second = heardVoice(listOf(HeardPhrase(0.0, 5.4, 5.4, "fr", sure = true)), Window.at(1, 60.0))!!
        assertEquals(6.8, (first + second).unknown.getValue("fr").sure, 1e-6)
        assertNull(uncoveredLanguage(first + second))
        assertNull(heardVoice(listOf(HeardPhrase(26.0, 28.0, 2.0)), Window.at(0, 60.0)))
    }

    @Test fun theModelOfferedReadsTheLanguage() {
        val all = ModelGuide.entries.map(ModelGuide::id)
        assertEquals(ModelGuide.Parakeet.id, modelReading("fr", all, roomy = true))
        assertEquals(ModelGuide.Small.id, modelReading("fr", all, roomy = false))
        assertEquals(ModelGuide.Small.id, modelReading("zh", all, roomy = true))
        assertEquals(ModelGuide.Base.id, modelReading("fr", listOf(ModelGuide.Base.id, ModelGuide.Tiny.id), roomy = true))
        assertNull(modelReading("fr", listOf(ModelGuide.Tiny.id), roomy = true))
    }

    @Test fun windowsAddUpOnceTheRunIsDoneAndClosingLastsForThatTranscriptOnly() {
        val file = folder.newFile("journal.db")
        val (first, second) = Journal(file).use { journal ->
            List(2) {
                var run = journal.create("clip", 40.0, ModelGuide.Tiny.id, "pin")
                run = advance(journal, run)
                assertNull(journal.uncoveredLanguage(run)) // Not while it is still going.
                run = advance(journal, run)
                assertEquals(UncoveredLanguage("fr", most = true), journal.uncoveredLanguage(run))
                run
            }
        }
        Journal(file).use { journal ->
            journal.closeLanguageNotice(first.id)
            journal.closeLanguageNotice(first.id)
            assertNull(journal.uncoveredLanguage(first))
            assertNotNull(journal.uncoveredLanguage(second))
            journal.removeClip("clip")
        }
    }

    @Test fun transcriptsFromBeforeTheNoticeSayNothing() = Journal(folder.newFile("journal.db")).use { journal ->
        var run = journal.create("clip", 20.0, ModelGuide.Tiny.id, "pin")
        run = journal.commit(run, Stitched(emptyList(), emptyList()), Decoded(emptyList()), Window.at(0, 20.0), 1.0)
        assertNull(journal.uncoveredLanguage(run))
    }

    private fun advance(journal: Journal, run: Run) = journal.commit(run, Stitched(emptyList(), emptyList()),
        Decoded(emptyList(), heard = listOf(HeardPhrase(3.0, 8.0, 5.0, "fr", sure = true), HeardPhrase(8.0, 9.0, 1.0))), Window.at(run.cursor, run.duration), 1.0)
}
