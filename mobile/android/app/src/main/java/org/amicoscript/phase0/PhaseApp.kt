package org.amicoscript.phase0

import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.PersistableBundle
import android.os.SystemClock
import androidx.annotation.StringRes
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

internal const val ASR_CHANNEL = "transcription"
internal const val MIC_CHANNEL = "recording"
private const val OLD_MIC_CHANNEL = "microphone"
internal const val EXTRA_TOKEN = "operationToken"
internal const val PAUSE = "org.amicoscript.phase0.PAUSE"
internal const val SAVE = "org.amicoscript.phase0.SAVE"
internal const val DISCARD = "org.amicoscript.phase0.DISCARD"
internal const val ASR_NOTIFICATION = 30
internal const val MIC_NOTIFICATION = 31

/** Short work in the foreground, one at a time. A transcription has its own place: see [Transcription]. */
internal data class Operation(val id: String, val kind: String, val message: String, val fraction: Float? = null, val pausing: Boolean = false)
internal enum class NoticeKind { Success, Error, Info }
internal data class Notice(val message: String, val kind: NoticeKind, val summarizedOn: SettingsPage? = null) {
    fun duplicates(page: SettingsPage?) = page != null && page == summarizedOn
}
internal enum class Review { Imported, Shared, Recorded }
internal data class Selection(val clip: String? = null, val run: String? = null, val review: Review? = null, val line: Int? = null)

/** What to show while [wanted] is still loading: the screen already [loaded], never a blank one. Leaving a recording needs no data. */
internal fun settled(wanted: Selection, loaded: Selection, clip: String?, run: String?): Selection =
    if (wanted.clip == null || (wanted.clip == clip && (wanted.run == null || wanted.run == run))) wanted else loaded

internal class PhaseApp : Application() {
    val main = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val preferences by lazy { getSharedPreferences("notebook", Context.MODE_PRIVATE) }
    val updates by lazy { PlayUpdates(this) }
    val preparation by lazy { ModelPreparation(this) }
    val queuedRecordings by lazy { recordingQueue() }
    val readerModel by lazy { ReaderModel(this) }
    val readerGeneration = ReaderGeneration(this)
    fun pack(key: String): Model? = if (key == READER_MODEL) ReaderModel.PACK else models.items.firstOrNull { it.id == key }
    fun store(key: String): PackStore = if (key == READER_MODEL) readerModel else models
    val session = SessionDiagnostics()
    val errors by lazy { ErrorLog(File(noBackupFilesDir, "errors.log")) }
    val crashes by lazy { CrashLog(File(noBackupFilesDir, "crash.log")) }
    val operation = MutableStateFlow<Operation?>(null)
    val transcription = MutableStateFlow<Transcription?>(null)
    private val claims = Any()
    /** The service is between two recordings, while a new model is tested. */
    @Volatile private var betweenRecordings = false
    val canTranscribe get() = transcription.value == null && !betweenRecordings && operation.value?.let { !sharesWithTranscription(it.kind) } != true
    private val importLock = Any()
    private var importCancellation: ImportCancellation? = null
    private val mutableImportProgress = MutableStateFlow<ImportProgress?>(null)
    val importProgress = mutableImportProgress.asStateFlow()
    val notices = MutableStateFlow<Notice?>(null)
    val revision = MutableStateFlow(0)
    /** From the notification of a failed download. */
    val modelsRequested = MutableStateFlow(false)
    val selection = MutableStateFlow(Selection())
    val pausedCapture = MutableStateFlow<PendingDraft?>(null)
    val micLive = MutableStateFlow(false)
    val levels = LiveLevels()
    val recordedFrames = MutableStateFlow(0L)
    val visibility = MutableStateFlow(false)
    var visible: Boolean
        get() = visibility.value
        set(value) { visibility.value = value }
    /** Set by the running service. Main thread only. */
    var stopTranscribing: ((String) -> Unit)? = null
    /** From any screen. The work saved so far stays, and can be resumed. */
    fun pauseTranscription() { stopTranscribing?.invoke(USER_PAUSE) }
    val onHidden = mutableMapOf<LocalService, () -> Unit>() // main thread only; recording and transcribing can run together
    val clips by lazy { Clips(File(noBackupFilesDir, "clips")).also {
        it.cleanStaging()
        val restored = runCatching { recoverLibraryBackup(it, { journal }) }.isSuccess
        val cleared = runCatching { cleanBackupSave(it) }.isSuccess
        if (!restored || !cleared) notice(NoticeKind.Error, R.string.backup_cleanup_failed)
        example.recover(it)
    } }
    private val reportedUnreadableClip = java.util.concurrent.atomic.AtomicBoolean()
    fun libraryClips(): List<Clip> = clips.list {
        if (reportedUnreadableClip.compareAndSet(false, true)) notice(NoticeKind.Error, R.string.backup_library_unreadable)
    }
    private val example by lazy {
        val eligible = runCatching { packageManager.getPackageInfo(packageName, 0) }.getOrNull()?.let { info ->
            isNewExampleInstall(info.firstInstallTime, info.lastUpdateTime, preferences.getBoolean("welcomed", false))
        } ?: false
        journal.initializeExampleOffer(eligible)
        ExampleRecording(journal) { assets.open(it) }
    }
    val models by lazy {
        Models(this, File(noBackupFilesDir, "models")).also { store ->
            if (!store.cleanStaging()) notice(NoticeKind.Error, R.string.model_cleanup_failed)
        }
    }
    val journal by lazy { Journal(File(noBackupFilesDir, "jobs.sqlite")) }
    val voiceIdentity by lazy { LocalVoiceIdentity(this) }
    val drafts by lazy {
        Drafts(File(noBackupFilesDir, "drafts"), clips).also { store ->
            // Run before exposing the store to capture or the library. Hidden drafts stay hidden if cleanup fails.
            if (runCatching { store.recoverCleanup() }.isFailure) notice(NoticeKind.Error, R.string.draft_cleanup_failed)
        }
    }
    private val removals by lazy { ClipRemoval(clips, drafts, journal) }
    private val libraryBackup by lazy { LibraryBackup(clips, journal, { drafts.getPending(it) != null }) }
    private val backupOperations = BackupOperations(this) { libraryBackup }
    val backupRestoreResult get() = backupOperations.result
    val backupProgress get() = backupOperations.progress
    fun openBackupPage() = backupOperations.clearResult()

