package org.amicoscript.phase0

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.annotation.RequiresApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.concurrent.TimeUnit

internal const val MODEL_CHANNEL = "model-download"
private const val MODEL_NOTIFICATION = 32
private const val DOWNLOAD_JOB = 320
private const val TICKET = "download-ticket"

internal object ModelDownload {
    fun start(app: PhaseApp, ticket: DownloadTicket, remaining: Long): Boolean = runCatching {
        check(app.visible)
        if (Build.VERSION.SDK_INT >= 34) {
            val info = JobInfo.Builder(DOWNLOAD_JOB, ComponentName(app, ModelDownloadJob::class.java))
                .setUserInitiated(true)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setEstimatedNetworkBytes(remaining, 0)
                .setExtras(android.os.PersistableBundle().apply { putString(TICKET, ticket.token) })
                .build()
            (app.getSystemService(JobScheduler::class.java).schedule(info) == JobScheduler.RESULT_SUCCESS).also { scheduled ->
                if (scheduled) app.showQueuedDownload(ticket)
            }
        } else startService(app, ticket)
    }.getOrDefault(false)

    /** JobScheduler retries its own stops; only the legacy service may need a visible restart. */
    fun restore(app: PhaseApp, ticket: DownloadTicket): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= 34) {
            app.getSystemService(JobScheduler::class.java).getPendingJob(DOWNLOAD_JOB)?.extras?.getString(TICKET) == ticket.token
        } else {
            val userStopped = Build.VERSION.SDK_INT >= 30 && app.getSystemService(ActivityManager::class.java)
                .getHistoricalProcessExitReasons(app.packageName, 0, 1).any {
                    it.timestamp >= ticket.submittedAt && it.reason == ApplicationExitInfo.REASON_USER_REQUESTED
                }
            app.visible && !userStopped && startService(app, ticket)
        }
    }.getOrDefault(false)

    private fun startService(app: PhaseApp, ticket: DownloadTicket) = app.startForegroundService(
        Intent(app, ModelDownloadService::class.java).putExtra(TICKET, ticket.encode())) != null

    fun cancel(app: PhaseApp) {
        if (Build.VERSION.SDK_INT >= 34) app.getSystemService(JobScheduler::class.java).cancel(DOWNLOAD_JOB)
        else app.stopService(Intent(app, ModelDownloadService::class.java))
        app.notifications.cancel(MODEL_NOTIFICATION)
    }
}

private fun PhaseApp.downloadNote(ticket: DownloadTicket, state: Preparation? = null, total: Long = 0): Notification {
    val working = state as? Preparation.Working
    val final = state is Preparation.Ready || state is Preparation.Failed
    val home = PendingIntent.getActivity(this, MODEL_NOTIFICATION, Intent(this, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
    val progress: Int? = working?.takeIf { total > 0 }?.let { (100.0 * it.bytes / total).toInt().coerceIn(0, 100) }
    val detail = when {
        state is Preparation.Ready -> getString(R.string.download_notice_ready)
        state is Preparation.Failed -> getString(R.string.download_notice_failed)
        working?.canceling == true -> getString(R.string.download_canceling)
        working?.loading == true -> getString(R.string.model_testing)
        working?.waitingForSlot == true -> getString(R.string.download_notice_waiting)
        working?.queued == true -> getString(R.string.download_notice_queued)
        progress != null -> getString(R.string.download_notice_progress, progress)
        else -> getString(R.string.model_connecting)
    }
    return Notification.Builder(this, MODEL_CHANNEL).setSmallIcon(R.drawable.ic_amico_mark)
        .setContentTitle(ticket.name).setContentText(detail).setContentIntent(home)
        .setOnlyAlertOnce(true).setOngoing(!final).setAutoCancel(final).setVisibility(Notification.VISIBILITY_PRIVATE)
        .apply {
            if (!final) {
                setProgress(100, progress ?: 0, progress == null || working.loading || working.waitingForSlot)
                if (working?.canceling != true) {
                    val request = Intent(this@downloadNote, CancelModelDownload::class.java).putExtra(TICKET, ticket.token)
                        .setData(Uri.parse("amicoscript://model-download/${ticket.token}"))
                    val cancel = PendingIntent.getBroadcast(this@downloadNote, MODEL_NOTIFICATION, request, PendingIntent.FLAG_IMMUTABLE)
                    addAction(Notification.Action.Builder(null, getString(R.string.cancel), cancel).build())
                }
            }
        }.build()
}

private fun PhaseApp.watchDownload(ticket: DownloadTicket, show: (Notification) -> Unit): Job = main.launch {
    val total = runCatching { models.get(ticket.key).bytes }.getOrDefault(0L)
    preparation.state.collect { state ->
        if (state is Preparation.Working && state.key == ticket.key && controls(MODEL_CHANNEL)) show(downloadNote(ticket, state, total))
    }
}

private fun PhaseApp.showQueuedDownload(ticket: DownloadTicket) {
    if (controls(MODEL_CHANNEL)) runCatching {
        notifications.notify(MODEL_NOTIFICATION, downloadNote(ticket, Preparation.Working(ticket.key, true, queued = true)))
    }
}

internal fun PhaseApp.finishDownload(ticket: DownloadTicket, result: Preparation?) {
    if (result != null && controls(MODEL_CHANNEL)) runCatching { notifications.notify(MODEL_NOTIFICATION, downloadNote(ticket, result)) }
    else notifications.cancel(MODEL_NOTIFICATION)
}

internal class CancelModelDownload : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val token = intent.getStringExtra(TICKET) ?: return
        (context.applicationContext as PhaseApp).preparation.cancel(token)
    }
}

