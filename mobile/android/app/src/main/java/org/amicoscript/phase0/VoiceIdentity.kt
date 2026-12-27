package org.amicoscript.phase0

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sqrt

private const val IDENTITY_ADAPTER = "campp-local-v1"
internal fun Model.identityRevision(): String = "$IDENTITY_ADAPTER:$revision"

private data class Excerpt(val start: Long, val end: Long) {
    val frames get() = end - start
}

/** Only intervals with exactly one reported voice. A missed diarization overlap is still possible. */
internal fun identityExcerpts(labels: SpeakerLabels, voice: String, frames: Long): LongArray {
    if (voice !in labels.voices || voice in labels.merged || frames !in 1..MAX_FRAMES) return longArrayOf()
    data class Delta(var target: Int = 0, var other: Int = 0)
    val edges = sortedMapOf<Long, Delta>()
    // Round other voices outwards and the target inwards; never include a partial overlap sample.
    fun edge(seconds: Double, round: (Double) -> Double) = round(seconds * SAMPLE_RATE).toLong().coerceIn(0, frames)
    for (turn in labels.turns) {
        if (!turn.start.isFinite() || !turn.end.isFinite() || turn.start >= turn.end) continue
        val target = turn.voice == voice
        val start = edge(turn.start, if (target) ::ceil else ::floor)
        val end = edge(turn.end, if (target) ::floor else ::ceil)
        if (start >= end) continue
        val begin = edges.getOrPut(start, ::Delta)
        val finish = edges.getOrPut(end, ::Delta)
        if (target) { begin.target++; finish.target-- } else { begin.other++; finish.other-- }
    }
    val eligible = mutableListOf<Excerpt>()
    val guard = SAMPLE_RATE * 15L / 100
    var begin: Long? = null
    var target = 0
    var other = 0
    for ((edge, delta) in edges) {
        target += delta.target
        other += delta.other
        if (target == 1 && other == 0) {
            if (begin == null) begin = edge
        } else {
            begin?.let {
                val start = it + guard
                val end = edge - guard
                if (end - start >= 2L * SAMPLE_RATE) eligible += Excerpt(start, end)
            }
            begin = null
        }
    }
    val selected = mutableListOf<Excerpt>()
    for (interval in eligible.sortedByDescending(Excerpt::frames)) {
        val size = minOf(interval.frames, 4L * SAMPLE_RATE)
        val start = interval.start + (interval.frames - size) / 2
        val sample = Excerpt(start, start + size)
        val gap = SAMPLE_RATE * 3L / 4
        if (selected.all { sample.end + gap <= it.start || it.end + gap <= sample.start }) selected += sample
        if (selected.size == 3) break
    }
    return if (selected.size < 2) longArrayOf()
        else selected.sortedBy(Excerpt::start).flatMap { listOf(it.start, it.end) }.toLongArray()
}

/** Deliberately opaque; do not log, serialize with transcript data, or display. */
internal class VoicePrint private constructor(private val unit: FloatArray) {
    fun cosine(other: VoicePrint): Double? = if (unit.size != other.unit.size) null
        else unit.indices.sumOf { unit[it].toDouble() * other.unit[it] }.coerceIn(-1.0, 1.0)

    fun writeTo(output: java.io.DataOutput) {
        output.writeInt(unit.size)
        for (value in unit) output.writeFloat(value)
    }

    companion object {
        fun normalized(values: FloatArray): VoicePrint? {
            if (values.size !in 1..1024 || values.any { !it.isFinite() }) return null
            val norm = sqrt(values.sumOf { it.toDouble() * it })
            if (norm < 1e-8) return null
            return VoicePrint(FloatArray(values.size) { (values[it] / norm).toFloat() })
        }

        fun blend(parts: List<VoicePrint>): VoicePrint? {
            val size = parts.firstOrNull()?.unit?.size ?: return null
            if (parts.any { it.unit.size != size }) return null
            return normalized(FloatArray(size) { i -> parts.sumOf { it.unit[i].toDouble() }.toFloat() })
        }

        fun readFrom(input: java.io.DataInput): VoicePrint? {
            val size = input.readInt()
            if (size !in 1..1024) return null
            val values = FloatArray(size) { input.readFloat() }
            // Validate without changing a stored profile's coordinates on reopen or rename.
            if (values.any { !it.isFinite() } || values.sumOf { it.toDouble() * it } !in 0.999..1.001) return null
            return VoicePrint(values)
        }
    }
}

internal class IdentityEvidence private constructor(val centroid: VoicePrint, val windows: List<VoicePrint>) {
    companion object {
        fun from(rows: Array<FloatArray?>): IdentityEvidence? {
            if (rows.size !in 2..3) return null
            val windows = rows.mapNotNull { it?.let(VoicePrint::normalized) }
            if (windows.size < 2) return null
            return VoicePrint.blend(windows)?.let { IdentityEvidence(it, windows) }
        }
    }
}

internal data class VoiceProfile(val id: String, val name: String, val model: String)
internal class IdentityCandidate(val profile: VoiceProfile, val print: VoicePrint)

/** Trial policy, not validated for release; unrelated to the diarizer's clustering threshold. */
internal data class IdentityPolicy(val minimum: Double, val margin: Double) {
    init { require(minimum in -1.0..1.0 && margin in 0.0..2.0) }
    companion object { val experimental = IdentityPolicy(minimum = 0.70, margin = 0.15) }
}

/** A result is only a pending suggestion. The centroid and every excerpt must agree on the winner. */
internal fun suggestIdentity(evidence: IdentityEvidence?, candidates: List<IdentityCandidate>, model: String,
                             policy: IdentityPolicy): VoiceProfile? {
    if (evidence == null) return null
    val compatible = candidates.filter { it.profile.model == model }
    if (compatible.isEmpty()) return null
    fun winner(query: VoicePrint): VoiceProfile? {
        val ordered = compatible.map { it.profile to (query.cosine(it.print) ?: return null) }.sortedByDescending { it.second }
        val (best, score) = ordered.first()
        val second = ordered.getOrNull(1)?.second
        return best.takeIf { score >= policy.minimum && (second == null || (score > second && score - second >= policy.margin)) }
    }
    val best = winner(evidence.centroid) ?: return null
    return best.takeIf { evidence.windows.all { winner(it)?.id == best.id } }
}

/** Identity suggestions never trigger the existing manual name-swap behavior. */
internal fun SpeakerLabels.canSuggestIdentity(voice: String, name: String) = voice in voices && voice !in names &&
    voice !in merged && names.values.none { it.equals(name, ignoreCase = true) }

internal fun SpeakerLabels.acceptIdentity(voice: String, profile: VoiceProfile): SpeakerLabels =
    if (!canSuggestIdentity(voice, profile.name)) this else copy(names = names + (voice to profile.name))
