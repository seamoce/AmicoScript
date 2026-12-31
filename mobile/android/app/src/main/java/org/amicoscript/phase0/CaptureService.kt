package org.amicoscript.phase0

import android.Manifest
import android.annotation.SuppressLint
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.media.MediaRecorder
import android.os.Build
import android.os.Process
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

/** How long reading may fall behind before audio is lost. A second of audio is synced to disk between two reads. */
private const val CAPTURE_MARGIN_SECONDS = 10

internal class CaptureService : LocalService(MIC_CHANNEL, MIC_NOTIFICATION) {
    private val request = AtomicReference<String?>(null)
    override fun owns(id: String) = app.operation.value?.id == id
    override fun release(id: String) = app.release(id)

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action in listOf(PAUSE, SAVE, DISCARD)) {
            if (matches(intent)) end(requireNotNull(intent?.action)) else if (token == null) stopSelf(startId)
            return Service.START_NOT_STICKY
        }
        val id = validStart(intent) ?: run { if (token == null) stopSelf(startId); return Service.START_NOT_STICKY }
        token = id
        val recovered = intent?.getStringExtra("draft")
        val folder = intent?.getStringExtra("folder")
        app.recordedFrames.value = 0L
        try {
            check(checkSelfPermission(Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED)
            // Android 10 predates the microphone FGS type; its foreground recorder still uses RECORD_AUDIO.
            val type = if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
            promote(note(getString(R.string.opening_mic), getString(R.string.preparing_capture), actions = listOf(getString(R.string.pause) to PAUSE)), type)
        } catch (e: Exception) {
            app.failed(AppError.RecordingStart, ErrorCause.of(e))
            app.notice(NoticeKind.Error, R.string.microphone_start_failed)
            finish(id)
            return Service.START_NOT_STICKY
        }
        app.pausedCapture.value = null
        app.onHidden[this] = {
            if (!app.controls(MIC_CHANNEL)) end("notification_unavailable")
            // Restores controls that were enabled or dismissed while the app was open.
            else if (app.micLive.value && request.get() == null) show(captureNote())
        }
        app.io.launch {
            var draft: String? = recovered
            try {
                val previous = recovered?.let { app.drafts.getPending(it).also { pending -> check(pending?.canResume == true) } }
                val current = previous?.id ?: app.drafts.begin()
                draft = current
                // Losing the folder must not cost the recording.
                if (previous == null && folder != null) runCatching { app.journal.organization.move(listOf(current), folder) }
                record(id, current, previous?.frames ?: 0L)
                when (request.get()) {
                    SAVE -> {
                        app.update(id, getString(R.string.saving_draft), pausing = true)
                        show(note(getString(R.string.saving_draft), getString(R.string.mic_off_saving)))
                        val saved = app.saveRecording(current)
                        app.select(saved, Review.Recorded)
                        app.transcribeNow(saved)
                    }
                    DISCARD -> { app.discardDraft(current); app.notice(NoticeKind.Success, R.string.draft_discarded) }
                    PAUSE -> app.notice(NoticeKind.Info, R.string.mic_paused)
                    "notification_unavailable" -> app.notice(NoticeKind.Info, R.string.mic_paused_notification)
                    else -> {
                        app.failed(AppError.RecordingInterrupted, ErrorCause.System)
                        app.notice(NoticeKind.Error, R.string.mic_interrupted)
                    }
                }
            } catch (e: Exception) {
                app.failed(AppError.Recording, ErrorCause.of(e))
                app.notice(NoticeKind.Error, R.string.mic_recover)
            }
            finally {
                val paused = runCatching { draft?.let(app.drafts::getPending)?.takeIf { it.frames != null } }.getOrNull()
                withContext(Dispatchers.Main.immediate) {
                    app.micLive.value = false
                    app.pausedCapture.value = paused
                    finish(id)
                    if (paused != null) show(note(getString(R.string.recording_paused), getString(R.string.mic_paused_open), active = false))
                }
            }
        }
        return Service.START_NOT_STICKY
    }

    @SuppressLint("MissingPermission") // checked before promoting the user-started service; platform checks again
    private fun record(id: String, draft: String, previousFrames: Long) {
        val min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(min > 0)
        fun open(bytes: Int) = AudioRecord(MediaRecorder.AudioSource.MIC, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(min * 2, bytes))
        // A transcription may keep the processor and the disk busy. Android holds the audio until this thread reads it.
        val recorder = open(CAPTURE_MARGIN_SECONDS * SAMPLE_RATE * 2).let {
            if (it.state == AudioRecord.STATE_INITIALIZED) it else { it.release(); open(SAMPLE_RATE) }
        }
        val callback = object : AudioManager.AudioRecordingCallback() {
            override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>) {
                if (configs.any { it.clientAudioSessionId == recorder.audioSessionId && it.isClientSilenced }) end("system_silenced")
            }
        }
        var ordinal = app.drafts.next(draft)
        var savedFrames = previousFrames
        app.recordedFrames.value = savedFrames
        app.levels.begin(draft)
        val input = ShortArray(SAMPLE_RATE / 10)
        val part = ByteArray(SAMPLE_RATE * 2)
        var buffered = 0
        var firstInput = true
        var route: Int? = null
        // This thread goes back to the pool afterwards, so it gets its priority back.
        val priority = Process.getThreadPriority(Process.myTid())
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
        try {
            check(recorder.state == AudioRecord.STATE_INITIALIZED)
            recorder.registerAudioRecordingCallback(mainExecutor, callback)
            if (request.get() != null) return
            recorder.startRecording()
            check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            while (request.get() == null) {
                if (!app.visible && !app.controls(MIC_CHANNEL)) { end("notification_unavailable"); break }
                val count = recorder.read(input, 0, input.size, AudioRecord.READ_BLOCKING)
                if (count <= 0 || recorder.activeRecordingConfiguration?.isClientSilenced == true) { end("system_interrupted"); break }
                val device = recorder.routedDevice?.id
                if (route != null && route != device) { end("input_route_changed"); break }
                if (device != null) route = device
                if (firstInput && request.get() == null) {
                    firstInput = false
                    app.micLive.value = true
                    val vib = if (Build.VERSION.SDK_INT >= 31) getSystemService(VibratorManager::class.java).defaultVibrator
                        else @Suppress("DEPRECATION") getSystemService(Vibrator::class.java)
                    runCatching { vib.vibrate(VibrationEffect.createOneShot(25, VibrationEffect.DEFAULT_AMPLITUDE)) }
                    show(captureNote())
                }
                var peak = 0
                for (i in 0 until count) {
                    if (savedFrames + buffered / 2 >= MAX_FRAMES) { end(SAVE); break }
                    val x = input[i].toInt()
                    peak = maxOf(peak, abs(x))
                    part[buffered++] = x.toByte(); part[buffered++] = (x shr 8).toByte()
                    if (buffered == part.size) {
                        app.drafts.append(draft, ordinal++, part, buffered)
                        savedFrames += buffered / 2
                        buffered = 0
                    }
                }
                app.levels.add(peak / 32768f)
                app.recordedFrames.value = savedFrames + buffered / 2
            }
        } finally {
            runCatching { recorder.unregisterAudioRecordingCallback(callback) }
            runCatching { recorder.stop() }
            recorder.release() // before draining the last part or assembling the saved file
            app.micLive.value = false
            runCatching { Process.setThreadPriority(priority) }
            if (buffered > 0 && request.get() != DISCARD) app.drafts.append(draft, ordinal, part, buffered)
        }
        app.update(id, getString(R.string.mic_off))
    }

    private fun captureNote() = note(getString(R.string.mic_notification_title), getString(R.string.mic_notification_detail),
        runningSince = System.currentTimeMillis() - app.recordedFrames.value * 1000 / SAMPLE_RATE,
        actions = listOf(getString(R.string.pause) to PAUSE, getString(R.string.stop_and_save) to SAVE))
    private fun end(action: String) {
        if (request.compareAndSet(null, action)) token?.let { app.update(it, getString(R.string.closing_mic), pausing = true) }
    }
    override fun onDestroy() { end("service_destroyed"); super.onDestroy() }
}
