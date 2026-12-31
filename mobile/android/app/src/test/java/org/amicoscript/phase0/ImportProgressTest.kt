package org.amicoscript.phase0

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportProgressTest {
    @Test fun phasesAdvanceWithoutReachingOne() {
        var last: Float? = null
        listOf(ImportPhase.Copying(0, 100), ImportPhase.Copying(50, 100), ImportPhase.Copying(100, 100),
            ImportPhase.Preparing(0, 100), ImportPhase.Preparing(50, 100), ImportPhase.Preparing(100, 100),
            ImportPhase.Finishing).forEach { phase ->
            val next = requireNotNull(importFraction(phase, last))
            assertTrue(next >= (last ?: 0f))
            assertTrue(next < 1f)
            last = next
        }
        assertEquals(.97f, last!!, .0001f)
    }

    @Test fun unknownAndWrongMetadataAreIndeterminate() {
        assertNull(importFraction(ImportPhase.Copying(3, null), null))
        assertNull(importFraction(ImportPhase.Copying(3, 2), .1f))
        assertNull(importFraction(ImportPhase.Copying(0, 0), null))
        assertNull(importFraction(ImportPhase.Preparing(1, null), null))
        assertNull(importFraction(ImportPhase.Preparing(0, 0), null))
        assertNull(importFraction(ImportPhase.Preparing(5, -1), null))
    }

    @Test fun positionsOutsideAnEstimatedDurationStayInTheBar() {
        val end = importFraction(ImportPhase.Preparing(100, 100), null)
        assertEquals(end, importFraction(ImportPhase.Preparing(101, 100), null))
        assertEquals(.2f, importFraction(ImportPhase.Preparing(-20, 100), null)!!, .0001f)
    }

    @Test fun knownEstimateDoesNotRegressAfterUnknown() {
        assertEquals(.4f, importFraction(ImportPhase.Preparing(10, 100), .4f)!!, .0001f)
        assertEquals(.97f, importFraction(ImportPhase.Finishing, null)!!, .0001f)
    }

    @Test fun theRowSaysTheStepInWords() {
        fun row(phase: ImportPhase, fraction: Float? = .5f, canceling: Boolean = false) = ImportProgress("import", "Storia moderna, lezione 7.m4a", phase, fraction, canceling = canceling).row()
        assertEquals(ImportRow("Storia moderna, lezione 7", R.string.import_copying, .1f, cancelable = true), row(ImportPhase.Copying(5, 10), .1f))
        assertEquals(R.string.import_preparing, row(ImportPhase.Preparing(5, 10))?.step)
        assertEquals(R.string.import_finishing, row(ImportPhase.Finishing)?.step)
        assertNull("no number without a size", row(ImportPhase.Copying(5, null), null)?.fraction)
        for (phase in listOf(ImportPhase.Copying(5, 10), ImportPhase.Preparing(5, 10), ImportPhase.Finishing))
            assertEquals(ImportRow("Storia moderna, lezione 7", R.string.import_canceling, .5f, cancelable = false), row(phase, canceling = true))
    }

    @Test fun theRowStaysUntilItsRecordingIsListed() {
        val done = ImportProgress("import", "Lezione.m4a", ImportPhase.Finishing, .97f, clip = "new")
        assertEquals(ImportRow("Lezione", R.string.import_finishing, .97f, cancelable = false), done.row(listOf("old")))
        assertNull(done.row(listOf("new", "old")))
        assertNotNull("not the end of another one", done.copy(clip = null).row(listOf("new", "old")))
    }

    @Test fun theRowHasTheNameTheRecordingWillHave() {
        assertEquals("Lezione 3.1", audioTitle("Lezione 3.1.mp3"))
        assertEquals("Senza estensione", audioTitle("Senza estensione"))
        assertEquals(".m4a", audioTitle(".m4a"))
    }
}
