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

    @Test fun segmentWithoutWordTimesDoesNotRepeatTheOwnedPrefixAtTheSeam() {
        // Whisper Base on Redmi, 26 s seam: the left decode has word times, the right uses segment times.
        val first = stitch(listOf(speech(Word("aperta", 23.67, 24.09), Word("una", 24.09, 24.3),
            Word("domanda,", 24.3, 24.91), Word("serve", 24.99, 25.19), Word("un", 25.29, 25.42),
            Word("altro", 25.49, 25.77), Word("teléfono", 25.77, 26.4), Word("per", 26.4, 26.56),
            Word("provare", 26.56, 26.88))), Window.at(0, 32.1828125), Seam(emptyList(), emptyList()), 0)
        val checkpoint = Seam(first.lines.flatMap(Line::words).filter { it.end >= 24.0 }, first.deferred)
        val second = stitch(listOf(Line(0.0, 5.5,
            " una domanda, serve un altro teléfono per provare i riassunti, ne riparliamo marte di prossimo")),
            Window.at(1, 32.1828125), checkpoint, 1)

        assertEquals("aperta una domanda, serve un altro", first.lines.single().text)
        assertEquals(Line(25.77, 29.5, "teléfono per provare i riassunti, ne riparliamo marte di prossimo", id = 1),
            second.lines.single())
    }

    @Test fun fallbackKeepsActualRepetitionAfterTheBoundaryAndDoesNotGuessWithoutAnchors() {
        val window = Window.at(1, 54.0)
        val saved = listOf(Word("Sì", 24.2, 24.5), Word("certo.", 24.55, 24.9))
        val deferred = listOf(Word("sì", 26.1, 26.4), Word("certo", 26.42, 26.8))
        val repeats = Line(.57, 4.0, "sì certo, sì certo, ancora")
        val result = stitch(listOf(repeats), window, Seam(saved, deferred), 7)
        assertEquals(Line(26.1, 28.0, "sì certo, ancora", id = 7), result.lines.single())

        val owned = Line(2.1, 4.0, "sì certo, davvero")
        val ambiguous = repeats.copy(start = 1.1)
        assertEquals(owned.text, stitch(listOf(owned), window, Seam(saved, deferred), 7).lines.single().text)
        assertEquals(ambiguous.text, stitch(listOf(ambiguous), window, Seam(saved, deferred), 7).lines.single().text)
        assertEquals(repeats.text, stitch(listOf(repeats), window, Seam(saved, emptyList()), 7).lines.single().text)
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

    @Test fun whisperBlankMarkerDoesNotBecomeSpeechOrTakeRealWordTimesWithIt() {
        assertNull(withoutWhisperBlankAudio(Line(0.0, 28.0, " [BLANK_AUDIO] ")))
        val word = Word("Ciao", 25.8, 26.4)
        val marker = Word("[BLANK_AUDIO]", 26.5, 28.0)
        val line = Line(25.8, 28.0, " Ciao [BLANK_AUDIO]", listOf(word, marker))
        assertEquals(line.copy(text = "Ciao", words = listOf(word)), withoutWhisperBlankAudio(line))
        assertEquals(line.copy(text = "Ciao", words = emptyList()), withoutWhisperBlankAudio(line.copy(words = emptyList())))
        val ordinary = Line(2.0, 3.0, "[MUSICA] Ciao")
        assertEquals(ordinary, withoutWhisperBlankAudio(ordinary))
    }

    @Test fun subwordGroupingKeepsEngineTimesAndRejectsBrokenTokenSequences() {
        val pieces = listOf(Word("▁Buon", .3, .4), Word("giorno", .4, .58), Word("▁again", .7, .9))
        assertEquals(listOf(Word("Buongiorno", .3, .58), Word("again", .7, .9)), timedWords(pieces, true))
        assertTrue(timedWords(listOf(Word("bad", -.01, .1)), false).isEmpty())
        assertTrue(timedWords(listOf(Word("two words", .1, .2)), false).isEmpty())
    }
}
