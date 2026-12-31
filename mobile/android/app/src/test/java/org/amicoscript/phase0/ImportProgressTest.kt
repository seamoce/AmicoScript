package org.amicoscript.phase0

import org.junit.Assert.assertEquals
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
}
