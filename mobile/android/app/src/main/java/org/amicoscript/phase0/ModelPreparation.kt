package org.amicoscript.phase0

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.StringRes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean

internal sealed interface Preparation {
    val key: String
    data class Working(override val key: String, val online: Boolean, val bytes: Long = 0, val loading: Boolean = false,
                       val canceling: Boolean = false, val waitingForSlot: Boolean = false, val queued: Boolean = false,
                       /** Queued until there is a connection without a data limit; the person can choose not to wait. */
                       val waitingForWifi: Boolean = false,
                       /** Nothing arrives, but the download goes on by itself as soon as it can. */
                       val stalled: Boolean = false) : Preparation
    data class Ready(override val key: String) : Preparation
    data class Failed(override val key: String, val online: Boolean, @get:StringRes val reason: Int) : Preparation
}

/** The files did not all arrive, as opposed to a model that does not work here. */
internal val Preparation.Failed.stoppedArriving get() = reason in listOf(R.string.download_failed, R.string.download_offline, R.string.reader_model_download_failed)

internal fun Preparation.Working.fractionOf(model: Model) = (bytes.toDouble() / model.bytes).toFloat().coerceIn(0f, 1f)

internal data class DownloadTicket(val token: String, val key: String, val revision: String, val name: String, val submittedAt: Long,
                                   val mobileData: Boolean = false) {
    fun encode() = listOf(token, key, revision, name, submittedAt, mobileData).joinToString("\n")
    companion object {
        fun decode(value: String?) = value?.split('\n')?.takeIf { it.size == 6 }?.let {
            it[4].toLongOrNull()?.let { at -> DownloadTicket(it[0], it[1], it[2], it[3], at, it[5].toBoolean()) }
        }
    }
}

internal class DownloadAttempt(val ticket: DownloadTicket) {
    val stopped = MutableStateFlow(false)
    fun checkActive() { if (stopped.value) throw CancellationException() }
}

/** Hotspots and roaming count as limited, as Android sees them. */
internal fun NetworkCapabilities.unmetered() = hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)

/** What to do after a connection failure. Only failures in a row count: a long download can meet many short ones. */
internal class TransferPatience(private val now: () -> Long) {
    private var failures = 0
    private var since = 0L
    private var replaced = false

    fun progressed() { failures = 0 }

    /** How long to wait before the next try, or null to give up. */
    fun after(failure: IOException): Long? {
        if (failure is ModelSpace) return null
        // The wrong bytes are already gone from the disk: ask for them once more, not forever.
        if (failure is InvalidWeights) return if (replaced) null else 0L.also { replaced = true }
        if (failures++ == 0) since = now()
        if (failure is ModelRefused && failures > REFUSALS || now() - since > PATIENCE_MS) return null
        return (failures * 1500L).coerceAtMost(15_000L)
    }

    /** One failure is a hiccup. After two, say that it is waiting. */
    val stalled get() = failures > 1

    private companion object {
        const val REFUSALS = 5
        const val PATIENCE_MS = 10 * 60 * 1000L
    }
}

/** The test loads a whole model, and Android can close the app for it. After two such ends it must not start by itself again. */
internal class TestGuard(private val read: () -> String?, private val write: (String?) -> Boolean) {
    fun begin(token: String): Boolean {
        val ended = read()?.split('\n')?.takeIf { it.size == 2 && it[0] == token }?.get(1)?.toIntOrNull() ?: 0
        if (ended >= 2) { write(null); return false }
        write("$token\n${ended + 1}")
        return true
    }
    /** Reached only if the app is still alive. */
    fun end() { write(null) }
}

/** Wait without reserving the slot; claim can lose a race after the flow wakes. */
internal suspend fun <T : Any> awaitProbeSlot(operation: Flow<T?>, attempt: DownloadAttempt, claim: () -> String?): String {
    while (true) {
        operation.combine(attempt.stopped) { current, stopped -> current == null || stopped }.first { it }
        attempt.checkActive()
        claim()?.let { return it }
    }
}