    /** Use a fresh CreateDocument URI to save, and an OpenDocument URI to restore. */
    fun saveBackup(uri: Uri): Boolean = backupOperations.save(uri)
    fun restoreBackup(uri: Uri): Boolean = backupOperations.restore(uri)
    fun cancelBackup(): Boolean = backupOperations.cancel()
    suspend fun backupSizeEstimate(): Long? = withContext(Dispatchers.IO) { runCatching { libraryBackup.estimateBytes() }.getOrNull() }

    val notifications get() = getSystemService(NotificationManager::class.java)

    private val mainProcess get() = Application.getProcessName() == packageName

    override fun onCreate() {
        super.onCreate()
        if (!mainProcess) return // SpeakerService needs none of this, and must not touch the app's files.
        watchCrashes()
        updateNotificationChannels()
        watchQueuedRecordings()
        io.launch {
            clearShared()
            errors.prune()
            crashes.prune()
            if (!runCatching { removals.recover() }.getOrDefault(false)) {
                notice(NoticeKind.Error, R.string.deletion_recovery_failed)
            }
            changed()
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!mainProcess) return
        updateNotificationChannels()
    }

    private fun updateNotificationChannels() {
        // Android hides silent (low importance) channels from the lock screen by default, and an app can't raise an
        // existing channel. The replacement has default importance but makes no sound or vibration.
        notifications.deleteNotificationChannel(OLD_MIC_CHANNEL)
        notifications.createNotificationChannels(listOf(
            NotificationChannel(ASR_CHANNEL, getString(R.string.asr_channel), NotificationManager.IMPORTANCE_LOW),
            NotificationChannel(MODEL_CHANNEL, getString(R.string.download_notice_channel), NotificationManager.IMPORTANCE_LOW).apply {
                setSound(null, null)
                enableVibration(false)
            },
            NotificationChannel(MIC_CHANNEL, getString(R.string.mic_channel), NotificationManager.IMPORTANCE_DEFAULT).apply {
                setSound(null, null)
                enableVibration(false)
            }))
    }

