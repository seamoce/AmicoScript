package org.amicoscript.phase0

import android.os.CancellationSignal
import java.io.InputStream
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean

internal sealed interface ImportPhase {
    data class Copying(val bytes: Long, val size: Long?) : ImportPhase
    data class Preparing(val positionUs: Long, val durationUs: Long?) : ImportPhase
    data object Finishing : ImportPhase
}

/** [clip] is set once the recording is in the library. The import is over by then, and stays here only until its row can be replaced. */
internal data class ImportProgress(val id: String, val name: String, val phase: ImportPhase, val fraction: Float?,
                                   val durationUs: Long? = null, val canceling: Boolean = false, val clip: String? = null)

/** More than the library takes to be read again, so the recording takes the place of the row in one step. */
internal const val IMPORT_ROW_MS = 1_000L

/** Retain the last estimate when available; invalid or missing denominators are indeterminate. Declared durations are
 *  often estimates, so a position just outside one still counts. */
internal fun importFraction(phase: ImportPhase, previous: Float?): Float? {
    fun ratio(value: Long, total: Long?): Float? = total?.takeIf { it > 0 && value in 0..it }
        ?.let { value.toDouble().div(it).toFloat().coerceIn(0f, .999f) }
    val next = when (phase) {
        is ImportPhase.Copying -> ratio(phase.bytes, phase.size)?.let { it * .2f }
        is ImportPhase.Preparing -> phase.durationUs?.let { ratio(phase.positionUs.coerceIn(0, it.coerceAtLeast(0)), it) }?.let { .2f + it * .75f }
        ImportPhase.Finishing -> .97f
    }
    return next?.let { maxOf(previous ?: 0f, it).coerceAtMost(.99f) }
}

/** Cancellation never acquires the Clips monitor. Closing can itself block in a provider. */
internal class ImportCancellation {
    private val canceled = AtomicBoolean(false)
    val signal = CancellationSignal()
    private val streamLock = Any()
    private var stream: InputStream? = null
    val isCanceled get() = canceled.get()
    fun request() { canceled.set(true) }
    fun check() { if (canceled.get()) throw CancellationException("Import canceled") }
    fun attach(input: InputStream) {
        synchronized(streamLock) { stream = input }
        check()
    }
    fun detach(input: InputStream) { synchronized(streamLock) { if (stream === input) stream = null } }
    fun cancelSignal() { runCatching { signal.cancel() } }
    fun closeStream() {
        val input = synchronized(streamLock) { stream }
        runCatching { input?.close() }
    }
}
