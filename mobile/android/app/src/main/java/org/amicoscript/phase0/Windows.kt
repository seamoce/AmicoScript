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
internal data class Decoded(val lines: List<Line>, val language: String? = null, val heard: List<HeardPhrase> = emptyList())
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
            val trim = if (atSeam && start < w.start) trimFallbackPrefix(segment.text, start, end, w, prior) else null
            atSeam = false
            segment.copy(start = trim?.second ?: start, end = end, text = trim?.first ?: segment.text)
        }
        if (line.text.isNotBlank()) out.add(line.copy(id = firstID + out.size, text = line.text.trim()))
    }
    return Stitched(out, deferred)
}

private const val TIMING_JITTER = .6
private val textWord = Regex("\\S+")

/** An untimed segment can carry left context. Trim only a timed, unambiguous bridge across ownership. */
private fun trimFallbackPrefix(text: String, start: Double, end: Double, w: Window, prior: Seam): Pair<String, Double>? {
    val parts = textWord.findAll(text).toList()
    val saved = prior.saved.takeLastWhile { it.end >= w.readStart }
    val anchors = prior.deferred.take(2)
    // The left decode must also have heard the first two surviving words on the right, with real timings.
    if (anchors.size < 2 || anchors.first().start < start || anchors.first().start >= w.start + CONTEXT || anchors.last().end > end ||
        anchors.any { it.end <= it.start || (it.start + it.end) / 2 < w.start }) return null
    val count = (2..minOf(saved.size, parts.size - anchors.size)).filter { n ->
        val suffix = saved.takeLast(n)
        abs(suffix.first().start - start) < TIMING_JITTER && suffix.first().start >= w.readStart &&
            suffix.last().end <= anchors.first().start &&
            (suffix + anchors).zip(parts).all { (word, part) -> sameWord(word.word, part.value) }
    }.singleOrNull() ?: return null
    return text.substring(parts[count].range.first) to anchors.first().start
}

private fun sameWord(a: String, b: String): Boolean {
    fun key(s: String) = s.lowercase(Locale.ROOT).filter(Char::isLetterOrDigit)
    val first = key(a)
    return first.isNotEmpty() && first == key(b)
}

internal fun equivalent(a: Word, b: Word): Boolean =
    minOf(a.end, b.end) > maxOf(a.start, b.start) && abs(a.start - b.start) < TIMING_JITTER && sameWord(a.word, b.word)

private val whisperBlankAudio = Regex("\\s*\\[BLANK_AUDIO\\]\\s*", RegexOption.IGNORE_CASE)

/** Strip an output marker, not audio. Speech around it keeps its genuine word or segment times. */
internal fun withoutWhisperBlankAudio(line: Line): Line? {
    if (!whisperBlankAudio.containsMatchIn(line.text)) return line
    val text = whisperBlankAudio.replace(line.text, " ").trim()
    if (text.isEmpty()) return null
    val words = line.words.filterNot { whisperBlankAudio.matches(it.word) }
        .takeIf { it.joinToString(" ", transform = Word::word) == text }.orEmpty()
    return line.copy(text = text, words = words)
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
