package org.amicoscript.phase0

import java.io.File
import java.io.RandomAccessFile
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sqrt

internal const val LEVELS_PER_SECOND = 10
private const val WAVE_BINS = 512

/** The latest microphone levels, one every tenth of a second. The capture thread writes; the recorder draws. */
private const val DEAD_LEVEL = .002f // Quiet rooms peak near .006 on the Redmi; a covered or muted microphone stays near zero.

internal class LiveLevels {
    private val ring = FloatArray(128)
    @Volatile var draft: String? = null; private set
    @Volatile var count = 0; private set
    @Volatile private var quiet = 0

    /** Resuming the same draft keeps its wave. */
    fun begin(id: String) { quiet = 0; if (id != draft) { forget(); draft = id } }
    fun forget() { draft = null; count = 0; quiet = 0 }
    fun add(level: Float) { ring[count % ring.size] = level; count++; quiet = if (level < DEAD_LEVEL) quiet + 1 else 0 }
    /** Five seconds with nothing reaching the microphone. A quiet room is louder than this. */
    val silent get() = quiet >= 50
    /** Null when the level is not measured yet or no longer kept. */
    operator fun get(index: Int): Float? = if (index < 0 || index >= count || index < count - ring.size) null else ring[index % ring.size]
}

/** Speech sits low on a linear scale. This keeps silence flat and lets a normal voice fill the wave. */
internal fun loudness(level: Float) = level.coerceIn(0f, 1f).pow(.6f)

/** Loudness of the whole recording in equal steps, relative to its loudest one. Reads every third sample. */
internal fun waveBytes(pcm: File, frames: Long, bins: Int = WAVE_BINS, checkCanceled: () -> Unit = {}): ByteArray = RandomAccessFile(pcm, "r").use { file ->
    val block = ByteArray(96 * 1024)
    val levels = FloatArray(bins) { bin ->
        var at = frames * bin / bins
        val end = frames * (bin + 1) / bins
        var sum = 0.0
        var count = 0
        file.seek(at * 2)
        while (at < end) {
            checkCanceled()
            val size = (minOf(block.size / 2L, end - at) * 2).toInt()
            file.readFully(block, 0, size)
            for (i in 0 until size step 6) {
                val x = (block[i + 1].toInt() shl 8 or (block[i].toInt() and 255)) / 32768.0
                sum += x * x; count++
            }
            at += size / 2
        }
        if (count == 0) 0f else sqrt(sum / count).toFloat()
    }
    val top = maxOf(levels.max(), .02f) // Do not blow up the noise of a silent recording.
    ByteArray(bins) { (levels[it] / top * 255).toInt().toByte() }
}

internal fun waveLevels(bytes: ByteArray): List<Float> = bytes.map { loudness((it.toInt() and 255) / 255f) }

/** Combine saved steps into the [count] bars that fit on screen, without dropping any. */
internal fun waveBars(levels: List<Float>, count: Int): FloatArray {
    val n = count.coerceIn(0, levels.size)
    return FloatArray(n) { bar ->
        val first = bar * levels.size / n
        val end = (bar + 1) * levels.size / n
        var sum = 0f
        for (i in first until end) sum += levels[i] * levels[i]
        sqrt(sum / (end - first))
    }
}

/** Loudness around [frame], for the bars near the playhead. */
internal fun levelAt(pcm: RandomAccessFile, frame: Long, buffer: ByteArray): Float {
    val at = (frame * 2).coerceIn(0L, maxOf(0L, pcm.length() - buffer.size)) and 1L.inv()
    pcm.seek(at)
    val size = pcm.read(buffer)
    var peak = 0
    for (i in 0 until size - 1 step 4) peak = maxOf(peak, abs(buffer[i + 1].toInt() shl 8 or (buffer[i].toInt() and 255)))
    return loudness(peak / 32768f)
}

/** Sample several positions per bin rather than reading or allocating a clip-sized waveform. */
internal fun audioPeaks(clip: Clip, from: Long, to: Long): List<Float> = RandomAccessFile(clip.pcm, "r").use { pcm ->
    val bins = 64
    val sample = ByteArray(160 * 2)
    List(bins) { bin ->
        val first = from + bin * (to - from) / bins
        val end = from + (bin + 1) * (to - from) / bins
        var peak = 0
        repeat(6) { chunk ->
            val start = first + chunk * (end - first) / 6
            val bytes = (minOf(160L, end - start) * 2).toInt()
            pcm.seek(start * 2)
            pcm.readFully(sample, 0, bytes)
            for (i in 0 until bytes step 2) peak = maxOf(peak, abs(sample[i + 1].toInt() shl 8 or (sample[i].toInt() and 255)))
        }
        peak / 32768f
    }
}

/** Moves the drawn position towards the measured one at an even pace, so uneven microphone reads do not show. */
internal fun glide(shown: Float, measured: Int, seconds: Float): Float {
    val behind = measured - shown
    if (behind > LEVELS_PER_SECOND / 2) return measured.toFloat()
    val pace = (1f + (behind - 1f) * .6f).coerceIn(0f, 3f)
    return minOf(measured.toFloat(), shown + seconds * LEVELS_PER_SECOND * pace)
}
