package org.amicoscript.phase0

import java.util.Locale
import kotlin.math.abs

internal const val SAMPLE_RATE = 16_000
internal const val OWNED = 26
internal const val CONTEXT = 2
internal const val CHECKPOINT_VERSION = 1

internal data class Word(val word: String, val start: Double, val end: Double)
internal data class Line(val start: Double, val end: Double, val text: String, val words: List<Word> = emptyList(), val id: Int = 0,
                         val edited: Boolean = false)
internal data class Decoded(val lines: List<Line>, val language: String? = null)
internal data class Seam(val saved: List<Word>, val deferred: List<Word>)
internal data class Stitched(val lines: List<Line>, val deferred: List<Word>)
internal data class Window(val start: Double, val end: Double, val readStart: Double, val readEnd: Double) {
    companion object {
        fun at(ordinal: Int, duration: Double): Window {
            val start = ordinal * OWNED.toDouble()
            val end = minOf(duration, start + OWNED)
            return Window(start, end, maxOf(0.0, start - CONTEXT), minOf(duration, end + CONTEXT))
        }
    }
}

/** Port of AmicoCore's ownership rule. Only commit words/segments on the original timeline. */
internal fun stitch(decoded: List<Line>, w: Window, prior: Seam, firstID: Int): Stitched {
    fun valid(start: Double, end: Double) = start.isFinite() && end.isFinite() && end >= start && end >= 0 && start < w.readEnd - w.readStart
    fun absolute(t: Double) = (w.readStart + t).coerceIn(w.readStart, w.readEnd)
    val out = mutableListOf<Line>()
    val deferred = mutableListOf<Word>()
    val candidates = prior.deferred.toMutableList()
    var atSeam = true
    for (segment in decoded.sortedBy { it.start }) {
        val words = segment.words
        val line = if (words.isNotEmpty()) {
            val kept = mutableListOf<Word>()
            for (relative in words) {
                if (!valid(relative.start, relative.end) || relative.word.isBlank()) continue
                val word = Word(relative.word.trim(), absolute(relative.start), absolute(relative.end))
                val midpoint = (word.start + word.end) / 2
                if (midpoint >= w.end) {
                    if (midpoint < w.readEnd) deferred.add(word)
                    continue
                }
                val nearStart = atSeam && word.start < w.start + CONTEXT
                if (nearStart && prior.saved.any { equivalent(it, word) }) continue
                if (midpoint < w.start) {
                    if (nearStart) {
                        val index = candidates.indexOfFirst { equivalent(it, word) }
                        if (index >= 0) kept.add(candidates.removeAt(index))
                    }
                    continue
                }
                atSeam = false
                kept.add(word)
            }
            if (kept.isEmpty()) continue
            val text = if (kept.size != words.size || segment.text.isBlank()) kept.joinToString(" ") { it.word } else segment.text
            Line(kept.first().start, maxOf(kept.first().end, kept.last().end), text, kept)
        } else {
            if (!valid(segment.start, segment.end)) continue
            val start = absolute(segment.start)
            val end = absolute(segment.end)
            val midpoint = (start + end) / 2
            if (midpoint < w.start || midpoint >= w.end) continue
            atSeam = false
            segment.copy(start = start, end = end)
        }
        if (line.text.isNotBlank()) out.add(line.copy(id = firstID + out.size, text = line.text.trim()))
    }
    return Stitched(out, deferred)
}

internal fun equivalent(a: Word, b: Word): Boolean {
    if (minOf(a.end, b.end) <= maxOf(a.start, b.start) || abs(a.start - b.start) >= .6) return false
    fun key(s: String) = s.lowercase(Locale.ROOT).filter(Char::isLetterOrDigit)
    val first = key(a.word)
    return first.isNotEmpty() && first == key(b.word)
}

/** Aggregate genuine subword timing; use no word timings if the sequence is incomplete or invalid. */
internal fun timedWords(tokens: List<Word>, sentencePiece: Boolean, allowPoints: Boolean = false): List<Word> {
    if (tokens.isEmpty() || tokens.any { !it.start.isFinite() || !it.end.isFinite() || it.start < 0 || it.end < it.start }) return emptyList()
    val words = mutableListOf<Word>()
    var current: Word? = null
    for (token in tokens) {
        val raw = if (sentencePiece) token.word.replace('▁', ' ') else token.word
        if (raw.isBlank()) {
            current?.let(words::add)
            current = null
            continue
        }
        // Cannot attribute internal token whitespace to distinct word times.
        if (raw.trim().any(Char::isWhitespace)) return emptyList()
        if (raw.first().isWhitespace() || current == null) {
            current?.let(words::add)
            current = token.copy(word = raw.trim())
        } else {
            current = current.copy(word = current.word + raw.trim(), end = maxOf(current.end, token.end))
        }
        if (raw.last().isWhitespace()) {
            words.add(current)
            current = null
        }
    }
    current?.let(words::add)
    return words.takeIf { list -> list.all { allowPoints || it.end > it.start } && list.zipWithNext().all { (a, b) -> a.start <= b.start } }.orEmpty()
}
