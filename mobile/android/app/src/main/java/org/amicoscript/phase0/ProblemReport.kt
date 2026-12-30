package org.amicoscript.phase0

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Intent
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteFullException
import android.net.Uri
import android.os.Build
import android.system.ErrnoException
import android.system.OsConstants
import androidx.annotation.RequiresApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** What went wrong. The keys are saved and sent, so they never change. */
internal enum class AppError(val key: String) {
    TranscriptionStart("transcription_start_failed"), Transcription("transcription_failed"),
    TranscriptionTimeout("transcription_stopped_by_android"), Speakers("speaker_labels_failed"),
    RecordingStart("recording_start_failed"), Recording("recording_failed"), RecordingInterrupted("recording_interrupted"),
    RecordingSave("recording_save_failed"), RecordingDiscard("recording_discard_failed"), Playback("playback_failed"),
    ModelDownload("model_download_failed"), ModelImport("model_import_failed"), ModelRemove("model_remove_failed"),
    Generation("summary_or_title_failed"), Import("audio_import_failed"), Export("export_failed"),
    Delete("delete_failed"), Rename("rename_failed"), Other("other_failed");

    companion object {
        /** For [PhaseApp.local], which names its work with a short kind. */
        fun ofKind(kind: String) = when (kind) {
            "import" -> Import
            "export" -> Export
            "delete" -> Delete
            "rename" -> Rename
            "save" -> RecordingSave
            "discard" -> RecordingDiscard
            "remove-model", "reader-remove" -> ModelRemove
            else -> Other
        }
    }
}

/** Why, from a fixed list. An exception's own message can hold a path or a file name, so it is never kept. */
internal enum class ErrorCause(val key: String) {
    NoSpace("no_space"), Memory("not_enough_memory"), Storage("storage_or_network"), Database("database"), Integrity("damaged_file"), Offline("offline"),
    ModelTest("model_test"), Permission("permission"), Native("native_library"), State("unexpected_state"),
    Timeout("timeout"), System("system"), Other("other");

    companion object {
        fun of(failure: Throwable): ErrorCause = when (failure) {
            is ModelSpace, is SQLiteFullException -> NoSpace
            is InvalidWeights -> Integrity
            is SQLiteException -> Database
            is IOException -> if ((failure.cause as? ErrnoException)?.errno == OsConstants.ENOSPC) NoSpace else Storage
            is SecurityException -> Permission
            is LinkageError -> Native
            is ReaderGenerationError -> ofMessage(failure.messageId)
            is IllegalStateException, is IllegalArgumentException -> State
            else -> Other
        }

        /** Model setup has already turned its exception into the message on screen. */
        fun ofMessage(message: Int): ErrorCause = when (message) {
            R.string.download_space, R.string.reader_model_space -> NoSpace
            R.string.reader_model_memory -> Memory
            R.string.download_integrity, R.string.reader_model_wrong_file -> Integrity
            R.string.download_offline -> Offline
            R.string.model_probe_failed -> ModelTest
            R.string.native_unavailable -> Native
            R.string.reader_generation_timeout -> Timeout
            else -> Other
        }
    }
}

private const val KEPT_ERRORS = 50
private const val KEPT_MS = 30L * 24 * 60 * 60 * 1000
private val modelId = Regex("[A-Za-z0-9._-]{1,64}")

internal data class LoggedError(val at: Long, val build: Long, val error: AppError, val cause: ErrorCause, val model: String? = null) {
    fun encode() = listOf(at, build, error.key, cause.key, model.orEmpty()).joinToString("\t")

    companion object {
        /** Null for anything outside the fixed vocabulary, so a damaged file cannot add text to a report. */
        fun decode(line: String): LoggedError? {
            val parts = line.split('\t').takeIf { it.size == 5 } ?: return null
            return LoggedError(parts[0].toLongOrNull() ?: return null, parts[1].toLongOrNull() ?: return null,
                AppError.entries.firstOrNull { it.key == parts[2] } ?: return null,
                ErrorCause.entries.firstOrNull { it.key == parts[3] } ?: return null,
                parts[4].takeIf(modelId::matches))
        }
    }
}

