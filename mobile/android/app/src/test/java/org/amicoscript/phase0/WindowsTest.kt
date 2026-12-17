package org.amicoscript.phase0

import org.junit.Assert.*
import org.junit.Test

class WindowsTest {
    private fun speech(vararg words: Word): Line = Line(words.first().start, words.last().end, words.joinToString(" ") { it.word }, words.toList())

    @Test fun ownsOnlyTheMiddleAndRecoversJitterWithoutDeletingRealRepetitions() {
        val first = stitch(listOf(speech(Word("Ciao", .18, .6), Word("border", 25.55, 26.19), Word("cue", 25.9, 26.32), Word("again", 26.35, 26.65))),
            Window.at(0, 54.0), Seam(emptyList(), emptyList()), 0)
        assertEquals("Ciao border", first.lines.single().text)
        val next = stitch(listOf(speech(Word("Border,", 1.77, 2.4), Word("cue", 1.8, 2.15), Word("again", 2.35, 2.65), Word("again", 2.8, 3.1))),
            Window.at(1, 54.0), Seam(first.lines.flatMap(Line::words), first.deferred), 1)
        assertEquals("cue again again", next.lines.single().text)
        assertEquals(listOf(25.9, 26.35, 26.8), next.lines.single().words.map(Word::start))
        assertEquals(1, next.lines.single().id)
        assertFalse(equivalent(Word("sì", 3.0, 3.2), Word("sì", 3.2, 3.3)))
        assertFalse(equivalent(Word("sì", 3.0, 4.0), Word("sì", 3.6, 4.0)))
    }

    @Test fun hourUses139BoundedWindowsWithOriginalOffsets() {
        val windows = (0..138).map { Window.at(it, 3600.0) }
        assertEquals(Window(0.0, 26.0, 0.0, 28.0), windows.first())
        assertEquals(Window(26.0, 52.0, 24.0, 54.0), windows[1])
        assertEquals(3600.0, windows.last().end, 0.0)
        assertTrue(windows.all { it.readEnd - it.readStart <= 30.0 })
        assertTrue(windows.zipWithNext().all { (a, b) -> a.end == b.start })
    }

    @Test fun dropsInvalidTimesAndUsesValidSegmentMidpoints() {
        val result = stitch(listOf(Line(Double.NaN, 4.0, "bad"), Line(1.0, 1.8, "left"), Line(2.2, 2.4, "Finally"), Line(4.0, 5.0, "past EOF")),
            Window.at(2, 54.0), Seam(emptyList(), emptyList()), 4)
        val line = result.lines.single()
        assertEquals("Finally", line.text)
        assertEquals(52.2, line.start, .001)
        assertEquals(4, line.id)
    }

    @Test fun subwordGroupingKeepsEngineTimesAndRejectsBrokenTokenSequences() {
        val pieces = listOf(Word("▁Buon", .3, .4), Word("giorno", .4, .58), Word("▁again", .7, .9))
        assertEquals(listOf(Word("Buongiorno", .3, .58), Word("again", .7, .9)), timedWords(pieces, true))
        assertTrue(timedWords(listOf(Word("bad", -.01, .1)), false).isEmpty())
        assertTrue(timedWords(listOf(Word("two words", .1, .2)), false).isEmpty())
    }
}
