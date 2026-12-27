package org.amicoscript.phase0

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class CohereAlignmentTest {
    private val vocabulary = (listOf("▁", "c", "i", "a", "o", "▁c", "ia", "1", "2", ".", "s", "<0xC5>", "<0x93>")).withIndex().associate { it.value to it.index }
    private val labels = CohereLabels(vocabulary, listOf("▁" to "c", "i" to "a"))
    private fun ids(vararg pieces: String) = pieces.map(vocabulary::getValue)

    @Test fun labelsFollowMergesAndDropWhatIsNotSpoken() {
        assertEquals(ids("▁c", "ia", "o"), labels.encode("Ciao,"))
        assertEquals(ids("1", ".", "2"), labels.encode("(1.2)."))
        assertEquals(ids("<0xC5>", "<0x93>"), labels.encode("œ"))
        assertEquals(ids("s", "s"), labels.encode("ß"))
        assertTrue(labels.encode("—").isEmpty())
        assertTrue(labels.encode("😀").isEmpty())
    }

    @Test fun textDecodingJoinsBytesAndSkipsSpecialTokens() {
        val text = CohereText(mapOf("<|end|>" to 0, "▁c" to 1, "ia" to 2, "o" to 3, "<0xC3>" to 4, "<0xA8>" to 5, "▁" to 6), setOf(0))
        assertEquals("ciao è", text.decode(intArrayOf(0, 1, 2, 3, 6, 4, 5, 0)))
        assertEquals("", text.decode(intArrayOf()))
    }

    @Test fun wordsWithoutLabelsStayInTheTextAndPhrasesReplaceMissingSpaces() {
        val words = labeledWords("— ciao … a", labels::encode)
        assertEquals(listOf("— ciao …", "a"), words.map { it.word })
        assertTrue(labeledWords("… —", labels::encode).isEmpty())
        assertEquals(listOf("今日は、", "会議です。", "はい"), labeledWords("今日は、会議です。はい") { listOf(1) }.map { it.word })
    }

    /** One label is certain on each row; everything else is unlikely. */
    private fun path(vararg rows: Int) = { row: Int, label: Int -> if (rows[row] == label) 0f else -20f }

    @Test fun wordTimesComeFromTheLabelRows() {
        val words = listOf(LabeledWord("uno", listOf(1, 2)), LabeledWord("due", listOf(2)))
        val aligned = requireNotNull(alignWords(words, 61, 0, path(0, 1, 2, 0, 2, 2, 0, 0), null))
        assertEquals(listOf(Word("uno", .08, .24), Word("due", .32, .48)), aligned)
        // The last row reaches past the audio.
        assertEquals(.61, requireNotNull(alignWords(words, 61, 0, path(0, 1, 2, 0, 0, 0, 0, 2), null)).last().end, 0.0)
    }

    @Test fun boundaryHeadMovesEdgesWithoutOverlap() {
        val words = listOf(LabeledWord("uno", listOf(1)), LabeledWord("due", listOf(2)))
        val edges = FloatArray(2 * 64) { -10f }
        for ((frame, kind) in listOf(5 to 0, 21 to 1, 21 to 0, 47 to 1)) edges[2 * frame + kind] = 10f
        val aligned = requireNotNull(alignWords(words, 64, 0, path(0, 1, 0, 2, 0, 0, 0, 0), edges))
        assertEquals(listOf(Word("uno", .05, .21), Word("due", .21, .47)), aligned)
    }

    @Test fun fastSpeechSplitsRowsAndImpossibleTextIsNotTimed() {
        val words = List(3) { LabeledWord("w$it", listOf(it + 1)) }
        val aligned = requireNotNull(alignWords(words, 16, 0, { _, _ -> -1f }, null))
        assertEquals(3, aligned.size)
        assertTrue(aligned.zipWithNext().all { (a, b) -> a.end <= b.start } && aligned.all { it.end > it.start })
        assertNull(alignWords(words, 8, 0, { _, _ -> -1f }, null))
        assertNull(alignWords(emptyList(), 80, 0, { _, _ -> -1f }, null))
    }

    @Test fun linesBreakAtPausesAndKeepEveryWord() {
        val words = List(12) { Word("w$it", it + if (it < 2) 0.0 else 5.0, it + .9 + if (it < 2) 0.0 else 5.0) }
        val text = words.joinToString(" ") { it.word }
        val lines = spokenLines(text, words)
        assertEquals(listOf(2, 9, 1), lines.map { it.words.size })
        assertEquals(text, lines.joinToString(" ") { it.text })
        assertEquals(1.9, lines.first().end, 1e-9)
        assertEquals("other text", spokenLines("other text", words).single().text)
    }

    @Test fun melIsNormalizedPerBandWithOnePaddingRow() {
        val pcm = FloatArray(SAMPLE_RATE) { if (it < SAMPLE_RATE / 2) 0f else (.3 * sin(2 * PI * 1000 * it / SAMPLE_RATE)).toFloat() }
        val mel = CohereMel.features(pcm)
        assertEquals(101 * CohereMel.BANDS, mel.size)
        assertTrue(mel.all(Float::isFinite))
        assertTrue(mel.takeLast(CohereMel.BANDS).all { it == 0f })
        for (band in 0 until CohereMel.BANDS) assertTrue(abs((0 until 100).sumOf { mel[it * CohereMel.BANDS + band].toDouble() }) < .01)
        assertTrue(CohereMel.features(FloatArray(SAMPLE_RATE)).all { it == 0f })
    }
}
