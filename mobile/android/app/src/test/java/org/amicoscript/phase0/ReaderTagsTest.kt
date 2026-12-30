package org.amicoscript.phase0

import org.junit.Assert.assertEquals
import org.junit.Test

class ReaderTagsTest {
    private fun fit(vararg widths: Int, room: Int) = tagsThatFit(widths.toList(), gap = 8, room = room) { 40 }

    @Test fun allOfThemWhenThereIsRoom() {
        assertEquals(0, fit(room = 100))
        assertEquals(2, fit(50, 42, room = 100))
    }

    @Test fun theLabelOfTheOthersNeedsRoomToo() {
        assertEquals(2, fit(50, 50, 50, room = 156))
        assertEquals(1, fit(50, 50, 50, room = 155))
    }

    @Test fun theFirstIsNeverHidden() {
        assertEquals(1, fit(300, 50, room = 100))
        assertEquals(1, fit(300, room = 100))
    }
}
