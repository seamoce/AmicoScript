package org.amicoscript.phase0

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/** One recording in line. [run] is the version to resume, or the one whose voices to tell apart. */
internal data class Waiting(val clip: String, val model: String, val kind: Kind = Kind.First, val run: String? = null, val language: String? = null) {
    /** The names are saved on the phone, so they never change. */
    enum class Kind {
        /** Written as soon as there is a model, unless it got a transcript in the meantime. */
        First,
        New, Resume, Voices
    }

    fun encode() = listOf(clip, model, kind.name, run.orEmpty(), language.orEmpty()).joinToString("/")

    companion object {
        /** Up to 0.30 an entry was only `clip/model`. */
        fun decode(text: String): Waiting? {
            val parts = text.split('/')
            fun part(index: Int) = parts.getOrNull(index)?.ifBlank { null }
            val kind = part(2)?.let { name -> Kind.entries.firstOrNull { it.name == name } ?: return null } ?: Kind.First
            if (kind in listOf(Kind.Resume, Kind.Voices) && part(3) == null) return null
            return Waiting(part(0) ?: return null, part(1) ?: return null, kind, part(3), part(4))
        }
    }
}

/** [waiting] is in order of request. When [paused], nothing starts until the user resumes. [pausedClip] is the recording that was stopped, the first
 *  in line. Null once it is taken out. */
internal data class QueueState(val waiting: List<Waiting> = emptyList(), val paused: Boolean = false, val pausedClip: String? = null) {
    val unfinished get() = waiting.firstOrNull()?.takeIf { paused && it.clip == pausedClip }

    fun encode() = waiting.joinToString("\n") { it.encode() }

    /** Asking for the paused recording resumes it. Anything else asked for in the meantime goes in line. */
    fun startsNow(clip: String, running: Boolean) = !running && (!paused || unfinished?.clip == clip)

    /** A pause with nothing left to hold is over. */
    fun settled() = (paused && waiting.isNotEmpty()).let { copy(paused = it, pausedClip = pausedClip.takeIf { clip -> it && waiting.first().clip == clip }) }

    companion object {
        /** [old] is the set written up to 0.30, which had no order. */
        fun decode(saved: String?, old: Set<String>, paused: Boolean, pausedClip: String? = null): QueueState {
            val waiting = (saved.orEmpty().split('\n') + old).mapNotNull(Waiting::decode).distinctBy(Waiting::clip)
            return QueueState(waiting, paused, pausedClip).settled()
        }
    }
}

/** What waits to be transcribed, one entry for each recording. IDs and model IDs never leave the device. */
internal class RecordingQueue(saved: QueueState, private val persist: (QueueState) -> Boolean) {
    private val current = MutableStateFlow(saved)
    val state = current.asStateFlow()
    /** Could not even start. Skipped until the next visit, so that one failure neither blocks the others nor loops. */
    val tried: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** At the end of the line. A recording already in line keeps its place, with the latest request. */
    @Synchronized fun add(request: Waiting): Boolean = change {
        tried -= request.clip
        val held = it.waiting.firstOrNull { entry -> entry.clip == request.clip }
        it.copy(waiting = when {
            held == null -> it.waiting + request
            request.kind == Waiting.Kind.Voices -> it.waiting // Its transcription also tells the voices apart.
            else -> it.waiting.map { entry -> if (entry == held) request else entry }
        })
    }

    @Synchronized fun drop(clip: String): Boolean = change { it.copy(waiting = it.waiting.filterNot { entry -> entry.clip == clip }) }

    /** The run now exists, and owns recovery. Telling voices apart leaves a transcription still in line. */
    @Synchronized fun started(request: Waiting): Boolean = change {
        tried -= request.clip
        it.copy(waiting = it.waiting.filterNot { entry ->
            entry.clip == request.clip && (request.kind != Waiting.Kind.Voices || entry.kind == Waiting.Kind.Voices)
        })
    }

    /** Stops the line with [unfinished] in front. It counts even if it cannot be written to disk. */
    @Synchronized fun pause(unfinished: Waiting?) {
        val next = current.value.let {
            QueueState(listOfNotNull(unfinished) + it.waiting.filterNot { entry -> entry.clip == unfinished?.clip }, paused = true, pausedClip = unfinished?.clip)
        }
        if (!change { next }) current.value = next
    }

