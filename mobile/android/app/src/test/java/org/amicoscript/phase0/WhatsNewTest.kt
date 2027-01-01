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
        assertEquals(28, unseenNotes(28, seen = 27, welcomed = true)?.versionCode)
        assertEquals(29, unseenNotes(29, seen = 28, welcomed = true)?.versionCode)
        assertEquals(30, unseenNotes(30, seen = 29, welcomed = true)?.versionCode)
        assertEquals(31, unseenNotes(31, seen = 30, welcomed = true)?.versionCode)
        assertEquals(32, unseenNotes(32, seen = 31, welcomed = true)?.versionCode)
        assertEquals(33, unseenNotes(33, seen = 32, welcomed = true)?.versionCode)
        assertEquals(33, unseenNotes(34, seen = 31, welcomed = true)?.versionCode) // 34 has no notes of its own.
        assertEquals(33, unseenNotes(34, seen = 32, welcomed = true)?.versionCode) // 34 has no notes of its own.
        assertEquals(26, notesFor(26)?.versionCode) // Never the next version's.
    }

    @Test fun seenNotesDoNotComeBack() {
        assertNull(unseenNotes(23, seen = 23, welcomed = true))
    }

    @Test fun aVersionWithoutNotesShowsNothing() {
        assertNull(notesFor(22))
        assertNull(unseenNotes(22, seen = null, welcomed = true))
        assertNull(unseenNotes(34, seen = 33, welcomed = true))
        assertNull("33 waits for its own version", unseenNotes(32, seen = 32, welcomed = true))
    }

    @Test fun notesHaveTwoToFourPoints() {
        for (notes in notesUpTo(Int.MAX_VALUE)) assertTrue(notes.versionName, notes.points.size in 2..4)
    }

    @Test fun earlierVersionsStayInTheGuide() {
        assertEquals(listOf(26, 25, 24, 23), notesUpTo(26).map { it.versionCode })
        assertEquals(notesUpTo(Int.MAX_VALUE).map { it.versionCode }.toSet(), Tip.entries.mapNotNull { it.release }.toSet())
    }
}
