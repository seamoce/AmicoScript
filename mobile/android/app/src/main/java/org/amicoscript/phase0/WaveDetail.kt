package org.amicoscript.phase0

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.sqrt

private const val TILE = 64
private const val TILES_KEPT = 48
private const val CHUNK = 1024 // samples
private const val CHUNKS = 8

/** How many times the bars of the whole wave have split in two, so that they never get far apart. */
internal fun barDepth(duration: Double, length: Double) = ceil(log2(duration / length / 1.7)).toInt().coerceAtLeast(0)

/** The bars, out of [count] in the whole recording, that touch [range]. */
internal fun barsIn(range: TimeRange, duration: Double, count: Int): IntRange {
    if (count <= 0) return IntRange.EMPTY
    val first = floor(range.from / duration * count).toInt().coerceIn(0, count - 1)
    return first..(ceil(range.to / duration * count).toInt() - 1).coerceIn(first, count - 1)
}

/** The saved levels, summed once, so a bar of any width costs the same. */
internal class WaveSums(levels: List<Float>) {
    private val size = levels.size
    private val sums = DoubleArray(size + 1).also { for (i in levels.indices) it[i + 1] = it[i] + levels[i] * levels[i] }
    private fun upTo(at: Double): Double {
        val i = at.toInt().coerceIn(0, size - 1)
        return sums[i] + (sums[i + 1] - sums[i]) * (at - i)
    }
    fun level(bar: Int, count: Int): Float {
        if (size == 0) return 0f
        val from = bar.toDouble() * size / count
        val to = (bar + 1.0) * size / count
        return sqrt(((upTo(to) - upTo(from)) / (to - from)).coerceAtLeast(0.0)).toFloat()
    }
}

/** Loudness from the audio itself, on the scale where [top] is full height. Long bars read a few even samples of it. */
internal fun readBars(file: RandomAccessFile, frames: Long, count: Int, bars: IntRange, top: Float, each: () -> Unit = {}): FloatArray {
    val block = ByteArray(CHUNK * 2)
    return FloatArray(bars.last - bars.first + 1) { i ->
        each()
        val bar = bars.first + i
        val from = frames * bar / count
        val size = frames * (bar + 1) / count - from
        val chunks = minOf(CHUNKS.toLong(), (size + CHUNK - 1) / CHUNK).toInt()
        var sum = 0.0
        var read = 0
        for (chunk in 0 until chunks) {
            val at = from + size * chunk / chunks
            val length = minOf(CHUNK.toLong(), from + size * (chunk + 1) / chunks - at).toInt()
            file.seek(at * 2)
            file.readFully(block, 0, length * 2)
            for (s in 0 until length * 2 step 2) {
                val x = (block[s + 1].toInt() shl 8 or (block[s].toInt() and 255)) / 32768.0
                sum += x * x
            }
            read += length
        }
        if (read == 0) 0f else loudness(sqrt(sum / read).toFloat() / top)
    }
}

/**
 * Finer bars for a part so short that the saved wave would draw flat steps. They are read once the view rests, a few
 * thousand samples a bar at most, and kept by place, so moving along the recording does not change their height.
 * Without them, or if the audio cannot be read, the saved wave stays.
 */
internal class WaveDetail(private val pcm: File, private val frames: Long, private val levels: List<Float>) {
    private class Tile(val bars: FloatArray, val grown: MutableFloatState)

    // Main thread only. Reading a tile keeps it.
    private val tiles = LinkedHashMap<Long, Tile>(TILES_KEPT, .75f, true)
    private var loaded by mutableIntStateOf(0)
    private var top = 0f

    private fun key(count: Int, tile: Int) = count.toLong() shl 32 or tile.toLong()

    fun level(bar: Int, count: Int, saved: Float): Float {
        if (count <= levels.size || loaded == 0) return saved
        val tile = tiles[key(count, bar / TILE)] ?: return if (count % 2 == 0) level(bar / 2, count / 2, saved) else saved
        return lerp(saved, tile.bars[bar % TILE], tile.grown.floatValue)
    }

    suspend fun load(bars: IntRange, count: Int) {
        if (count <= levels.size || levels.isEmpty() || bars.isEmpty()) return
        val missing = (bars.first / TILE..bars.last / TILE).filter { key(count, it) !in tiles }
        if (missing.isEmpty()) return
        val context = currentCoroutineContext()
        val read = withContext(Dispatchers.IO) {
            runCatching {
                RandomAccessFile(pcm, "r").use { file ->
                    if (top == 0f) top = scale(file)
                    missing.map { tile ->
                        val first = tile * TILE
                        readBars(file, frames, count, first..minOf(count, first + TILE) - 1, top) { context.ensureActive() }
                    }
                }
            }.getOrNull()
        }
        context.ensureActive()
        if (read == null) return
        val grown = mutableFloatStateOf(0f)
        missing.forEachIndexed { i, tile -> tiles[key(count, tile)] = Tile(read[i], grown) }
        while (tiles.size > TILES_KEPT) tiles.remove(tiles.keys.first())
        loaded++
        try { animate(0f, 1f, animationSpec = tween(200)) { at, _ -> grown.floatValue = at } } finally { grown.floatValue = 1f }
    }

    /** The saved wave keeps only proportions: the loudest step tells what full height was. */
    private fun scale(file: RandomAccessFile): Float {
        val loudest = levels.indices.maxBy { levels[it] }
        if (levels[loudest] < 1f) return .02f // The floor used for a silent recording, see waveBytes.
        val from = frames * loudest / levels.size
        val to = frames * (loudest + 1) / levels.size
        val block = ByteArray(96 * 1024)
        var at = from
        var sum = 0.0
        var count = 0
        file.seek(from * 2)
        while (at < to) {
            val size = (minOf(block.size / 2L, to - at) * 2).toInt()
            file.readFully(block, 0, size)
            for (i in 0 until size step 6) {
                val x = (block[i + 1].toInt() shl 8 or (block[i].toInt() and 255)) / 32768.0
                sum += x * x; count++
            }
            at += size / 2
        }
        return maxOf(if (count == 0) 0f else sqrt(sum / count).toFloat(), .02f)
    }
}