/** The last errors, on the phone only. They survive a crash and leave only in a report the person sends. */
internal class ErrorLog(private val file: File, private val now: () -> Long = System::currentTimeMillis) {
    /** Never throws: noting a failure must not cause another one. */
    @Synchronized fun note(entry: LoggedError) {
        runCatching { write((recent() + entry).takeLast(KEPT_ERRORS)) }
    }

    /** Old errors leave the disk at the next launch, even if nothing else goes wrong. */
    @Synchronized fun prune() {
        runCatching { if (file.exists() && recent().size < file.readLines().size) write(recent()) }
    }

    private fun write(entries: List<LoggedError>) {
        if (entries.isEmpty()) { file.delete(); return }
        val next = File(file.path + ".new")
        next.writeText(entries.joinToString("\n") { it.encode() })
        check(next.renameTo(file))
    }

    @Synchronized fun recent(): List<LoggedError> = runCatching {
        if (!file.exists()) emptyList()
        else file.readLines().mapNotNull(LoggedError::decode).filter { now() - it.at < KEPT_MS }
    }.getOrDefault(emptyList())
}

private const val KEPT_FRAMES = 20
private val crashLine = Regex("""(Caused by: )?[\w$.]{1,200}|\tat [\w$.<>/@-]{1,300}\([\w$.: -]{1,120}\)""")

// A release build names its mapping file in every frame: 64 characters that retrace does not need.
private val mapName = Regex("r8-map-id-[0-9a-f]+")

/** The kinds of exception and the lines of code, as a Java stack trace that retrace can read. Messages are left out: they can hold a file name. */
internal fun crashLines(failure: Throwable): List<String> = generateSequence(failure) { it.cause }.take(3).flatMapIndexed { index, one ->
    listOf((if (index > 0) "Caused by: " else "") + one.javaClass.name) + one.stackTrace.take(KEPT_FRAMES).map { "\tat $it".replace(mapName, "SourceFile") }
}.filter(crashLine::matches).toList()

internal data class Crash(val at: Long, val build: Long, val lines: List<String>)

/** Only the last crash, on the phone only. Crashes in native code never get here: Google Play has those. */
internal class CrashLog(private val file: File, private val now: () -> Long = System::currentTimeMillis) {
    /** Runs while the app is dying, so it writes at once and never throws. */
    @Synchronized fun save(failure: Throwable, build: Long) {
        runCatching {
            val next = File(file.path + ".new")
            next.writeText((listOf("${now()}\t$build") + crashLines(failure)).joinToString("\n"))
            check(next.renameTo(file))
        }
    }

    @Synchronized fun last(): Crash? = runCatching {
        if (!file.exists()) return null
        val lines = file.readLines()
        val (at, build) = lines.first().split('\t').map(String::toLong)
        Crash(at, build, lines.drop(1).filter(crashLine::matches)).takeIf { now() - at < KEPT_MS && it.lines.isNotEmpty() }
    }.getOrNull()

    @Synchronized fun prune() { runCatching { if (last() == null) file.delete() } }
}

/** Notes the crash, then lets Android handle it as always, Google Play's own report included. */
internal fun PhaseApp.watchCrashes() {
    val system = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { thread, failure ->
        crashes.save(failure, BuildConfig.VERSION_CODE.toLong())
        system?.uncaughtException(thread, failure)
    }
}

/** A time when Android or a crash closed the app. */
internal data class AppExit(val at: Long, val reason: String)

/** Null for ordinary exits, such as an update or a swipe from recents. */
@RequiresApi(30)
internal fun exitReason(reason: Int): String? = when (reason) {
    ApplicationExitInfo.REASON_CRASH -> "crash"
    ApplicationExitInfo.REASON_CRASH_NATIVE -> "native_crash"
    ApplicationExitInfo.REASON_ANR -> "not_responding"
    ApplicationExitInfo.REASON_LOW_MEMORY -> "low_memory"
    ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "excessive_resource_usage"
    ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "initialization_failure"
    ApplicationExitInfo.REASON_SIGNALED -> "killed_by_signal"
    else -> null
}

