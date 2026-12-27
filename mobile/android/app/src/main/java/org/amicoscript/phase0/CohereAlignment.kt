package org.amicoscript.phase0

import java.io.ByteArrayOutputStream
import java.text.Normalizer
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * Local frontend and word timing for Cohere Transcribe 2 Nano. Kotlin port of CohereAsrFeatureExtractor and
 * CohereAsrV2Processor in Hugging Face Transformers 5.27.1 (Apache-2.0), without its 1e-5 dither.
 */

internal object CohereMel {
    const val BANDS = 128
    private const val HOP = SAMPLE_RATE / 100
    private const val FFT = 512
    private const val WINDOW = 400
    private const val FLOOR = 1.0 / (1 shl 24)
    private val hann = DoubleArray(WINDOW) { .5 - .5 * cos(2 * PI * it / (WINDOW - 1)) }
    private val cosines = DoubleArray(FFT / 2) { cos(2 * PI * it / FFT) }
    private val sines = DoubleArray(FFT / 2) { -sin(2 * PI * it / FFT) }
    private val reversed = IntArray(FFT) { Integer.reverse(it) ushr (Integer.numberOfLeadingZeros(FFT) + 1) }
    private val filters = slaneyFilters()

    fun frames(samples: Int) = samples / HOP

    /** Row-major [frames + 1, 128]. The reference frontend also passes one zero row after the valid frames. */
    fun features(pcm: FloatArray): FloatArray {
        val frames = frames(pcm.size)
        require(frames >= 2)
        val out = FloatArray((frames + 1) * BANDS)
        val re = DoubleArray(FFT)
        val im = DoubleArray(FFT)
        val power = DoubleArray(FFT / 2 + 1)
        val pad = (FFT - WINDOW) / 2
        for (t in 0 until frames) {
            re.fill(0.0)
            im.fill(0.0)
            for (i in 0 until WINDOW) {
                val at = t * HOP + i - WINDOW / 2
                if (at !in pcm.indices) continue
                val emphasized = pcm[at] - if (at == 0) 0f else .97f * pcm[at - 1]
                re[reversed[i + pad]] = emphasized * hann[i]
            }
            fft(re, im)
            for (k in power.indices) power[k] = re[k] * re[k] + im[k] * im[k]
            for ((band, filter) in filters.withIndex()) {
                var sum = 0.0
                for (k in filter.weights.indices) sum += filter.weights[k] * power[filter.first + k]
                out[t * BANDS + band] = ln(sum + FLOOR).toFloat()
            }
        }
        for (band in 0 until BANDS) {
            var mean = 0.0
            for (t in 0 until frames) mean += out[t * BANDS + band]
            mean /= frames
            var variance = 0.0
            for (t in 0 until frames) variance += (out[t * BANDS + band] - mean).let { it * it }
            val scale = sqrt(variance / (frames - 1)) + 1e-5
            for (t in 0 until frames) out[t * BANDS + band] = ((out[t * BANDS + band] - mean) / scale).toFloat()
        }
        return out
    }

    private fun fft(re: DoubleArray, im: DoubleArray) {
        var half = 1
        while (half < FFT) {
            for (base in 0 until FFT step 2 * half) for (j in 0 until half) {
                val a = base + j
                val b = a + half
                val k = j * (FFT / 2 / half)
                val r = re[b] * cosines[k] - im[b] * sines[k]
                val i = im[b] * cosines[k] + re[b] * sines[k]
                re[b] = re[a] - r
                im[b] = im[a] - i
                re[a] += r
                im[a] += i
            }
            half *= 2
        }
    }

    private class Filter(val first: Int, val weights: DoubleArray)

    private fun slaneyFilters(): List<Filter> {
        val step = ln(6.4) / 27
        fun mel(hz: Double) = if (hz < 1000) hz * 3 / 200 else 15 + ln(hz / 1000) / step
        fun hz(mel: Double) = if (mel < 15) mel * 200 / 3 else 1000 * exp(step * (mel - 15))
        val top = mel(SAMPLE_RATE / 2.0)
        val edges = DoubleArray(BANDS + 2) { hz(top * it / (BANDS + 1)) }
        return List(BANDS) { band ->
            val (low, center, high) = edges.slice(band..band + 2)
            val weights = DoubleArray(FFT / 2 + 1) {
                val f = it * SAMPLE_RATE.toDouble() / FFT
                maxOf(0.0, minOf((f - low) / (center - low), (high - f) / (high - center))) * 2 / (high - low)
            }
            val first = weights.indexOfFirst { it > 0 }.coerceAtLeast(0)
            Filter(first, weights.copyOfRange(first, maxOf(first, weights.indexOfLast { it > 0 } + 1)))
        }
    }
}

private const val WORD_START = "▁"
private val bytePiece = Regex("<0x([0-9A-F]{2})>")

