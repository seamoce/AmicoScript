package org.amicoscript.phase0

import org.junit.Assert.assertEquals
import org.junit.Test

class SettledSelectionTest {
    private val library = Selection()
    private val first = Selection("a", "a1")

    @Test fun openingKeepsTheLibraryUntilTheRecordingLoads() {
        assertEquals(library, settled(first, library, null, null))
        assertEquals(first, settled(first, first, "a", "a1"))
    }

    @Test fun switchingVersionKeepsTheLoadedOne() =
        assertEquals(first, settled(Selection("a", "a2"), first, "a", "a1"))

    @Test fun goingBackNeverWaits() = assertEquals(library, settled(library, first, "a", "a1"))

    @Test fun sameRecordingAppliesTheRequestAtOnce() {
        val hit = Selection("a", "a1", line = 7)
        assertEquals(hit, settled(hit, first, "a", "a1"))
        assertEquals(Selection("a"), settled(Selection("a"), Selection("a", review = Review.Recorded), "a", null))
    }

    @Test fun aMissingRecordingDoesNotHoldTheOldScreen() {
        val gone = Selection("gone")
        assertEquals(gone, settled(gone, gone, null, null))
    }
}
