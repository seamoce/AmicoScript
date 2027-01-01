package org.amicoscript.phase0

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.PowerManager
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CancellationException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

// Renewed after every saved window. The slowest one measured in the background took 49 seconds.
private const val WINDOW_LEASE_MS = 10 * 60 * 1000L
// Telling voices apart is one long call, with nothing to renew on.
private const val SPEAKER_LEASE_MS = 60 * 60 * 1000L
// About three and a half hours of audio at the slowest background pace measured. Only such runs pass Play’s two-hour daily mark.
private const val WAKE_LIMIT_MS = 3 * 60 * 60 * 1000L
internal const val USER_PAUSE = "user_pause"
internal const val RECORDING_DELETED = "recording_deleted"

/** Transcribes one recording after the other, as [TranscriptionQueue] gives them. Here are only the decoder and what Android asks of work in the background. */
internal class TranscribeService : LocalService(ASR_CHANNEL, ASR_NOTIFICATION), TurnChanges {
    private lateinit var line: TranscriptionQueue.QueueRun // From the first valid start.
    private var working = false // main thread only
    private val wakeLock = AtomicReference<WakeLease?>(null)
    @Volatile private var leftScreen = false
    @Volatile private var decoder: Decoder? = null
    @Volatile private var speakerPass: SpeakerPass? = null
    override fun owns(id: String) = app.transcription.value?.id == id
    override fun release(id: String) = line.end()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == PAUSE) {
            if (matches(intent)) pause(USER_PAUSE) else if (token == null) stopSelf(startId)
            return Service.START_NOT_STICKY
        }
        val id = validStart(intent) ?: run { if (token == null) stopSelf(startId); return Service.START_NOT_STICKY }
        line = app.transcriptionQueue.take(id) ?: run { stopSelf(startId); return Service.START_NOT_STICKY }
        token = id
        val first = line.turn
        try {
            promote(progressNote(getString(R.string.loading_model), null), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            val lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "org.amicoscript:TranscribeService")
            lock.setReferenceCounted(false)
            val lease = WakeLease(WAKE_LIMIT_MS, SystemClock::elapsedRealtime, lock::acquire) { if (lock.isHeld) lock.release() }
            wakeLock.set(lease)
            lease.renew(WINDOW_LEASE_MS)
        } catch (failure: Throwable) {
            releaseWakeLock()
            if (failure !is Exception && failure !is LinkageError) throw failure
            app.failed(AppError.TranscriptionStart, ErrorCause.of(failure), first.request.model)
            app.notice(NoticeKind.Error, R.string.asr_start_failed)
            finish(id)
            return Service.START_NOT_STICKY
        }
        // It goes on without notifications too: it only reads a saved file, and Android still lists it among active apps.
        app.onHidden[this] = { leftScreen = true }
        app.stopTranscribing = ::pause
        working = true
        app.io.launch {
            var turn: Turn? = first
            while (turn != null) {
                transcribe(turn.id, turn.request)
                turn = line.next(this@TranscribeService)
            }
            releaseWakeLock()
            withContext(Dispatchers.Main.immediate) { working = false; token?.let(::finish) }
        }
        return Service.START_NOT_STICKY
    }

    override fun resting(limitMs: Long) {
        show(progressNote(getString(R.string.loading_model), null))
        wakeLock.get()?.renew(limitMs)
    }
    override fun took(turn: Turn) {
        token = turn.id
        show(progressNote(getString(R.string.loading_model), null))
    }

    private suspend fun transcribe(id: String, request: Waiting) {
        val clipID = request.clip
        val modelID = request.model
        val runID = request.run
        val started = SystemClock.elapsedRealtime()
        try {
            val clip = app.clips.get(clipID)
            if (clip == null || request.kind == Waiting.Kind.First && app.journal.runsFor(clipID).isNotEmpty()) {
                line.skip()
                return
            }
            wakeLock.get()?.renew(WINDOW_LEASE_MS)
            if (request.kind == Waiting.Kind.Voices) {
                val run = requireNotNull(app.journal.run(requireNotNull(runID)))
                line.started(version = null)
                check(run.clip == clip.id && run.done)
                separate(clip, run, requested = true)
                return
            }
            val model = app.models.get(modelID)
            checkActive()
            val original = if (runID == null) app.journal.create(clipID, clip.duration, modelID, model.revision, request.language)
                else requireNotNull(app.journal.run(runID))
            line.started(original.id)
            var run = original
            check(run.clip == clip.id && run.duration == clip.duration && run.model == model.id && run.revision == model.revision)
            check(run.version == CHECKPOINT_VERSION)
            app.selection.update { it.following(clip.id, original.id) }
            app.changed()
            check(!run.done)
            val priorAttempts = if (runID == null) emptyList() else app.journal.attempts(run.id)
            val includeWords = if (runID == null) app.preferences.getBoolean("benchmarkWordTimings", true)
                else priorAttempts.firstOrNull()?.optBoolean("includeWordTimingsInExport", true) ?: true
            AttemptMonitor(this@TranscribeService, started).use { monitor ->
                val payload = JSONObject().put("attemptId", id).put("status", "running_or_system_interrupted")
                    .put("includeWordTimingsInExport", includeWords)
                    .put("fromWindow", run.cursor).put("startedAtEpochMs", System.currentTimeMillis())
                    .put("requestedLanguage", original.requestedLanguage)
                    .put("platform", app.platform()).put("notificationControlsAtStart", app.controls(ASR_CHANNEL))
                    .put("modelPin", model.pin).put("modelPreparation", app.models.receipt(model) ?: JSONObject.NULL)
                var outcome = "failed"
                app.journal.attempt(run.id, id, payload)
                try {
                    checkActive()
                    val load = SystemClock.elapsedRealtime()
                    val pinnedBackend = if (runID != null && model.whisper) {
                        WhisperBackend.forResume(priorAttempts.firstNotNullOfOrNull {
                            it.optString("whisperBackend").ifEmpty { null }
                        })
                    } else null
                    app.models.load(model, original.requestedLanguage, pinnedBackend).use { loaded ->
                        decoder = loaded
                        try {
                            payload.put("loadSeconds", elapsed(load))
                            if (loaded is WhisperDecoder) {
                                payload.put("whisperBackend", loaded.backend.reportName).put("whisperThreads", loaded.threads)
                            }
                            // Persist the backend before committing any output. Resume never mixes kernels.
                            app.journal.attempt(run.id, id, payload)
                            val resumed = (run.completedSeconds / run.duration).toFloat()
                            line.update { copy(fraction = resumed) }
                            PcmSource(clip).use { pcm ->
                                val runner = Runner(app.journal)
                                while (!run.done) {
                                    leftScreen = false
                                    val opened = app.visible // Read after the reset, so leaving in between still counts.
                                    val updated = runner.next(run, pcm::read, { samples ->
                                        // Exactly digital silence is intentionally skipped; no speech/noise gate.
                                        if (samples.all { it == 0f }) Decoded(emptyList()) else loaded.decode(samples)
                                    }, ::checkActive) { monitor.latest.copy(visible = opened && !leftScreen) }
                                    wakeLock.get()?.renew(WINDOW_LEASE_MS)
                                    if (!payload.has("firstCommitSeconds")) payload.put("firstCommitSeconds", elapsed(started))
                                    if (!payload.has("firstTextSeconds") && updated.nextID > run.nextID)
                                        payload.put("firstTextSeconds", elapsed(started))
                                    run = updated
                                    app.changed()
                                    val progress = (run.completedSeconds / run.duration).toFloat()
                                    val message = getString(R.string.asr_notification_progress, timeLabel(run.completedSeconds), timeLabel(run.duration))
                                    line.update { copy(fraction = progress) }
                                    withContext(Dispatchers.Main.immediate) {
                                        if (line.stopped == null) show(progressNote(message, progress))
                                    }
                                }
                            }
                        } finally { decoder = null }
                    }
                    outcome = "complete"
                    app.notice(NoticeKind.Success, R.string.asr_done)
                } catch (e: CancellationException) {
                    outcome = line.stopped ?: "interrupted"
                    if (outcome != RECORDING_DELETED) app.notice(NoticeKind.Info, when (outcome) {
                        "foreground_service_timeout" -> R.string.asr_paused_timeout
                        else -> R.string.asr_paused
                    })
                } finally {
                    payload.put("status", outcome).put("throughWindow", run.cursor)
                        .put("wallSeconds", elapsed(started)).put("health", monitor.finish())
                    if (!app.deleted(clip.id)) app.journal.attempt(run.id, id, payload)
                }
            }
            if (run.done) line.completed()
            if (run.done && line.stopped == null) separate(clip, run, requested = false)
        } catch (_: CancellationException) {
            // Stopped before there was anything to save.
        } catch (e: Exception) {
            line.failed()
            // Its checkpoints go away with the recording.
            if (app.deleted(clipID)) return
            app.failed(AppError.Transcription, ErrorCause.of(e), modelID)
            app.notice(NoticeKind.Error, R.string.asr_stopped)
        } catch (e: LinkageError) {
            line.failed()
            app.failed(AppError.Transcription, ErrorCause.of(e), modelID)
            app.notice(NoticeKind.Error, R.string.asr_native_failed)
        } finally {
            // A version created while its recording was being deleted.
            if (line.stopped != null && app.deleted(clipID)) runCatching { app.journal.removeClip(clipID) }
        }
    }

    private suspend fun separate(clip: Clip, run: Run, requested: Boolean) {
        if (run.nextID == 0 || !app.models.ready(app.models.get(SPEAKER_MODEL))) return
        val message = getString(R.string.speaker_separating)
        wakeLock.get()?.renew(SPEAKER_LEASE_MS)
        withContext(Dispatchers.Main.immediate) { if (line.stopped == null) show(progressNote(message, null, stop = R.string.cancel)) }
        val pass = SpeakerPass(this)
        speakerPass = pass // Before checkActive, so a stop is seen by one or the other. And before Cancel can be pressed.
        line.update { copy(fraction = null, separating = true) }
        try {
            val labels = runSpeakerPass(pass, app.models, app.journal, clip, run, ::checkActive)
            app.changed()
            // After a plain transcription, one voice is no news.
            if (requested && labels.voices.isEmpty()) app.notice(NoticeKind.Info, R.string.speaker_none_found)
        } catch (_: CancellationException) {
            // The transcript is already complete.
        } catch (e: Exception) {
            app.failed(AppError.Speakers, ErrorCause.of(e), SPEAKER_MODEL)
            app.notice(NoticeKind.Error, R.string.speaker_failed)
        } catch (e: LinkageError) {
            app.failed(AppError.Speakers, ErrorCause.of(e), SPEAKER_MODEL)
            app.notice(NoticeKind.Error, R.string.speaker_failed)
        } finally { speakerPass = null }
    }

    private fun progressNote(body: String, fraction: Float?, stop: Int = R.string.pause) = note(getString(R.string.asr_notification_title), body, fraction,
        actions = listOf(getString(stop) to PAUSE))

    private fun releaseWakeLock() {
        wakeLock.getAndSet(null)?.close()
    }
    private fun checkActive() {
        if (line.stopped != null) throw CancellationException()
    }
    private fun pause(reason: String) {
        val why = if (reason == USER_PAUSE && speakerPass != null) VOICES_CANCELED else reason
        if (!line.stop(why)) return
        if (stopsQueue(why)) releaseWakeLock() // Otherwise the line goes on under the same limit.
        speakerPass?.let { return it.cancel() } // Ends at once, so there is no wait to show.
        line.update { copy(pausing = true) }
        decoder?.cancel()
        if (!timedOut && stopsQueue(why)) show(note(getString(R.string.asr_pausing), getString(R.string.asr_saved)))
    }
    override fun onTimeout(startId: Int, fgsType: Int) {
        app.failed(AppError.TranscriptionTimeout, ErrorCause.System)
        try { pause("foreground_service_timeout") }
        finally { detachOnTimeout() } // sherpa may still be unwinding; never hold the FGS past the deadline
    }
    override fun onDestroy() {
        releaseWakeLock()
        if (working) pause("service_destroyed")
        app.stopTranscribing = null
        super.onDestroy()
    }
}