/** Token ids to text. Special tokens carry no speech. */
internal class CohereText(vocabulary: Map<String, Int>, special: Set<Int>) {
    private val pieces = vocabulary.entries.filter { it.value !in special }.associate { it.value to it.key }

    fun decode(ids: IntArray): String {
        val bytes = ByteArrayOutputStream()
        for (id in ids) {
            val piece = pieces[id] ?: continue
            val byte = bytePiece.matchEntire(piece)
            if (byte != null) bytes.write(byte.groupValues[1].toInt(16)) else bytes.write(piece.replace(WORD_START, " ").encodeToByteArray())
        }
        return bytes.toByteArray().decodeToString().trim()
    }
}

/** The word timing head's own BPE vocabulary; [blank] is its bare word-start marker. */
internal class CohereLabels(private val vocabulary: Map<String, Int>, merges: List<Pair<String, String>>) {
    val blank = vocabulary.getValue(WORD_START)
    private val ranks = merges.withIndex().associate { (rank, pair) -> pair to rank }

    /** Empty when there is nothing to hear, such as a lone dash. */
    fun encode(word: String): List<Int> {
        val spoken = Normalizer.normalize(word, Normalizer.Form.NFKC).lowercase(Locale.ROOT).replace("ß", "ss").replace('ς', 'σ')
            .replace(arabicDecimal, ".").replace(unspoken) { it.groupValues[1] }.trim()
        if (spoken.isEmpty()) return emptyList()
        val pieces = mutableListOf(WORD_START)
        for (point in spoken.codePoints().toArray()) {
            val piece = if (Character.isWhitespace(point)) WORD_START else String(Character.toChars(point))
            if (piece in vocabulary) pieces.add(piece)
            else piece.encodeToByteArray().mapTo(pieces) { "<0x%02X>".format(Locale.ROOT, it.toInt() and 255) }
        }
        while (true) {
            val best = (0 until pieces.lastIndex).minByOrNull { ranks[pieces[it] to pieces[it + 1]] ?: Int.MAX_VALUE } ?: break
            if (pieces[best] to pieces[best + 1] !in ranks) break
            pieces[best] += pieces.removeAt(best + 1)
        }
        return pieces.map { vocabulary[it] ?: 0 }.filter { it != blank }
    }

    private companion object {
        const val DIGIT = "[\\p{Nd}\\p{No}]"
        val arabicDecimal = Regex("(?<=$DIGIT)\u066B(?=$DIGIT)")
        // The head has no labels for punctuation or symbols, except a decimal point (group 1).
        val unspoken = Regex("((?<=$DIGIT)\\.(?=$DIGIT))|[\\p{C}\\p{P}\\p{S}]")
    }
}

internal data class LabeledWord(val word: String, val labels: List<Int>)

private val spaces = Regex("\\s+")
private val phraseEnd = Regex("(?<=[。！？、，])")

/** Words that can be timed. One without labels stays attached to its neighbour, so no text is lost. */
internal fun labeledWords(text: String, encode: (String) -> List<Int>): List<LabeledWord> {
    val letters = text.codePoints().filter(Character::isLetter).toArray()
    val unspaced = letters.count { Character.UnicodeScript.of(it) in unspacedScripts } * 2 > letters.size
    // Chinese and Japanese have no spaces; time their phrases rather than one window-long word.
    val parts = (if (unspaced) text.split(phraseEnd).flatMap { it.trim().split(spaces) } else text.trim().split(spaces)).filter(String::isNotEmpty)
    val words = mutableListOf<LabeledWord>()
    var prefix = ""
    for (part in parts) {
        val labels = encode(part)
        when {
            labels.isNotEmpty() -> { words.add(LabeledWord(prefix + part, labels)); prefix = "" }
            words.isEmpty() -> prefix += "$part "
            else -> words.add(words.removeAt(words.lastIndex).let { it.copy(word = "${it.word} $part") })
        }
    }
    return words
}

private val unspacedScripts = setOf(Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA)

private const val PAUSE_SECONDS = 1.0

/** As [timedLines], but a line, and so an SRT cue, never spans a real pause. */
internal fun spokenLines(text: String, words: List<Word>): List<Line> {
    if (words.joinToString(" ") { it.word } != text) return timedLines(text, words)
    val runs = mutableListOf(mutableListOf(words.first()))
    for ((before, word) in words.zipWithNext()) {
        if (word.start - before.end >= PAUSE_SECONDS) runs.add(mutableListOf(word)) else runs.last().add(word)
    }
    return runs.flatMap { run -> timedLines(run.joinToString(" ") { it.word }, run) }
}

private const val STRIDE = 8 // spectrogram frames (10 ms) per label row (80 ms)

/**
 * CTC forced alignment, then word edges refined on the 10 ms boundary head. Null if the window is too short for its
 * text: never spread words evenly. [score] is a log-probability by row and class, [edges] holds (start, end) logits.
 */