    fun notice(kind: NoticeKind, @StringRes message: Int, vararg args: Any) =
        notice(kind, if (args.isEmpty()) getString(message) else getString(message, *args))

    fun notice(kind: NoticeKind, message: String, summarizedOn: SettingsPage? = null) {
        notices.value = Notice(message, kind, summarizedOn)
    }

    fun changed() { revision.update { it + 1 } }

    /** The caller decides when to show the offer; checking never adds a recording. */
    suspend fun canOfferExample(): Boolean = withContext(Dispatchers.IO) { example.canOffer() }
    suspend fun declineExample(): Boolean = withContext(Dispatchers.IO) { example.decline() }
    val exampleLanguage get() = Resources.getSystem().configuration.locales[0].language

    /** Returns what the caller can open via [selection]; null if unavailable or already deleted. */
    suspend fun acceptExample(): Selection? = withContext(Dispatchers.IO) {
        example.accept(clips, exampleLanguage)
    }

    private val exampleReply = MutableStateFlow<ExampleAnswer>(ExampleAnswer.Awaiting)
    val exampleAnswer = exampleReply.asStateFlow()

    /** Keep the button busy and open the result even if the activity is recreated while saving. */
    fun answerExample(accept: Boolean) {
        val before = exampleReply.value
        if (before != ExampleAnswer.Awaiting && before != ExampleAnswer.Failed) return
        if (!exampleReply.compareAndSet(before, ExampleAnswer.Saving)) return
        notices.value = null
        main.launch {
            try {
                exampleReply.value = if (accept) {
                    val recording = requireNotNull(acceptExample())
                    selection.value = recording
                    ExampleAnswer.Opening(recording)
                } else {
                    declineExample()
                    ExampleAnswer.Declined
                }
                changed()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                notice(NoticeKind.Error, if (accept) R.string.example_add_failed else R.string.example_no_failed)
                exampleReply.value = ExampleAnswer.Failed
            } finally {
                exampleReply.compareAndSet(ExampleAnswer.Saving, ExampleAnswer.Awaiting)
            }
        }
    }

    fun finishExampleAnswer(answer: ExampleAnswer, loadFailed: Boolean) {
        if (answer !is ExampleAnswer.Opening && answer != ExampleAnswer.Declined) return
        if (!exampleReply.compareAndSet(answer, ExampleAnswer.Answered)) return
        if (loadFailed && answer is ExampleAnswer.Opening && selection.compareAndSet(answer.selection, Selection())) {
            notice(NoticeKind.Error, R.string.example_open_failed)
            changed()
        }
    }

    /** Until the library has shown it, no filter or selection may hide it. */
    val added = MutableStateFlow<String?>(null)
    fun select(clip: Clip, review: Review) { added.value = clip.id; selection.value = Selection(clip.id, review = review); changed() }
    fun claim(kind: String, label: String): String? {
        val id = UUID.randomUUID().toString()
        synchronized(claims) {
            if ((transcription.value != null || betweenRecordings && kind != "model") && !sharesWithTranscription(kind)) return null
            if (!operation.compareAndSet(null, Operation(id, kind, label))) return null
        }
        notices.value = null
        return id
    }
    fun claimTranscription(request: Waiting): String? = synchronized(claims) { if (canTranscribe) begin(request) else null }
    /** From one recording to the next, with no moment in which something else could begin. */
    fun passTranscription(id: String, next: Waiting): String? = synchronized(claims) {
        if (transcription.value?.id == id) begin(next)
        else if (betweenRecordings) { betweenRecordings = false; if (canTranscribe) begin(next) else null }
        else null
    }
    fun pauseBetween(id: String) = synchronized(claims) {
        if (transcription.value?.id == id) { betweenRecordings = true; transcription.value = null }
    }
    private fun begin(request: Waiting) = UUID.randomUUID().toString().also {
        transcription.value = Transcription(it, request.clip, request.model, request.run)
    }
    /** Once it is stopping, nothing else is worth showing. */
    fun updateTranscription(id: String, change: Transcription.() -> Transcription) {
        transcription.update { if (it?.id == id && !it.pausing) it.change() else it }
    }
    fun releaseTranscription(id: String) {
        synchronized(claims) { betweenRecordings = false; if (transcription.value?.id == id) transcription.value = null }
        changed()
    }
    fun update(id: String, label: String, fraction: Float? = null, pausing: Boolean = false) {
        operation.update { if (it?.id == id && (!it.pausing || pausing)) it.copy(message = label, fraction = fraction, pausing = pausing) else it }
    }
    fun release(id: String) { operation.update { if (it?.id == id) null else it }; changed() }