@RequiresApi(34)
internal class ModelDownloadJob : JobService() {
    private val app get() = application as PhaseApp
    private var attempt: DownloadAttempt? = null
    private var observing: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val ticket = app.preparation.pending(params.extras.getString(TICKET)) ?: return false
        // Required even when notification permission is denied; Android can show the job in Task Manager.
        setNotification(params, MODEL_NOTIFICATION, app.downloadNote(ticket), JOB_END_NOTIFICATION_POLICY_DETACH)
        val source = params.network?.let(PinnedHttps::open) ?: RangeSource { _, _, _, _ -> throw IOException("No job network") }
        attempt = app.preparation.begin(ticket, source) { result ->
            attempt = null
            observing?.cancel()
            app.finishDownload(ticket, result)
            jobFinished(params, false)
        }
        observing = app.watchDownload(ticket) { setNotification(params, MODEL_NOTIFICATION, it, JOB_END_NOTIFICATION_POLICY_DETACH) }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        val active = attempt ?: return false
        attempt = null
        observing?.cancel()
        val retry = params.stopReason != JobParameters.STOP_REASON_USER && app.preparation.pending(active.ticket.token) != null
        app.preparation.stop(active, retry)
        if (retry) app.showQueuedDownload(active.ticket)
        else app.finishDownload(active.ticket, app.preparation.state.value as? Preparation.Failed)
        return retry
    }

    override fun onDestroy() {
        observing?.cancel()
        attempt?.let { app.preparation.stop(it, retry = true) }
        super.onDestroy()
    }
}

internal class ModelDownloadService : Service() {
    private val app get() = application as PhaseApp
    private var attempt: DownloadAttempt? = null
    private var observing: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (attempt != null) return START_REDELIVER_INTENT
        val requested = DownloadTicket.decode(intent?.getStringExtra(TICKET))
        if (requested == null) { stopSelf(startId); return START_NOT_STICKY }
        val ticket = app.preparation.pending(requested.token)
        try {
            startForeground(MODEL_NOTIFICATION, app.downloadNote(requested), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            if (ticket == null) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(startId); return START_NOT_STICKY }
            // Unlike JobScheduler, a foreground service does not keep the CPU awake by itself.
            wakeLock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "org.amicoscript:ModelDownload")
                .apply { setReferenceCounted(false); acquire(TimeUnit.HOURS.toMillis(6)) }
        } catch (_: Exception) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            ticket?.let(app.preparation::failStart)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        attempt = app.preparation.begin(ticket, PinnedHttps.open(null)) { result ->
            attempt = null
            observing?.cancel()
            releaseWakeLock()
            stopForeground(STOP_FOREGROUND_DETACH)
            app.finishDownload(ticket, result)
            stopSelf()
        }
        observing = app.watchDownload(ticket) { runCatching { app.notifications.notify(MODEL_NOTIFICATION, it) } }
        return START_REDELIVER_INTENT
    }

    override fun onDestroy() {
        observing?.cancel()
        releaseWakeLock()
        attempt?.let { app.preparation.stop(it, retry = true) }
        super.onDestroy()
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }
}
