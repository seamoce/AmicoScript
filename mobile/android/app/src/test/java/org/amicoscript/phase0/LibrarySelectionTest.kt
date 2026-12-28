package org.amicoscript.phase0

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LibrarySelectionTest {
    private val shown = listOf("a", "b")

    @Test fun selectionCanStartEmptyButEndsWithItsLastRecording() {
        assertEquals(listOf("a"), togglePick(null, "a"))
        assertEquals(listOf("a"), togglePick(emptyList(), "a"))
        assertEquals(listOf("b"), togglePick(listOf("a", "b"), "a"))
        assertNull(togglePick(listOf("a"), "a"))
    }

    @Test fun onlyShownRecordingsStaySelected() {
        assertNull(shownPicks(null, shown))
        assertEquals(emptyList<String>(), shownPicks(emptyList(), shown))
        assertEquals(listOf("b"), shownPicks(listOf("b", "gone"), shown))
        assertNull(shownPicks(listOf("gone"), shown))
        assertNull(shownPicks(emptyList(), emptyList()))
    }
}
