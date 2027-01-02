package org.amicoscript.phase0

import java.text.Normalizer

internal data class TextMatch(val line: Int, val range: IntRange)

private val marks = Regex("\\p{M}+")

/** Lower case without accents, plus the source index of every folded character. */
private fun fold(text: String): Pair<String, IntArray> {
    val out = StringBuilder(text.length)
    val source = ArrayList<Int>(text.length)
    var i = 0
    while (i < text.length) {
        val size = Character.charCount(text.codePointAt(i))
        val char = text.substring(i, i + size)
        val plain = if (size == 1 && char[0].code < 128) char.lowercase()
            else Normalizer.normalize(char, Normalizer.Form.NFD).replace(marks, "").lowercase().replace(marks, "")
        out.append(plain)
        repeat(plain.length) { source.add(i) }
        i += size
    }
    return out.toString() to source.toIntArray()
}

/** Looks for one term, ignoring case and accents. The library and the reader share it, so both find the same words. */
internal class TextSearch(term: String) {
    private val needle = fold(term.trim()).first

    /** Every occurrence in [text], as ranges of the original. */
    fun all(text: String): Sequence<IntRange> = sequence {
        if (needle.isEmpty()) return@sequence
        val (folded, source) = fold(text)
        var at = folded.indexOf(needle)
        while (at >= 0) {
            val next = at + needle.length
            // Include accents written as separate characters after the last letter.
            val end = if (next < source.size) source[next] else text.length
            yield(source[at] until end)
            at = folded.indexOf(needle, next)
        }
    }

    fun first(text: String): IntRange? = all(text).firstOrNull()
    operator fun contains(text: String) = first(text) != null
}

/** Every occurrence, ignoring case and accents. `line` is the index in [lines]. */
internal fun findText(term: String, lines: List<Line>, checkActive: () -> Unit = {}): List<TextMatch> {
    val search = TextSearch(term)
    return buildList {
        lines.forEachIndexed { index, line ->
            checkActive()
            search.all(line.text).forEach { add(TextMatch(index, it)) }
        }
    }
}