    fun controls(channel: String) = notifications.areNotificationsEnabled() &&
        notifications.getNotificationChannel(channel)?.importance != NotificationManager.IMPORTANCE_NONE

    /** For work already claimed as [id]. */
    fun serviceStart(type: Class<out LocalService>, id: String, failure: AppError, extras: Intent.() -> Unit = {}): Boolean = try {
        check(visible)
        startForegroundService(Intent(this, type).putExtra(EXTRA_TOKEN, id).apply(extras))
        true
    } catch (e: Exception) {
        failed(failure, ErrorCause.of(e))
        notice(NoticeKind.Error, R.string.service_start_failed)
        false
    }

    fun local(kind: String, loading: String, error: String, action: suspend (String) -> Unit) {
        val id = claim(kind, loading) ?: return
        io.launch {
            try { action(id) }
            catch (e: Exception) { failed(AppError.ofKind(kind), ErrorCause.of(e)); notice(NoticeKind.Error, error) }
            catch (e: LinkageError) { failed(AppError.ofKind(kind), ErrorCause.of(e)); notice(NoticeKind.Error, R.string.native_unavailable) }
            finally { release(id) }
        }
    }

    /** Import state is separate from the operation slot so the current screen is unchanged. */
    fun importAudio(uri: Uri, review: Review) {
        val id = claim("import", getString(R.string.import_loading)) ?: return
        val cancellation = ImportCancellation()
        synchronized(importLock) {
            importCancellation = cancellation
            mutableImportProgress.value = ImportProgress(getString(R.string.imported_audio_name), ImportPhase.Copying(0, null), null)
        }
        io.launch {
            var lastUpdate = 0L
            var lastFraction: Float? = null
            try {
                val clip = clips.importUri(contentResolver, uri, getString(R.string.imported_audio_name), cancellation,
                    onName = { name -> mutableImportProgress.update { it?.copy(name = name) } },
                    onProgress = { phase ->
                        val now = SystemClock.elapsedRealtime()
                        val current = mutableImportProgress.value
                        if (current != null && (now - lastUpdate >= 100 || current.phase::class != phase::class)) {
                            val fraction = importFraction(phase, lastFraction)
                            if (fraction != null) lastFraction = fraction
                            mutableImportProgress.update { state -> state?.copy(phase = phase, fraction = fraction,
                                durationUs = (phase as? ImportPhase.Preparing)?.durationUs ?: state.durationUs) }
                            lastUpdate = now
                        }
                    })
                // It is in the library: from here on a cancel changes nothing.
                select(clip, review)
                transcribeNow(clip)
            } catch (e: Exception) {
                if (!cancellation.isCanceled && e !is CancellationException) {
                    failed(AppError.ofKind("import"), ErrorCause.of(e))
                    notice(NoticeKind.Error, R.string.import_failed)
                }
            } catch (e: LinkageError) {
                if (!cancellation.isCanceled) {
                    failed(AppError.ofKind("import"), ErrorCause.of(e))
                    notice(NoticeKind.Error, R.string.native_unavailable)
                }
            } finally {
                synchronized(importLock) {
                    if (importCancellation === cancellation) {
                        importCancellation = null
                        mutableImportProgress.value = null
                    }
                }
                release(id)
            }
        }
    }

    fun cancelImport() {
        val cancellation = synchronized(importLock) {
            importCancellation?.also {
                it.request()
                mutableImportProgress.update { progress -> progress?.copy(canceling = true) }
            }
        } ?: return
        io.launch { cancellation.cancelSignal() }
        io.launch { cancellation.closeStream() }
    }

    /** Titles touch neither audio nor checkpoints, so this does not claim the operation slot. */
    suspend fun rename(clipId: String, title: String): Boolean = withContext(Dispatchers.IO) {
        runCatching { clips.rename(clipId, title) }.isSuccess.also { changed() }
    }