/** One preparation at a time. Only ZIP import and the native test/publication take the operation slot, and never during a transcription. */
internal class ModelPreparation(private val app: PhaseApp) {
    private val prefs = app.getSharedPreferences("model-download", Context.MODE_PRIVATE)
    private var ticket = DownloadTicket.decode(prefs.getString("ticket", null))
    private var canceling = prefs.getBoolean("canceling", false)
    private var restoring = ticket != null
    private var cleaning = false
    private var current: DownloadAttempt? = null // Main thread; a replaced worker checks its own stop flag.
    private val staging = Mutex()
    private var zipCancel: AtomicBoolean? = null
    private val connectivity = app.getSystemService(ConnectivityManager::class.java)
    private val tests = TestGuard({ prefs.getString("test", null) }) { prefs.edit().putString("test", it).commit() }
    private var unmetered = connectivity.run { getNetworkCapabilities(activeNetwork)?.unmetered() == true }
    private var online = !offline()
    val state = MutableStateFlow<Preparation?>(ticket?.let { Preparation.Working(it.key, true, canceling = canceling, queued = true, waitingForWifi = needsWifi(it), stalled = offline()) })

    init {
        // Android can stop the job before the active network changes, so what the screen says follows the network itself.
        runCatching {
            connectivity.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = connected(capabilities.unmetered(), true)
                override fun onLost(network: Network) = connected(free = false, any = false)
            }, Handler(Looper.getMainLooper()))
        }
    }

    private fun connected(free: Boolean, any: Boolean) {
        if (unmetered == free && online == any) return
        unmetered = free
        online = any
        refreshWaiting()
        app.announceDownload()
    }

    fun start(key: String, uri: Uri? = null) {
        if (state.value is Preparation.Working || ticket != null || app.operation.value?.kind in listOf("app-update", "remove-model", "reader-install", "reader-remove")) return
        if (uri != null) { importPack(key, uri); return }
        val model = checkNotNull(app.pack(key))
        val store = app.store(key)
        if (store.ready(model)) { state.value = Preparation.Ready(key); return }
        val remaining = store.remaining(model)
        val next = DownloadTicket(UUID.randomUUID().toString(), key, model.revision,
            if (model.speakers) app.getString(R.string.speaker_model) else model.displayName, System.currentTimeMillis())
        if (!save(next)) { state.value = downloadFailed(key); return }
        state.value = Preparation.Working(key, true, model.bytes - remaining, queued = true, waitingForWifi = remaining > 0 && needsWifi(next), stalled = remaining > 0 && offline())
        // An earlier test failed, for instance for lack of memory. The files are here, so no connection is needed.
        if (remaining == 0L) { ModelDownload.finishHere(app, next); return }
        if (!ModelDownload.start(app, next, remaining)) failStart(next)
    }

    /** Asked for on screen, for this download only. */
    fun useMobileData() {
        val saved = ticket ?: return
        if (canceling || saved.mobileData || current != null) return
        val next = saved.copy(mobileData = true)
        if (!save(next)) { app.notice(NoticeKind.Error, R.string.download_failed); return }
        restoring = false
        refreshWaiting()
        if (!ModelDownload.start(app, next, app.pack(next.key)?.let(app.store(next.key)::remaining) ?: 0L)) failStart(next)
    }

    fun refreshWaiting() {
        val saved = ticket ?: return
        state.update { if (it is Preparation.Working && it.queued) it.copy(waitingForWifi = needsWifi(saved), stalled = offline()) else it }
    }

    /** Only the local test is left, and that needs no connection. */
    fun allHere(saved: DownloadTicket): Boolean = runCatching {
        app.pack(saved.key)?.takeIf { it.revision == saved.revision }?.let { app.store(saved.key).remaining(it) == 0L }
    }.getOrNull() == true

    private fun needsWifi(saved: DownloadTicket) = !saved.mobileData && !unmetered

    fun foreground() {
        val saved = ticket ?: return
        if (canceling) { cleanCanceled(saved); return }
        refreshWaiting()
        if (!restoring) return
        restoring = false
        if (current == null && allHere(saved)) { ModelDownload.finishHere(app, saved); return }
        if (!ModelDownload.restore(app, saved)) {
            // Stopped on purpose, or Android refused it. Do not silently schedule it again.
            app.io.launch {
                val ready = runCatching { app.pack(saved.key)?.let(app.store(saved.key)::ready) == true }.getOrDefault(false)
                withContext(Dispatchers.Main.immediate) {
                    if (ticket == saved && current == null && !canceling)
                        finish(saved, if (ready) Preparation.Ready(saved.key) else downloadFailed(saved.key))
                }
            }
        }
    }

    fun pending(token: String? = ticket?.token): DownloadTicket? = ticket?.takeIf { it.token == token && !canceling }

    fun begin(saved: DownloadTicket, source: RangeSource, ended: (Preparation?) -> Unit): DownloadAttempt {
        restoring = false
        val attempt = DownloadAttempt(saved)
        current?.stopped?.value = true
        current = attempt
        state.update { if (it is Preparation.Working) it.copy(queued = false, waitingForWifi = false, stalled = false) else it }
        app.io.launch {
            val result = staging.withLock { transfer(attempt, source) }
            withContext(Dispatchers.Main.immediate) {
                if (current != attempt) return@withContext
                current = null
                if (result != null && pending(saved.token) != null) finish(saved, result)
                ended(result.takeUnless { canceling || attempt.stopped.value })
            }
        }
        return attempt
    }

    fun stop(attempt: DownloadAttempt, retry: Boolean) {
        attempt.stopped.value = true
        if (current != attempt) return
        current = null
        if (pending(attempt.ticket.token) == null) return
        if (retry) {
            restoring = true
            state.update { if (it is Preparation.Working) it.copy(loading = false, waitingForSlot = false, queued = true, waitingForWifi = needsWifi(attempt.ticket), stalled = offline()) else it }
        } else finish(attempt.ticket, downloadFailed(attempt.ticket.key))
    }

    fun failStart(saved: DownloadTicket) {
        if (pending(saved.token) == null) return
        val result = downloadFailed(saved.key)
        finish(saved, result)
        app.finishDownload(saved, result)
    }

    fun cancel(token: String? = ticket?.token) {
        ticket?.let { saved ->
            if (saved.token != token || canceling) return
            if (!save(saved, canceled = true)) { app.notice(NoticeKind.Error, R.string.model_cleanup_failed); return }
            state.update { if (it is Preparation.Working) it.copy(canceling = true) else it }
            current?.stopped?.value = true
            cleanCanceled(saved)
            return
        }
        if (token != null) return // An old notification cannot cancel a ZIP import.
        zipCancel?.set(true)
        state.update { if (it is Preparation.Working) it.copy(canceling = true) else it }
    }

    private fun cleanCanceled(saved: DownloadTicket) {
        if (cleaning) return
        cleaning = true
        app.io.launch {
            val cleaned = staging.withLock {
                runCatching { app.pack(saved.key)?.takeIf { it.revision == saved.revision }?.let(app.store(saved.key)::cancelDownload) }.isSuccess
            }
            withContext(Dispatchers.Main.immediate) {
                ModelDownload.cancel(app)
                cleaning = false
                if (cleaned) finish(saved, null)
                else app.notice(NoticeKind.Error, R.string.model_cleanup_failed)
            }
        }
    }

    private fun save(next: DownloadTicket?, canceled: Boolean = false): Boolean {
        if (!prefs.edit().putString("ticket", next?.encode()).putBoolean("canceling", canceled).commit()) return false
        ticket = next
        canceling = canceled
        return true
    }

    private fun finish(saved: DownloadTicket, result: Preparation?) {
        if (ticket != saved) return
        if (result is Preparation.Failed) app.failed(AppError.ModelDownload, ErrorCause.ofMessage(result.reason), saved.key)
        if (!save(null)) {
            // Keep the process usable if the preferences disk write failed. The old ticket can be reconciled on launch.
            ticket = null
            canceling = false
        }
        if (result is Preparation.Ready && transcribes(saved.key) && app.preferences.getString("model", null).isNullOrEmpty()) {
            // The first pack can become ready before any activity is created.
            app.preferences.edit().putString("model", saved.key).apply()
        }
        state.value = result
        app.changed()
    }

    private suspend fun transfer(attempt: DownloadAttempt, source: RangeSource): Preparation? {
        val key = attempt.ticket.key
        fun update(change: Preparation.Working.() -> Preparation.Working) = state.update { current ->
            if (!attempt.stopped.value && current is Preparation.Working && current.key == key && !current.canceling) current.change() else current
        }
        var probing = false
        return try {
            attempt.checkActive()
            val model = checkNotNull(app.pack(key))
            val store = app.store(key)
            check(model.revision == attempt.ticket.revision)
            val patience = TransferPatience(SystemClock::elapsedRealtime)
            var shown = model.bytes - store.remaining(model)
            val progress = modelProgress(model) { update { copy(bytes = it, stalled = stalled && it <= shown) }; shown = it }
            // Network failures can recover while the service is still active; a system stop is not a failure.
            var left = store.remaining(model)
            while (true) {
                try {
                    store.download(model, progress, attempt::checkActive, source) { probe ->
                        update { copy(waitingForSlot = true) }
                        val slot = awaitProbeSlot(app.operation.combine(app.transcription) { short, long -> short ?: long }, attempt) { app.claim("model", app.getString(R.string.prepare_model)) }
                        try {
                            probing = true
                            update { copy(loading = true, waitingForSlot = false, stalled = false) }
                            check(tests.begin(attempt.ticket.token)) { "The app was closed during the test" }
                            try {
                                probe()
                            } catch (e: Exception) {
                                // Memory can be short for a moment. The second answer counts.
                                if (e is CancellationException) throw e
                                delay(1500)
                                attempt.checkActive()
                                probe()
                            } finally { tests.end() }
                        } finally { app.release(slot) }
                    }
                    break
                } catch (e: IOException) {
                    attempt.checkActive()
                    if (probing) throw e
                    val now = store.remaining(model)
                    if (now < left) patience.progressed()
                    left = now
                    val wait = patience.after(e) ?: throw e
                    update { copy(bytes = model.bytes - now, stalled = patience.stalled) }
                    delay(wait)
                }
            }
            Preparation.Ready(key)
        } catch (_: CancellationException) {
            null
        } catch (e: Exception) {
            if (attempt.stopped.value) null else Preparation.Failed(key, true, reason(e, true, probing, key))
        } catch (_: LinkageError) {
            if (attempt.stopped.value) null else Preparation.Failed(key, true, R.string.native_unavailable)
        }
    }

    private fun importPack(key: String, uri: Uri) {
        val id = app.claim("model", app.getString(R.string.prepare_model)) ?: run {
            if (app.transcription.value != null) app.notice(NoticeKind.Info, R.string.import_busy)
            return
        }
        val flag = AtomicBoolean(false).also { zipCancel = it }
        state.value = Preparation.Working(key, false)
        app.io.launch {
            var probing = false
            fun active() { if (flag.get()) throw CancellationException() }
            fun update(change: Preparation.Working.() -> Preparation.Working) = state.update {
                if (it is Preparation.Working && !it.canceling) it.change() else it
            }
            val result = try {
                val model = app.models.get(key)
                app.models.prepare(model, uri, modelProgress(model) { update { copy(bytes = it) } },
                    loading = { probing = true; update { copy(loading = true) } }, active = ::active)
                Preparation.Ready(key)
            } catch (_: CancellationException) {
                null
            } catch (e: Exception) {
                if (flag.get()) null else Preparation.Failed(key, false, reason(e, false, probing, key))
            } catch (_: LinkageError) {
                if (flag.get()) null else Preparation.Failed(key, false, R.string.native_unavailable)
            }
            withContext(Dispatchers.Main.immediate) {
                zipCancel = null
                app.release(id)
                if (result is Preparation.Failed) app.failed(AppError.ModelImport, ErrorCause.ofMessage(result.reason), key)
                state.value = result
            }
        }
    }

    private fun modelProgress(model: Model, update: (Long) -> Unit): (Long) -> Unit {
        var lastUpdate = 0L
        return {
            val now = SystemClock.elapsedRealtime()
            if (it == model.bytes || now - lastUpdate >= 500) { update(it); lastUpdate = now }
        }
    }

    /** Only transcription and speaker packs also come as a ZIP. */
    private fun downloadFailed(key: String) =
        Preparation.Failed(key, true, if (key == READER_MODEL) R.string.reader_model_download_failed else R.string.download_failed)

    private fun offline() = connectivity.activeNetwork == null

    private fun reason(e: Exception, online: Boolean, probing: Boolean, key: String): Int = when {
        e is ReaderGenerationError -> e.messageId
        e is ModelSpace -> R.string.download_space
        e is InvalidWeights -> R.string.download_integrity
        probing -> R.string.model_probe_failed
        online && offline() -> R.string.download_offline
        online -> downloadFailed(key).reason
        else -> R.string.model_pack_failed
    }

    fun clear() { if (state.value !is Preparation.Working) state.value = null }
}
