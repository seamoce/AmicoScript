package org.amicoscript.phase0

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class UsageTipsTest {
    private fun clip(name: String, title: String? = null) =
        Clip("id", name, "sha", 16_000, 0.0, 0, File("source"), File("pcm"), title = title)

    @Test fun importedRecordingsKeepTheirFileName() {
        assertFalse(clip("${RECORDING_NAME}1 gen 2026").imported)
        assertFalse(clip("${RECORDING_NAME}1 gen 2026", title = "Riunione").imported)
        assertTrue(clip("PTT-20260101-WA0001.opus").imported)
        assertTrue(clip("lezione.m4a", title = "Riunione").imported)
    }

    @Test fun foldersFromEightRecordingsWithoutAny() {
        assertFalse(folderTipDue(FOLDER_TIP_RECORDINGS - 1, folders = 0))
        assertTrue(folderTipDue(FOLDER_TIP_RECORDINGS, folders = 0))
        assertFalse(folderTipDue(20, folders = 1))
    }

    @Test fun importForThoseWhoOnlyRecord() {
        assertFalse(importTipDue(IMPORT_TIP_RECORDINGS - 1, imported = false))
        assertTrue(importTipDue(IMPORT_TIP_RECORDINGS, imported = false))
        assertFalse(importTipDue(20, imported = true))
    }

    @Test fun pinchOnLongTranscribedRecordings() {
        assertFalse(pinchTipDue(PINCH_TIP_SECONDS - 1, transcribed = true))
        assertTrue(pinchTipDue(PINCH_TIP_SECONDS, transcribed = true))
        assertFalse(pinchTipDue(3600.0, transcribed = false))
    }

    @Test fun oneLibraryTipAtATimeAndEachOnce() {
        assertEquals(Tip.Folders, libraryTip(emptySet(), recordings = 9, recorded = 9, folders = 0))
        assertEquals(Tip.Import, libraryTip(setOf(Tip.Folders), recordings = 9, recorded = 9, folders = 0))
        assertNull(libraryTip(setOf(Tip.Folders, Tip.Import), recordings = 9, recorded = 9, folders = 0))
        assertNull(libraryTip(setOf(Tip.Folders), recordings = 9, recorded = 8, folders = 0))
    }

    @Test fun readerTipOnce() {
        assertEquals(Tip.Pinch, readerTip(emptySet(), 600.0, transcribed = true))
        assertNull(readerTip(setOf(Tip.Pinch), 600.0, transcribed = true))
    }

    @Test fun neverDuringIntroductionWorkOrQuestions() {
        assertTrue(tipsAllowed(introducing = false, working = false, interrupted = false))
        assertFalse(tipsAllowed(introducing = true, working = false, interrupted = false))
        assertFalse(tipsAllowed(introducing = false, working = true, interrupted = false))
        assertFalse(tipsAllowed(introducing = false, working = false, interrupted = true))
    }

    @Test fun doingItMakesTheTipUnnecessary() {
        assertEquals(emptySet<Tip>(), usedTips(imported = false, folders = 0))
        assertEquals(setOf(Tip.Import, Tip.Folders), usedTips(imported = true, folders = 2))
    }

    @Test fun waitsForAStillScreenWithNothingOverIt() {
        assertTrue(tipsCalm(focused = true, started = true, still = true, notice = false))
        assertFalse(tipsCalm(focused = false, started = true, still = true, notice = false))
        assertFalse(tipsCalm(focused = true, started = false, still = true, notice = false))
        assertFalse(tipsCalm(focused = true, started = true, still = false, notice = false))
        assertFalse(tipsCalm(focused = true, started = true, still = true, notice = true))
    }

    @Test fun oneTipInAVisitEvenAfterItCloses() {
        val lit = TipVisit().at("library").showing(Tip.Folders)
        assertEquals(Tip.Folders, lit.lit)
        assertEquals(lit, lit.showing(Tip.Import))
        assertEquals(lit, lit.at("library"))
        assertNull(lit.closed().showing(Tip.Import).lit)
        assertEquals(Tip.Import, lit.closed().at("reader-1").at("library").showing(Tip.Import).lit)
    }

    @Test fun aTouchFirstEndsTheChanceButNotTheLight() {
        assertNull(TipVisit("library").touched().showing(Tip.Folders).lit)
        assertEquals(Tip.Folders, TipVisit("library").showing(Tip.Folders).touched().lit)
    }
}