    @Synchronized fun resume(): Boolean {
        tried.clear()
        return change { it.copy(paused = false) }
    }

    /** What waited for a model, and [clip] if there is one, now waits for the one just chosen. A choice made for a transcription stays. */
    @Synchronized fun choose(model: String, clip: String? = null): Boolean = change {
        val waiting = it.waiting.map { entry -> if (entry.kind == Waiting.Kind.First) entry.copy(model = model) else entry }
        it.copy(waiting = if (clip == null || waiting.any { entry -> entry.clip == clip }) waiting else waiting + Waiting(clip, model))
    }

    /** The first that can start. [useful] is false when there is nothing left to do for it, and null when that cannot be told now. */
    fun next(useful: (Waiting) -> Boolean?, ready: (String) -> Boolean): Waiting? {
        val line = current.value.takeUnless(QueueState::paused) ?: return null
        val kept = line.waiting.filter { entry ->
            val needed = useful(entry)
            if (needed == false) forget(entry)
            needed == true
        }
        return kept.firstOrNull { it.clip !in tried && ready(it.model) }
    }

    @Synchronized fun forget(entry: Waiting) { change { it.copy(waiting = it.waiting - entry) } }

    private fun change(edit: (QueueState) -> QueueState): Boolean {
        val next = edit(current.value).settled()
        if (next == current.value) return true
        if (!persist(next)) return false
        current.value = next
        return true
    }
}

/** Null while the recording is still being saved: it is in line before it exists. The draft goes away only after that, so it is read first. */
internal fun recordingExists(draft: () -> Boolean, clip: () -> Boolean): Boolean? {
    val saving = draft()
    return if (clip()) true else if (saving) null else false
}

/** A resumed run needs the same model setup that began it. */
internal fun Waiting.useful(clipExists: Boolean?, runs: List<Run>, revision: String?): Boolean? = if (clipExists != true) clipExists else when (kind) {
    Waiting.Kind.First -> runs.isEmpty()
    Waiting.Kind.New -> true
    Waiting.Kind.Resume -> runs.any { it.id == run && !it.done && it.revision == revision && it.version == CHECKPOINT_VERSION }
    Waiting.Kind.Voices -> runs.any { it.id == run && it.done }
}

internal fun PhaseApp.recordingQueue(): RecordingQueue {
    val prefs = getSharedPreferences("recordings-waiting-for-model", Context.MODE_PRIVATE)
    val saved = QueueState.decode(prefs.getString("queue", null), prefs.getStringSet("clips", null).orEmpty(), prefs.getBoolean("paused", false),
        prefs.getString("pausedClip", null))
    return RecordingQueue(saved) { prefs.edit().putString("queue", it.encode()).putBoolean("paused", it.paused).putString("pausedClip", it.pausedClip).remove("clips").commit() }
}

/** Write the request before the clip receipt can be published. Never discover recordings by scanning the library. */
internal fun PhaseApp.saveRecording(draft: String): Clip {
    val downloading = (preparation.state.value as? Preparation.Working)?.takeIf { it.online && !it.canceling && transcribes(it.key) }
    if (downloading != null) runCatching {
        if (models.items.none { !it.speakers && models.ready(it) } && clips.get(draft) == null) {
            check(queuedRecordings.add(Waiting(draft, downloading.key)))
        }
    }.onFailure { notice(NoticeKind.Error, R.string.save_draft_failed) } // Do not lose the recording if the queue cannot be written.
    return try { drafts.save(draft) }
    catch (e: Exception) {
        if (clips.get(draft) == null) queuedRecordings.drop(draft)
        throw e
    }
}

/** Goes on from where the user paused, and then with the rest of the line. Nobody is moved. */
internal fun PhaseApp.resumeTranscriptions() {
    if (transcription.value != null) return
    val first = queuedRecordings.state.value.unfinished
    val id = first?.let(::claimTranscription)
    if (id == null || startTranscribing(id, first)) queuedRecordings.resume()
}

