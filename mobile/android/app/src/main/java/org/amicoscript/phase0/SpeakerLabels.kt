package org.amicoscript.phase0

import java.util.UUID
import kotlin.math.roundToInt

internal data class VoiceTurn(val start: Double, val end: Double, val voice: String) {
    fun overlap(start: Double, end: Double) = (minOf(this.end, end) - maxOf(this.start, start)).coerceAtLeast(0.0)
}

internal data class VoiceOverride(val line: Int, val anchor: VoiceTurn)

/** An empty name represents the localized “Me”. Empty voices records a successful single-voice scan. */
internal data class SpeakerLabels(
    val voices: List<String> = emptyList(),
    val turns: List<VoiceTurn> = emptyList(),
    val assignments: Map<Int, String> = emptyMap(),
    val names: Map<String, String> = emptyMap(),
    val confirmed: Boolean = false,
    val overrides: List<VoiceOverride> = emptyList(),
    val merged: Set<String> = emptySet(),
) {
    /** False when no voice was recognised: then no line shows a name. */
    val namesLines get() = assignments.isNotEmpty()

    fun name(voice: String, name: String): SpeakerLabels {
        if (voice !in voices) return this
        val update = names.toMutableMap()
        voices.firstOrNull { it != voice && update[it] == name }?.let { other ->
            val old = update[voice]
            if (old == null) update.remove(other) else update[other] = old
        }
        update[voice] = name
        return copy(names = update)
    }

    fun reassign(line: Line, voice: String): SpeakerLabels = if (voice !in voices) this else copy(
        assignments = assignments + (line.id to voice),
        overrides = overrides.filterNot { it.line == line.id } + VoiceOverride(line.id, VoiceTurn(line.start, line.end, voice)),
    )

    fun merge(source: String, target: String): SpeakerLabels {
        if (source == target || source !in voices || target !in voices) return this
        fun moved(turn: VoiceTurn) = if (turn.voice == source) turn.copy(voice = target) else turn
        val update = (names - source).toMutableMap()
        if (target !in update) names[source]?.let { update[target] = it }
        return copy(voices = voices - source, turns = turns.map(::moved), names = update,
            assignments = assignments.mapValues { if (it.value == source) target else it.value },
            overrides = overrides.map { it.copy(anchor = moved(it.anchor)) }, merged = merged - source + target)
    }

    fun percent(voice: String): Int {
        val total = turns.sumOf { it.end - it.start }
        return if (total <= 0) 0 else (100 * turns.filter { it.voice == voice }.sumOf { it.end - it.start } / total).roundToInt()
    }

    /** Subtract other voices and cap the longest clean excerpt at five seconds. */
    fun sample(voice: String): VoiceTurn? {
        var best: VoiceTurn? = null
        fun consider(start: Double, end: Double) {
            if (end - start > (best?.let { it.end - it.start } ?: 0.0)) best = VoiceTurn(start, end, voice)
        }
        val others = turns.filterNot { it.voice == voice }
        for (turn in turns) {
            if (turn.voice != voice) continue
            var start = turn.start
            for (other in others) {
                if (other.start >= turn.end) break
                if (other.end <= start) continue
                if (other.start > start) consider(start, other.start)
                start = maxOf(start, other.end)
            }
            consider(start, turn.end)
        }
        return best?.let { it.copy(end = minOf(it.end, it.start + 5.0)) }
    }

    fun quote(sample: VoiceTurn, lines: List<Line>): String? = lines
        .maxByOrNull { sample.overlap(it.start, it.end) }
        ?.takeIf { sample.overlap(it.start, it.end) > 0 }?.text

    companion object {
        /** Model cluster IDs are ephemeral. Match by audio overlap; carry manual edits by timestamps. */
        fun build(input: List<VoiceTurn>, lines: List<Line>, people: List<String>?, previous: SpeakerLabels? = null,
                  sameVersion: Boolean = false): SpeakerLabels? {
            val raw = input.filter { it.start.isFinite() && it.end.isFinite() && it.end > it.start }.sortedBy { it.start }
            val detected = raw.map(VoiceTurn::voice).distinct()
            if (detected.size < 2 || lines.isEmpty()) return null
            val mapping = mutableMapOf<String, String>()
            if (previous != null) {
                val index = TurnIndex(previous.turns)
                val scores = mutableMapOf<Pair<String, String>, Double>()
                for (turn in raw) for ((old, time) in index.totals(turn.start, turn.end)) {
                    scores.merge(turn.voice to old, time, Double::plus)
                }
                val pairs = detected.flatMap { new -> previous.voices.mapNotNull { old ->
                    scores[new to old]?.let { Triple(new, old, it) }
                } }.sortedByDescending { it.third }
                val used = mutableSetOf<String>()
                for ((new, old) in pairs) if (new !in mapping && used.add(old)) mapping[new] = old
                for (new in detected) if (new !in mapping) {
                    val best = pairs.firstOrNull { it.first == new }?.second
                    if (best != null && best in previous.merged) mapping[new] = best
                }
            }
            for (voice in detected) mapping.getOrPut(voice) { UUID.randomUUID().toString() }
            val turns = raw.map { it.copy(voice = mapping.getValue(it.voice)) }
            val active = turns.map(VoiceTurn::voice).distinct()
            val voices = (active + previous?.overrides.orEmpty().map { it.anchor.voice }).distinct()
            val names = previous?.names.orEmpty().filterKeys { it in voices }.toMutableMap()
            val available = people?.let { listOf("") + it }.orEmpty().filterNot { it in names.values }.iterator()
            for (voice in active) if (voice !in names && voice !in previous?.voices.orEmpty() && available.hasNext()) names[voice] = available.next()
            val order = active.withIndex().associate { it.value to it.index }
            val index = TurnIndex(turns)
            val assignments = mutableMapOf<Int, String>()
            for (line in lines) {
                val winner = index.totals(line.start, line.end).entries.maxWithOrNull(
                    compareBy<Map.Entry<String, Double>> { it.value }.thenByDescending { order.getValue(it.key) })
                winner?.let { assignments[line.id] = it.key }
            }
            val claimed = mutableSetOf<Int>()
            val edits = previous?.overrides.orEmpty().mapNotNull { edit ->
                val line = if (sameVersion) lines.firstOrNull { it.id == edit.line }
                else lines.asSequence().filter { it.id !in claimed && edit.anchor.overlap(it.start, it.end) > 0 }
                    .maxByOrNull { edit.anchor.overlap(it.start, it.end) }
                line?.let {
                    claimed.add(it.id)
                    assignments[it.id] = edit.anchor.voice
                    edit.copy(line = it.id)
                }
            }
            return SpeakerLabels(voices, turns, assignments, names,
                previous?.confirmed == true && active.all { it in previous.voices }, edits, previous?.merged.orEmpty())
        }
    }
}

private class TurnIndex(private val turns: List<VoiceTurn>) {
    private val latestEnd = DoubleArray(turns.size).apply {
        var end = Double.NEGATIVE_INFINITY
        turns.forEachIndexed { index, turn -> end = maxOf(end, turn.end); this[index] = end }
    }

    fun totals(start: Double, end: Double): Map<String, Double> {
        var low = 0
        var high = turns.size
        while (low < high) {
            val middle = (low + high) / 2
            if (latestEnd[middle] <= start) low = middle + 1 else high = middle
        }
        val totals = mutableMapOf<String, Double>()
        for (i in low until turns.size) {
            val turn = turns[i]
            if (turn.start >= end) break
            val seconds = turn.overlap(start, end)
            if (seconds > 0) totals.merge(turn.voice, seconds, Double::plus)
        }
        return totals
    }
}
