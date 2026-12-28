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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CancellationException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

// Allows four hours of audio at the benchmark target with room for setup, below Play’s two-hour daily mark for one run.
private const val WAKE_LOCK_TIMEOUT_MS = 90 * 60 * 1000L

internal class TranscribeService : LocalService(ASR_CHANNEL, ASR_NOTIFICATION) {
    private val stop = AtomicReference<String?>(null)
    private val wakeLock = AtomicReference<PowerManager.WakeLock?>(null)
    @Volatile private var decoder: Decoder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == PAUSE) {
            if (matches(intent)) pause("user_pause") else if (token == null) stopSelf(startId)
            return Service.START_NOT_STICKY
        }
        val id = validStart(intent) ?: run { if (token == null) stopSelf(startId); return Service.START_NOT_STICKY }
        token = id
        val clipID = intent?.getStringExtra("clip").orEmpty()
        val modelID = intent?.getStringExtra("model").orEmpty()
        val runID = intent?.getStringExtra("run")
        val started = SystemClock.elapsedRealtime()
        try {
            promote(progressNote(getString(R.string.loading_model), null), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            val lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "org.amicoscript:TranscribeService")
            wakeLock.set(lock)
            lock.setReferenceCounted(false)
            lock.acquire(WAKE_LOCK_TIMEOUT_MS)
        } catch (failure: Throwable) {
            releaseWakeLock()
            if (failure !is Exception && failure !is LinkageError) throw failure
            app.notices.value = getString(R.string.asr_start_failed)
            finish(id)
            return Service.START_NOT_STICKY
        }
        app.onHidden = { if (!app.controls(ASR_CHANNEL)) pause("notification_unavailable") }
        app.io.launch {
            try {
                val model = app.models.get(modelID)
                val clip = requireNotNull(app.clips.get(clipID))
                val original = if (runID == null) app.journal.create(clipID, clip.duration, modelID, model.revision)
                    else requireNotNull(app.journal.run(runID))
                var run = original
                check(run.clip == clip.id && run.duration == clip.duration && run.model == model.id && run.revision == model.revision)
                check(run.version == CHECKPOINT_VERSION)
                app.selection.value = Selection(clip.id, run.id)
                app.changed()
                if (intent?.getBooleanExtra("speakersOnly", false) == true) {
                    check(run.done)
                    separate(clip, run, id)
                    return@launch
                }
                check(!run.done)
                val includeWords = if (runID == null) app.preferences.getBoolean("benchmarkWordTimings", true)
                    else app.journal.attempts(run.id).firstOrNull()?.optBoolean("includeWordTimingsInExport", true) ?: true
                AttemptMonitor(this@TranscribeService, started).use { monitor ->
                    val payload = JSONObject().put("attemptId", id).put("status", "running_or_system_interrupted")
                        .put("includeWordTimingsInExport", includeWords)
                        .put("fromWindow", run.cursor).put("startedAtEpochMs", System.currentTimeMillis())
                        .put("platform", app.platform()).put("notificationControlsAtStart", app.controls(ASR_CHANNEL))
                        .put("modelPin", model.pin).put("modelPreparation", app.models.receipt(model) ?: JSONObject.NULL)
                    var outcome = "failed"
                    app.journal.attempt(run.id, id, payload)
                    try {
                        checkActive()
                        val load = SystemClock.elapsedRealtime()
                        app.models.load(model).use { loaded ->
                            decoder = loaded
                            try {
                                payload.put("loadSeconds", elapsed(load))
                                app.journal.attempt(run.id, id, payload)
                                app.update(id, getString(R.string.asr_processing), (run.completedSeconds / run.duration).toFloat())
                                PcmSource(clip).use { pcm ->
                                    val runner = Runner(app.journal)
                                    while (!run.done) {
                                        val updated = runner.next(run, pcm::read, { samples ->
                                            // Exactly digital silence is intentionally skipped; no speech/noise gate.
                                            if (samples.all { it == 0f }) Decoded(emptyList()) else loaded.decode(samples)
                                        }, ::checkActive)
                                        if (!payload.has("firstCommitSeconds")) payload.put("firstCommitSeconds", elapsed(started))
                                        if (!payload.has("firstTextSeconds") && updated.nextID > run.nextID)
                                            payload.put("firstTextSeconds", elapsed(started))
                                        run = updated
                                        app.changed()
                                        val progress = (run.completedSeconds / run.duration).toFloat()
                                        val message = getString(R.string.asr_notification_progress, timeLabel(run.completedSeconds), timeLabel(run.duration))
                                        app.update(id, message, progress)
                                        withContext(Dispatchers.Main.immediate) {
                                            if (stop.get() == null) show(progressNote(message, progress))
                                        }
                                    }
                                }
                            } finally { decoder = null }
                        }
                        outcome = "complete"
                        app.notices.value = getString(R.string.asr_done)
                    } catch (e: CancellationException) {
                        outcome = stop.get() ?: "interrupted"
                        app.notices.value = getString(when (outcome) {
                            "notification_unavailable" -> R.string.asr_paused_notification
                            "foreground_service_timeout" -> R.string.asr_paused_timeout
                            else -> R.string.asr_paused
                        })
                    } finally {
                        payload.put("status", outcome).put("throughWindow", run.cursor)
                            .put("wallSeconds", elapsed(started)).put("health", monitor.finish())
                        app.journal.attempt(run.id, id, payload)
                    }
                }
                if (run.done && stop.get() == null) separate(clip, run, id)
            } catch (_: Exception) {
                app.notices.value = getString(R.string.asr_stopped)
            } catch (_: LinkageError) {
                app.notices.value = getString(R.string.asr_native_failed)
            } finally {
                releaseWakeLock()
                withContext(Dispatchers.Main.immediate) { finish(id) }
            }
        }
        return Service.START_NOT_STICKY
    }

    private suspend fun separate(clip: Clip, run: Run, token: String) {
        if (run.nextID == 0 || !app.models.ready(app.models.get(SPEAKER_MODEL))) return
        val message = getString(R.string.speaker_separating)
        app.update(token, message)
        withContext(Dispatchers.Main.immediate) { if (stop.get() == null) show(progressNote(message, null)) }
        try {
            runSpeakerPass(app.models, app.journal, clip, run, ::checkActive)
            app.changed()
        } catch (_: CancellationException) {
            // Sherpa's native call is blocking. Discard its result on cancel; the transcript is already complete.
        } catch (_: Exception) {
            app.notices.value = getString(R.string.speaker_failed)
        } catch (_: LinkageError) {
            app.notices.value = getString(R.string.speaker_failed)
        }
    }

    private fun progressNote(body: String, fraction: Float?) = note(getString(R.string.asr_notification_title), body, fraction,
        actions = listOf(getString(R.string.pause) to PAUSE))

    private fun releaseWakeLock() {
        wakeLock.getAndSet(null)?.let { if (it.isHeld) it.release() }
    }
    private fun checkActive() {
        if (!app.visible && !app.controls(ASR_CHANNEL)) {
            stop.compareAndSet(null, "notification_unavailable")
            releaseWakeLock()
        }
        if (stop.get() != null) throw CancellationException()
    }
    private fun pause(reason: String) {
        val firstStop = stop.compareAndSet(null, reason)
        releaseWakeLock()
        if (!firstStop) return
        token?.let { app.update(it, getString(R.string.asr_pausing), pausing = true) }
        decoder?.cancel()
        if (!timedOut) show(note(getString(R.string.asr_pausing), getString(R.string.asr_saved)))
    }
    override fun onTimeout(startId: Int, fgsType: Int) {
        try { pause("foreground_service_timeout") }
        finally { detachOnTimeout() } // sherpa may still be unwinding; never hold the FGS past the deadline
    }
    override fun onDestroy() {
        releaseWakeLock()
        if (app.operation.value?.id == token) pause("service_destroyed")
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
    private data class Sample(val t: Double, val rss: Long?, val thermal: Int)

    init {
        sample()
        scheduler.scheduleWithFixedDelay({ sample() }, 1, 1, TimeUnit.SECONDS)
    }
    private fun battery(): JSONObject {
        fun property(key: Int) = battery.getIntProperty(key).takeIf { it != Int.MIN_VALUE }
        val plug = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1)
        return JSONObject().put("percent", property(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: JSONObject.NULL)
            .put("chargeMicroAh", property(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER) ?: JSONObject.NULL)
            .put("plugged", plug ?: JSONObject.NULL).put("powerSave", power.isPowerSaveMode)
    }
    @Synchronized private fun sample() {
        if (done) return
        val rss = runCatching { File("/proc/self/status").useLines { lines ->
            lines.firstOrNull { it.startsWith("VmRSS:") }?.trim()?.split(Regex("\\s+"))?.getOrNull(1)?.toLongOrNull()?.times(1024)
        } }.getOrNull()
        samples.add(Sample(elapsed(started), rss, power.currentThermalStatus))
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