    /** Like titles, folders and tags need no operation slot. Returns the message to show when the change failed. */
    suspend fun organize(change: Organization.() -> Unit): Int? = withContext(Dispatchers.IO) {
        try { journal.organization.change(); null }
        catch (_: FolderExists) { R.string.folder_exists }
        catch (_: Exception) { R.string.organize_failed }
        finally { changed() }
    }

    /** A draft has its folder from the start, under the id its recording keeps. */
    fun discardDraft(id: String) {
        drafts.discard(id)
        runCatching { journal.organization.forget(id) }
    }

    fun deleteRecordings(clipIds: List<String>) {
        local("delete", getString(R.string.deleting), getString(R.string.delete_failed)) {
            selection.update { if (it.clip in clipIds) Selection() else it }
            clearShared()
            try { removals.remove(clipIds) }
            finally {
                val gone = clipIds.filter { clips.get(it) == null }
                gone.forEach { queuedRecordings.drop(it) }
                // The clip is hidden first, so whatever the decoder still finishes has nowhere to go.
                withContext(Dispatchers.Main.immediate) { if (transcription.value?.clip in gone) stopTranscribing?.invoke(RECORDING_DELETED) }
            }
            notice(NoticeKind.Success, resources.getQuantityString(R.plurals.deleted, clipIds.size, clipIds.size))
        }
    }

    fun exportTranscript(runId: String, uri: Uri, format: TranscriptFormat, includeTimes: Boolean) {
        local("export", getString(R.string.export_saving), getString(R.string.export_failed)) {
            val text = transcript(runId, format, includeTimes).second
            requireNotNull(contentResolver.openOutputStream(uri, "wt")).use { it.write(text.encodeToByteArray()) }
            notice(NoticeKind.Success, R.string.export_saved)
        }
    }

    /** File name and contents, with corrections. */
    private fun transcript(runId: String, format: TranscriptFormat, includeTimes: Boolean): Pair<String, String> {
        val run = requireNotNull(journal.run(runId))
        val title = requireNotNull(clips.get(run.clip)).displayTitle(this, resources.configuration.locales[0])
        val lines = journal.lines(runId)
        check(lines.isNotEmpty())
        val labels = journal.speakers(runId)
        val names = labels?.assignments?.mapValues { (_, voice) -> labels.displayName(this, voice) }.orEmpty()
        return transcriptName(title, run.done, format) to format.render(lines, includeTimes, title, names)
    }

    private val shared get() = File(cacheDir, "shared")
    /** Receivers read the copy after the share sheet closes, so it stays until the next share, launch or deletion. */
    private fun clearShared() { shared.deleteRecursively() }

    fun transcriptName(title: String, done: Boolean, format: TranscriptFormat) =
        exportName(title, done, format, getString(R.string.transcript_filename), getString(R.string.partial_filename))

    /** A temporary copy for the share sheet, readable only by the app the user picks. Null on failure. */
    suspend fun shareTranscript(runId: String, format: TranscriptFormat, includeTimes: Boolean): Intent? = withContext(Dispatchers.IO) {
        runCatching {
            val (name, text) = transcript(runId, format, includeTimes)
            shareFile(name, format.mime, text)
        }.getOrNull()
    }

    suspend fun shareSession(): Intent? = withContext(Dispatchers.IO) {
        runCatching {
            val info = packageManager.getPackageInfo(packageName, 0)
            val report = JSONObject().put("schema", "amicoscript.android.session.v2").put("version", info.versionName)
                .put("build", info.longVersionCode).put("android", Build.VERSION.RELEASE).put("api", Build.VERSION.SDK_INT)
                .put("events", session.snapshot())
            // JSON is plain text; the broader share MIME also reaches recipients without an application/json filter.
            shareFile("amicoscript-session.json", "text/plain", addProblems(report).toString(2))
        }.getOrNull()
    }

