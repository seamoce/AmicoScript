package org.amicoscript.phase0

import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Reads the audio and publishes it in one step, or leaves nothing: see [Clips]. */
internal fun interface ImportSource {
    fun publish(cancellation: ImportCancellation, onName: (String) -> Unit, onProgress: (ImportPhase) -> Unit): Clip
}

/**
 * One import at a time, from the moment it is asked for until its row leaves the library. It has its own slot, so the library stays usable.
 * A cancel counts only until the recording is published: from then on it is in the library, and its row stays just until it can be replaced.
 */
internal class AudioImport(private val slots: WorkSlots, private val background: CoroutineScope, private val now: () -> Long = SystemClock::elapsedRealtime) {
    private class Running(val id: String, val cancellation: ImportCancellation)
    private val current = MutableStateFlow<ImportProgress?>(null)
    val progress: StateFlow<ImportProgress?> = current.asStateFlow()
    /** Null as soon as there is nothing left to cancel. */
    private var running: Running? = null

    /**
     * False when it cannot begin now. [name] is shown until the source gives its own. [starting] comes before any work. [published] has the recording once it is in the library,
     * and decides what to open. [failed] is not told of a cancel.
     */
    fun start(name: String, source: ImportSource, starting: () -> Unit = {}, published: suspend (Clip) -> Unit, failed: (Throwable) -> Unit): Boolean {
        val work = begin(name) ?: return false
        starting()
        background.launch {
            fun fail(e: Throwable) { if (!work.cancellation.isCanceled && e !is CancellationException) failed(e) }
            try {
                val clip = source.publish(work.cancellation, { given -> update(work.id) { copy(name = given) } }, meter(work.id))
                finish(work, clip)
                published(clip)
                delay(IMPORT_ROW_MS)
            } catch (e: Exception) { fail(e) }
            catch (e: LinkageError) { fail(e) }
            finally {
                close(work)
                current.update { if (it?.id == work.id) null else it } // Another one may have begun in the meantime.
            }
        }
        return true
    }

    @Synchronized fun cancel() {
        val work = running ?: return
        work.cancellation.request()
        update(work.id) { copy(canceling = true) }
        // Each can block in the app that gives the audio.
        background.launch { work.cancellation.cancelSignal() }
        background.launch { work.cancellation.closeStream() }
    }

    @Synchronized private fun begin(name: String): Running? {
        val id = slots.claimImport() ?: return null
        current.value = ImportProgress(id, name, ImportPhase.Copying(0, null), null)
        return Running(id, ImportCancellation()).also { running = it }
    }

    /** In one step, so a cancel finds either an import it can still stop or none. */
    @Synchronized private fun finish(work: Running, clip: Clip) {
        close(work)
        update(work.id) { copy(clip = clip.id, canceling = false) }
    }

    @Synchronized private fun close(work: Running) {
        if (running === work) running = null
        slots.releaseImport(work.id)
    }

    private fun update(id: String, change: ImportProgress.() -> ImportProgress) = current.update { if (it?.id == id) it.change() else it }

    /** Ten steps a second are enough for the eye. A new phase shows at once. */
    private fun meter(id: String): (ImportPhase) -> Unit {
        var lastUpdate = 0L
        var lastFraction: Float? = null
        var lastPhase: Any? = null
        return { phase ->
            val time = now()
            if (time - lastUpdate >= 100 || lastPhase != phase::class) {
                val fraction = importFraction(phase, lastFraction)
                if (fraction != null) lastFraction = fraction
                update(id) { copy(phase = phase, fraction = fraction, durationUs = (phase as? ImportPhase.Preparing)?.durationUs ?: durationUs) }
                lastUpdate = time
                lastPhase = phase::class
            }
        }
    }
}