/** Starts now, or goes in line behind the transcription that runs. True if it went in line. [show] brings the person to it. */
internal fun PhaseApp.transcribe(request: Waiting, show: Boolean = true): Boolean {
    val id = if (visible && queuedRecordings.state.value.startsNow(request.clip, running = !canTranscribe)) claimTranscription(request) else null
    if (id == null) return queuedRecordings.add(request).also { if (!it) notice(NoticeKind.Error, R.string.service_start_failed) }
    notices.value = null
    if (show) selection.value = Selection(request.clip, request.run)
    if (startTranscribing(id, request)) queuedRecordings.resume()
    return false
}

internal const val TRANSCRIBE_NOW = "transcribeNow"
internal enum class RightAway { /** As without the choice. */ Leave, /** It already has its turn. */ Show, Start }

/** Any version, even unfinished, is left to the person. */
internal fun rightAway(chosen: Boolean, modelReady: Boolean, hasTurn: Boolean, versions: Int) = when {
    !chosen -> RightAway.Leave
    hasTurn -> RightAway.Show
    !modelReady || versions > 0 -> RightAway.Leave
    else -> RightAway.Start
}

/** Call it once, right after a recording just saved or an audio just imported is selected. Any trouble leaves it there, already safe. */
internal suspend fun PhaseApp.transcribeNow(clip: Clip) {
    try {
        if (!preferences.getBoolean(TRANSCRIBE_NOW, false)) return
        val wanted = preferences.getString("model", null)
        val model = withContext(Dispatchers.IO) { models.items.firstOrNull { !it.speakers && it.id == wanted }?.takeIf(models::ready) }
        val versions = withContext(Dispatchers.IO) { journal.runsFor(clip.id).size }
        withContext(Dispatchers.Main.immediate) {
            val hasTurn = transcription.value?.clip == clip.id || queuedRecordings.state.value.waiting.any { it.clip == clip.id && it.kind != Waiting.Kind.First }
            val action = rightAway(chosen = true, model != null, hasTurn, versions)
            if (action == RightAway.Leave) return@withContext
            // Whoever went elsewhere in the meantime stays there.
            selection.update { it.leavingReview(clip.id) }
            if (action == RightAway.Start && model != null) transcribe(Waiting(clip.id, model.id, Waiting.Kind.New), show = false)
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) { }
}

private fun PhaseApp.startTranscribing(id: String, request: Waiting): Boolean =
    serviceStart(TranscribeService::class.java, id, AppError.TranscriptionStart) { putExtra(EXTRA_REQUEST, request.encode()) }
        .also { if (!it) releaseTranscription(id) }

/** Reads the disk. A recording that cannot be read now stays in line without stopping the others. */
internal fun PhaseApp.nextWaiting(): Waiting? = runCatching {
    fun model(id: String) = models.items.firstOrNull { it.id == id }
    queuedRecordings.next({ entry ->
        val exists = { recordingExists({ drafts.getPending(entry.clip) != null }, { clips.get(entry.clip) != null }) }
        runCatching { entry.useful(exists(), journal.runsFor(entry.clip), model(entry.model)?.revision) }.getOrNull()
    }, { key -> model(key)?.let(models::ready) == true })
}.getOrNull()

/** With no transcription running, only a visible app can start one. While one runs, its service goes on to the next by itself. */
internal fun PhaseApp.watchQueuedRecordings() = main.launch {
    var visiting = false
    combine(visibility, operation, transcription, revision, queuedRecordings.state) { visible, _, _, _, _ -> visible }.collect { visible ->
        // Only on the way in: in the background the service still goes by what it already tried.
        if (visible && !visiting) queuedRecordings.tried.clear()
        visiting = visible
        if (!visible) return@collect
        if (!canTranscribe || queuedRecordings.state.value.waiting.isEmpty()) return@collect
        val next = withContext(Dispatchers.IO) { nextWaiting() } ?: return@collect
        if (!this@watchQueuedRecordings.visible) return@collect
        val id = claimTranscription(next) ?: return@collect
        // A failed FGS start should not loop on the release signal. Try again on the next visit.
        queuedRecordings.tried += next.clip
        startTranscribing(id, next)
    }
}