    private fun shareFile(name: String, mime: String, text: String): Intent {
        clearShared()
        check(shared.mkdirs())
        val file = File(shared, name).apply { writeText(text) }
        val uri = FileProvider.getUriForFile(this, "$packageName.share", file)
        return Intent.createChooser(Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_TITLE, name).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .apply { clipData = ClipData.newRawUri(name, uri) }, null).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    /** Marked sensitive so Android hides the text from its clipboard preview. */
    suspend fun copyTranscript(runId: String, includeTimes: Boolean): Boolean {
        val text = withContext(Dispatchers.IO) { runCatching { transcript(runId, TranscriptFormat.TXT, includeTimes).second }.getOrNull() } ?: return false
        return runCatching {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(getString(R.string.transcript), text).apply {
                description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
            })
        }.isSuccess
    }

    suspend fun savePeople(clip: String, people: List<String>): Boolean = withContext(Dispatchers.IO) {
        runCatching { journal.savePeople(clip, people); changed() }.isSuccess
    }

    suspend fun saveSpeakers(run: String, labels: SpeakerLabels): Boolean = withContext(Dispatchers.IO) {
        runCatching { journal.saveSpeakers(run, labels); changed() }.isSuccess
    }

    /** Bookmarks and notes touch neither audio nor checkpoints, so they need no operation slot. */
    suspend fun saveMoment(moment: Moment): Boolean = withContext(Dispatchers.IO) {
        runCatching { journal.saveMoment(moment) }.isSuccess.also { changed() }
    }

    /** Bookmarks and notes as Markdown for the share sheet, made on the phone. Lines come from the open run, with corrections. */
    suspend fun shareMoments(clipId: String, runId: String?): Intent? = withContext(Dispatchers.IO) {
        runCatching {
            val clip = requireNotNull(clips.get(clipId))
            val title = clip.displayTitle(this@PhaseApp, resources.configuration.locales[0])
            val lines = runId?.let(journal::lines).orEmpty()
            val labels = runId?.let(journal::speakers)
            val entries = journal.moments(clipId).map { moment ->
                val line = momentLine(moment.at, lines)
                MomentEntry(line?.start ?: moment.at, line?.let { labels?.assignments?.get(it.id) }?.let { labels?.displayName(this@PhaseApp, it) },
                    if (moment.bookmarked) moment.name ?: getString(R.string.bookmark) else getString(R.string.note), line?.text, moment.note)
            }
            check(entries.isNotEmpty())
            val name = exportName("$title - ${getString(R.string.moments_title)}", true, TranscriptFormat.MARKDOWN)
            shareFile(name, TranscriptFormat.MARKDOWN.mime, renderMoments(title, entries))
        }.getOrNull()
    }

    suspend fun correct(runId: String, line: Int, text: String?): Boolean = withContext(Dispatchers.IO) {
        runCatching { journal.correct(runId, line, text) }.isSuccess.also { changed() }
    }

    fun export(runId: String, uri: Uri, includeText: Boolean) {
        local("export", getString(R.string.measurements_saving), getString(R.string.measurements_failed)) {
            val run = requireNotNull(journal.run(runId))
            check(!run.isExample)
            val clip = requireNotNull(clips.get(run.clip))
            val model = models.get(run.model)
            val attempts = journal.attempts(run.id)
            val first = attempts.firstOrNull()
            val compatible = model.revision == run.revision
            val pin = first?.optJSONObject("modelPin") ?: model.pin.takeIf { compatible }
            val preparation = first?.optJSONObject("modelPreparation") ?: if (compatible) models.receipt(model) else null
            val windows = journal.checkpoints(run.id)
            val languages = windows.mapNotNull { it.optString("language").takeUnless { s -> s.isBlank() || s == "null" } }.distinct()
            val lines = windows.flatMap { it.getJSONArray("segments").list { row -> row.line() } }
            val report = JSONObject().put("schema", "amicoscript.android.phase0.v1").put("runId", run.id)
                .put("model", pin ?: JSONObject().put("id", run.model)).put("runRevision", run.revision).put("checkpointVersion", run.version)
                .put("compatibleWithCurrentModel", compatible)
                .put("modelPreparation", preparation ?: JSONObject.NULL)
                .put("platform", platform()).put("audioSha256", clip.sha).put("audioBytes", clip.bytes).put("importSeconds", clip.importSeconds)
                .put("duration", clip.duration).put("completedSeconds", run.completedSeconds).put("complete", run.done)
                .put("processingSeconds", run.processingSeconds).put("attempts", JSONArray(attempts))
                .put("language", languages.singleOrNull().orEmpty()).put("num_segments", lines.size).put("speakers", JSONArray())
                .put("windows", JSONArray(windows.map { w ->
                    w.put("segmentIds", JSONArray(w.getJSONArray("segments").list { row -> row.getInt("id") }))
                    w.remove("segments"); w.remove("deferred"); w
                }))
            val includeWords = first?.optBoolean("includeWordTimingsInExport", true) != false
            if (includeText) report.put("segments", JSONArray(lines.map { if (includeWords) it.json() else it.copy(words = emptyList()).json() }))
            requireNotNull(contentResolver.openOutputStream(uri, "wt")).use { it.write(report.toString(2).encodeToByteArray()) }
            notice(NoticeKind.Success, R.string.measurements_saved)
        }
    }

    fun platform() = JSONObject().put("manufacturer", Build.MANUFACTURER).put("model", Build.MODEL)
        .put("device", Build.DEVICE).put("api", Build.VERSION.SDK_INT).put("os", Build.VERSION.RELEASE)
        .put("abi", Build.SUPPORTED_ABIS.first()).put("emulator", Build.FINGERPRINT.contains("generic") || Build.HARDWARE.contains("ranchu"))
        .put("version", packageManager.getPackageInfo(packageName, 0).versionName)
        .put("debuggable", (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0)
}