/** Android's description and trace are left out: they are free text. */
internal fun PhaseApp.recentExits(): List<AppExit> = if (Build.VERSION.SDK_INT < 30) emptyList() else runCatching {
    getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(packageName, 0, 0)
        // The voices process ends itself after every pass.
        .filterNot { it.processName != packageName && it.reason == ApplicationExitInfo.REASON_SIGNALED }
        .mapNotNull { info -> exitReason(info.reason)?.let { AppExit(info.timestamp, it) } }
        .filter { System.currentTimeMillis() - it.at < KEPT_MS }.sortedBy { it.at }.takeLast(5)
}.getOrDefault(emptyList())

/** Notes a failure without holding up the caller. Only a model from the app's own list is named. */
internal fun PhaseApp.failed(error: AppError, cause: ErrorCause, model: String? = null) {
    val at = System.currentTimeMillis()
    io.launch {
        val known = model?.takeIf { key -> runCatching { pack(key) != null }.getOrDefault(false) }
        errors.note(LoggedError(at, BuildConfig.VERSION_CODE.toLong(), error, cause, known))
    }
}

private val reportTime = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneOffset.UTC)
private fun utc(at: Long) = reportTime.format(Instant.ofEpochMilli(at))

internal data class ReportFacts(val version: String, val phone: String, val android: String, val model: String?,
                                val errors: List<LoggedError>, val exits: List<AppExit>, val crash: Crash? = null)

/** The question comes last, because Gmail opens a draft with the cursor at the end. Everything can be read and deleted before sending. */
internal fun problemBody(prompt: String, note: String, facts: ReportFacts): String = buildString {
    append(note).append("\n\n")
    append("App: ${facts.version}\nPhone: ${facts.phone}\nAndroid: ${facts.android}\nModel: ${facts.model ?: "none"}\n")
    append("\nRecent errors (UTC):\n")
    if (facts.errors.isEmpty()) append("none\n")
    // The newest first, and few enough for any email app.
    facts.errors.takeLast(20).asReversed().forEach {
        append("${utc(it.at)} ${it.error.key}, ${it.cause.key}")
        if (it.model != null) append(", ${it.model}")
        append(", build ${it.build}\n")
    }
    append("\nUnexpected closures (UTC):\n")
    if (facts.exits.isEmpty()) append("none\n")
    facts.exits.asReversed().forEach { append("${utc(it.at)} ${it.reason}\n") }
    if (facts.crash != null) {
        append("\nLast crash (UTC):\n${utc(facts.crash.at)} build ${facts.crash.build}\n")
        facts.crash.lines.forEach { append(it).append('\n') }
    }
    append("\n----------\n").append(prompt).append("\n")
}

private val phoneName get() = "${Build.MANUFACTURER} ${Build.MODEL}"

/** Opens a draft in the person's email app. The app itself sends nothing. */
internal suspend fun PhaseApp.problemEmail(): Intent = withContext(Dispatchers.IO) {
    val facts = ReportFacts("${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", phoneName,
        "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
        preferences.getString("model", null)?.takeIf { it.isNotEmpty() }, errors.recent(), recentExits(), crashes.last())
    val body = problemBody(getString(R.string.problem_prompt), getString(R.string.problem_note), facts)
    Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$SUPPORT_EMAIL?subject=${Uri.encode("AmicoScript Android: problem report")}&body=${Uri.encode(body)}"))
}

/** The same facts for the session report file. */
internal fun PhaseApp.addProblems(report: JSONObject): JSONObject = report.put("phone", phoneName)
    .put("errors", JSONArray(errors.recent().map {
        JSONObject().put("at", Instant.ofEpochMilli(it.at).toString()).put("error", it.error.key).put("cause", it.cause.key)
            .put("model", it.model ?: JSONObject.NULL).put("build", it.build)
    }))
    .put("unexpectedClosures", JSONArray(recentExits().map { JSONObject().put("at", Instant.ofEpochMilli(it.at).toString()).put("reason", it.reason) }))
    .put("lastCrash", crashes.last()?.let {
        JSONObject().put("at", Instant.ofEpochMilli(it.at).toString()).put("build", it.build).put("lines", JSONArray(it.lines))
    } ?: JSONObject.NULL)
