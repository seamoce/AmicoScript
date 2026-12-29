package org.amicoscript.phase0

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsNewTest {
    @Test fun aFreshInstallShowsNothing() {
        assertNull(unseenNotes(23, seen = null, welcomed = false))
        assertNull(unseenNotes(23, seen = 23, welcomed = true)) // Stored when the introduction ends.
    }

    @Test fun anUpdateFrom22HasNothingStoredAndShowsTheNotes() {
        assertEquals(23, unseenNotes(23, seen = null, welcomed = true)?.versionCode)
    }

    @Test fun anUpdateWithAnOlderVersionStoredShowsTheNotes() {
        assertEquals(23, unseenNotes(23, seen = 22, welcomed = true)?.versionCode)
        assertEquals(24, unseenNotes(24, seen = 23, welcomed = true)?.versionCode)
        assertEquals(24, unseenNotes(24, seen = 22, welcomed = true)?.versionCode) // 23 was skipped.
        assertEquals(25, unseenNotes(25, seen = 24, welcomed = true)?.versionCode)
        assertEquals(26, unseenNotes(26, seen = 25, welcomed = true)?.versionCode)
        assertEquals(27, unseenNotes(27, seen = 26, welcomed = true)?.versionCode)
        assertEquals(27, unseenNotes(28, seen = 26, welcomed = true)?.versionCode) // 28 has no notes of its own.
        assertEquals(26, notesFor(26)?.versionCode) // Never the next version's.
    }

    @Test fun seenNotesDoNotComeBack() {
        assertNull(unseenNotes(23, seen = 23, welcomed = true))
    }

    @Test fun aVersionWithoutNotesShowsNothing() {
        assertNull(notesFor(22))
        assertNull(unseenNotes(22, seen = null, welcomed = true))
        assertNull(unseenNotes(28, seen = 27, welcomed = true))
    }

    @Test fun notesHaveTwoToFourPoints() {
        assertTrue(notesFor(Int.MAX_VALUE)!!.points.size in 2..4)
    }
}