internal abstract class LocalService(private val channel: String, private val notificationID: Int) : Service() {
    protected val app get() = application as PhaseApp
    protected var token: String? = null
    protected var timedOut = false
    /** Where this service's work is claimed. */
    protected abstract fun owns(id: String): Boolean
    protected abstract fun release(id: String)
    override fun onBind(intent: Intent?): IBinder? = null

    protected fun validStart(intent: Intent?): String? {
        if (token != null) return null
        val id = intent?.getStringExtra(EXTRA_TOKEN)
        return id?.takeIf(::owns)
    }
    protected fun note(title: String, body: String, fraction: Float? = null, active: Boolean = true,
                       runningSince: Long? = null, actions: List<Pair<String, String>> = emptyList()): Notification {
        val home = PendingIntent.getActivity(this, notificationID, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, channel).setSmallIcon(R.drawable.ic_amico_mark).setContentTitle(title).setContentText(body)
            .setContentIntent(home).setOngoing(active).setOnlyAlertOnce(true).setVisibility(Notification.VISIBILITY_PRIVATE)
            .apply {
                if (fraction != null) setProgress(100, (100 * fraction).toInt().coerceIn(0, 100), false)
                if (runningSince != null) {
                    // Android draws the timer. The extra asks for a Live Update on 16 and later; elsewhere it is ignored.
                    // Never add custom RemoteViews here: they make the notification ineligible.
                    setWhen(runningSince).setShowWhen(true).setUsesChronometer(true)
                    addExtras(Bundle().apply { putBoolean("android.requestPromotedOngoing", true) })
                }
                actions.forEachIndexed { index, (label, action) ->
                    val request = Intent(this@LocalService, javaClassForService()).setAction(action).putExtra(EXTRA_TOKEN, token)
                        .setData(android.net.Uri.parse("amicoscript://operation/${token}/$action"))
                    val pending = PendingIntent.getService(this@LocalService, notificationID * 10 + index, request, PendingIntent.FLAG_IMMUTABLE)
                    addAction(Notification.Action.Builder(null, label, pending).build())
                }
            }.build()
    }
    private fun javaClassForService() = javaClass
    protected fun promote(note: Notification, type: Int) = startForeground(notificationID, note, type)
    protected fun show(note: Notification) {
        if (!timedOut && app.controls(channel)) runCatching { app.notifications.notify(notificationID, note) }
    }
    protected fun matches(intent: Intent?) = token != null && token == intent?.getStringExtra(EXTRA_TOKEN)
    protected fun finish(id: String) {
        if (!timedOut) {
            app.onHidden -= this
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        release(id)
    }
    protected fun detachOnTimeout() {
        timedOut = true
        app.onHidden -= this
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }
}

internal fun timeLabel(seconds: Double): String {
    val s = seconds.toLong().coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
}
internal fun elapsed(start: Long) = (SystemClock.elapsedRealtime() - start) / 1000.0