internal fun alignWords(words: List<LabeledWord>, frames: Int, blank: Int, score: (Int, Int) -> Float, edges: FloatArray?): List<Word>? {
    val labels = words.flatMap { it.labels }
    if (labels.isEmpty()) return null
    val rows = (frames + STRIDE - 1) / STRIDE
    val needed = labels.size + labels.zipWithNext().count { (a, b) -> a == b }
    // Very fast speech: split each row in two, as the reference does.
    val split = (1..2).firstOrNull { rows * it >= needed } ?: return null
    val spans = ctcSpans(labels, rows * split, blank) { row, label -> score(row / split, label) }
    val step = STRIDE / split
    var next = 0
    val coarse = words.map { word ->
        val first = spans[next]
        next += word.labels.size
        first.first * step to minOf(frames, spans[next - 1].second * step)
    }
    val placed = edges?.let { placeEdges(it, frames, coarse) } ?: coarse
    return words.zip(placed) { word, (start, end) -> Word(word.word, minOf(start, end) / 100.0, end / 100.0) }
}

/** Viterbi path over blank-separated labels; each label's [start, end) rows. */
private fun ctcSpans(labels: List<Int>, rows: Int, blank: Int, score: (Int, Int) -> Float): List<Pair<Int, Int>> {
    val states = IntArray(2 * labels.size + 1) { if (it % 2 == 0) blank else labels[it / 2] }
    val steps = Array(rows) { ByteArray(states.size) }
    var previous = FloatArray(states.size) { Float.NEGATIVE_INFINITY }
    var current = FloatArray(states.size)
    previous[0] = 0f
    for (row in 0 until rows) {
        for (s in states.indices) {
            var from = s
            if (s > 0 && previous[s - 1] > previous[from]) from = s - 1
            if (s > 1 && states[s] != blank && states[s] != states[s - 2] && previous[s - 2] > previous[from]) from = s - 2
            current[s] = previous[from] + score(row, states[s])
            steps[row][s] = (s - from).toByte()
        }
        previous = current.also { current = previous }
    }
    val starts = IntArray(labels.size)
    val ends = IntArray(labels.size)
    var state = if (previous[states.lastIndex] > previous[states.lastIndex - 1]) states.lastIndex else states.lastIndex - 1
    for (row in rows - 1 downTo 0) {
        if (state % 2 == 1) {
            starts[state / 2] = row
            if (ends[state / 2] == 0) ends[state / 2] = row + 1
        }
        state -= steps[row][state]
    }
    return starts.zip(ends)
}

private const val EDGE_WINDOW = 48
private const val EDGE_PENALTY = .05
private const val SHORTEST_WORD = 6

/** Ordered, non-overlapping edges near the CTC ones that best match the boundary head. Null if none fit. */
private fun placeEdges(logits: FloatArray, frames: Int, anchors: List<Pair<Int, Int>>): List<Pair<Int, Int>>? {
    check(logits.size >= 2 * frames)
    fun logSigmoid(x: Double) = if (x < 0) x - ln(1 + exp(x)) else -ln(1 + exp(-x))
    class Column(val low: Int, val values: DoubleArray, val from: IntArray) {
        /** Index of the best value up to each position, the latest one on ties. */
        val best = IntArray(values.size).also { for (i in 1 until it.size) it[i] = if (values[i] >= values[it[i - 1]]) i else it[i - 1] }
    }
    val columns = mutableListOf<Column>()
    for (edge in 0 until 2 * anchors.size) {
        val kind = edge % 2
        val anchor = anchors[edge / 2].let { if (kind == 0) it.first else it.second }
        val low = maxOf(0, anchor - EDGE_WINDOW)
        val high = minOf(frames, anchor + EDGE_WINDOW) // the last word may end after the last frame
        if (low > high) return null
        val before = columns.lastOrNull()
        val from = IntArray(high - low + 1)
        val values = DoubleArray(from.size) { i ->
            val at = low + i
            val own = logSigmoid(logits[2 * minOf(at, frames - 1) + kind].toDouble()) - EDGE_PENALTY * abs(at - anchor)
            if (before == null) own else {
                val latest = minOf(at - kind * SHORTEST_WORD - before.low, before.values.lastIndex)
                if (latest < 0) Double.NEGATIVE_INFINITY
                else { from[i] = before.best[latest]; own + before.values[from[i]] }
            }
        }
        if (values.all { it == Double.NEGATIVE_INFINITY }) return null
        columns.add(Column(low, values, from))
    }
    val path = IntArray(columns.size)
    var index = columns.last().values.let { v -> v.indices.maxByOrNull { v[it] }!! }
    for (edge in columns.indices.reversed()) {
        path[edge] = columns[edge].low + index
        index = columns[edge].from[index]
    }
    return anchors.indices.map { path[2 * it] to path[2 * it + 1] }
}