/** 1 Hz process RSS (Java + native + mappings, resident shared pages counted in full). Not PSS. */
private class AttemptMonitor(private val context: Context, private val started: Long) : AutoCloseable {
    private val battery = context.getSystemService(BatteryManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    private val scheduler = Executors.newSingleThreadScheduledExecutor()
    private val samples = mutableListOf<Sample>()
    private val initialBattery = battery()
    private var done = false
    /** Refreshed once a second here, so saving a window only reads a field. */
    @Volatile var latest = WindowConditions()
        private set
    private data class Sample(val t: Double, val rss: Long?, val thermal: Int)

    init {
        sample()
        scheduler.scheduleWithFixedDelay({ sample() }, 1, 1, TimeUnit.SECONDS)
    }
    private fun battery(): JSONObject {
        fun property(key: Int) = battery.getIntProperty(key).takeIf { it != Int.MIN_VALUE }
        return JSONObject().put("percent", property(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: JSONObject.NULL)
            .put("chargeMicroAh", property(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER) ?: JSONObject.NULL)
            .put("plugged", plugged() ?: JSONObject.NULL).put("powerSave", power.isPowerSaveMode)
    }
    private fun plugged() = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1)
    @Synchronized private fun sample() {
        if (done) return
        val status = runCatching { File("/proc/self/status").useLines { processStatus(it) } }.getOrNull()
        val thermal = power.currentThermalStatus
        // The cable changes rarely: ask Android every ten samples.
        val plug = if (samples.size % 10 == 0) runCatching { plugged() }.getOrNull() else latest.plugged
        latest = WindowConditions(null, runCatching { power.isInteractive }.getOrNull(), status?.allowedCpus, thermal, plug)
        samples.add(Sample(elapsed(started), status?.rssBytes, thermal))
    }
    @Synchronized fun finish(): JSONObject {
        sample()
        done = true
        scheduler.shutdownNow()
        return JSONObject().put("memoryMetric", "sampled process VmRSS bytes (/proc/self/status)")
            .put("sampleIntervalSeconds", 1).put("peakRssBytes", samples.mapNotNull { it.rss }.maxOrNull() ?: JSONObject.NULL)
            .put("thermalInitial", samples.first().thermal).put("thermalHighest", samples.maxOf { it.thermal })
            .put("thermalFinal", samples.last().thermal).put("initialBattery", initialBattery).put("finalBattery", battery())
            .put("samples", JSONArray(samples.map { s -> JSONObject().put("t", s.t).put("rssBytes", s.rss ?: JSONObject.NULL).put("thermal", s.thermal) }))
    }
    override fun close() { scheduler.shutdownNow() }
}
