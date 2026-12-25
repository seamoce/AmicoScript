package org.amicoscript.phase0

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MomentsTest {
    private fun line(id: Int, start: Double, end: Double) = Line(start, end, "line $id", id = id)
    private val lines = listOf(line(1, 2.0, 5.0), line(2, 5.0, 9.0), line(3, 12.0, 15.0))

    @Test fun `a moment maps to the line that contains it or the nearest earlier one`() {
        assertEquals(1, momentLine(3.0, lines)?.id)
        assertEquals("a boundary belongs to the line that starts there", 2, momentLine(5.0, lines)?.id)
        assertEquals("before the first line", 1, momentLine(0.5, lines)?.id)
        assertEquals("in a gap", 2, momentLine(10.0, lines)?.id)
        assertEquals("after the last line", 3, momentLine(99.0, lines)?.id)
        assertNull(momentLine(4.0, emptyList()))
    }

    @Test fun `a moment follows its time across a new transcription with other boundaries`() {
        val first = Moment(clip = "c", at = 7.0, bookmarked = true, created = 1)
        val second = Moment(clip = "c", at = 7.5, bookmarked = false, note = "Ask again", created = 2)
        val before = listOf(line(0, 0.0, 4.0), line(1, 6.0, 12.0))
        val after = listOf(line(10, 0.0, 3.0), line(11, 3.0, 6.9), line(12, 6.9, 7.2), line(13, 7.2, 12.0))
        assertEquals(mapOf(1 to listOf(first, second)), momentsByLine(listOf(second, first), before))
        assertEquals(mapOf(12 to listOf(first), 13 to listOf(second)), momentsByLine(listOf(first, second), after))
    }

    @Test fun `blank text is no text and only a bookmark keeps a name`() {
        val moment = Moment(clip = "c", at = 1.0, bookmarked = false, name = "Port", note = "  \n ").normalized()
        assertTrue(moment.isEmpty)
        assertNull(moment.name)
        assertEquals("Port", Moment(clip = "c", at = 1.0, bookmarked = true, name = "  Port ").normalized().name)
    }

    @Test fun `export escapes markdown and keeps time order`() {
        val text = renderMoments("Interview *draft*", listOf(
            MomentEntry(712.0, "Me", "Note", null, "Call the port\nfor 2024 #numbers"),
            MomentEntry(24.0, "Maria R.", "Container data", "The office, three years ago. <old>", "Ask for the date."),
            MomentEntry(3725.0, null, "- list", "", null)))
        assertEquals("# Interview \\*draft\\*\n\n" +
            "## 0:24 · Maria R. · Container data\n\n> The office, three years ago. \\<old\\>\n\nAsk for the date.\n\n" +
            "## 11:52 · Me · Note\n\nCall the port  \nfor 2024 \\#numbers\n\n" +
            "## 1:02:05 · \\- list\n", text)
    }
}
