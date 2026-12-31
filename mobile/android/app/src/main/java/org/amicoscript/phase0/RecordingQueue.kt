package org.amicoscript.phase0

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Entries come from the recording save path, or from a request to transcribe made before there was a model. IDs and model IDs never leave the device. */
internal class RecordingQueue(saved: Set<String>, private val persist: (Set<String>) -> Boolean) {
    private val entries = MutableStateFlow(saved.mapNotNull { entry ->
        val clip = entry.substringBefore('/')
        val model = entry.substringAfter('/', "")
        if (clip.isBlank() || model.isBlank()) null else clip to model
    }.toMap())
    val pending = entries.asStateFlow()

    @Synchronized fun add(clip: String, model: String) = replace(pending.value + (clip to model))
    @Synchronized fun drop(clip: String) = replace(pending.value - clip)

    /** Everything that waits, and [clip] if there is one, now waits for the model just chosen. */
    @Synchronized fun choose(model: String, clip: String? = null) = replace((pending.value.keys + listOfNotNull(clip)).associateWith { model })

    fun next(exists: (String) -> Boolean, hasRun: (String) -> Boolean, ready: (String) -> Boolean,
             attempted: Set<String>, snapshot: Map<String, String> = pending.value): Pair<String, String>? {
        val kept = snapshot.entries.filter { (clip, _) ->
            (exists(clip) && !hasRun(clip)).also { if (!it) drop(clip) }
        }
        return kept.firstOrNull { (clip, model) -> clip !in attempted && ready(model) }?.toPair()
    }

    private fun replace(next: Map<String, String>): Boolean {
        if (next == pending.value) return true
        if (!persist(next.map { (clip, model) -> "$clip/$model" }.toSet())) return false
        entries.value = next
        return true
    }
}

internal fun PhaseApp.recordingQueue(): RecordingQueue {
    val prefs = getSharedPreferences("recordings-waiting-for-model", Context.MODE_PRIVATE)
    return RecordingQueue(prefs.getStringSet("clips", null).orEmpty()) { prefs.edit().putStringSet("clips", it).commit() }
}

/** Write the request before the clip receipt can be published. Never discover recordings by scanning the library. */
internal fun PhaseApp.saveRecording(draft: String): Clip {
    val downloading = (preparation.state.value as? Preparation.Working)?.takeIf { it.online && !it.canceling && transcribes(it.key) }
    if (downloading != null) runCatching {
        if (models.items.none { !it.speakers && models.ready(it) } && clips.get(draft) == null) {
            check(queuedRecordings.add(draft, downloading.key))
        }
    }.onFailure { notice(NoticeKind.Error, R.string.save_draft_failed) } // Do not lose the recording if the queue cannot be written.
    return try { drafts.save(draft) }
    catch (e: Exception) {
        if (clips.get(draft) == null) queuedRecordings.drop(draft)
        throw e
    }
}

/** No FGS exemption is assumed. The foreground session starts pending work when the app is visible and the slot is idle. */
internal fun PhaseApp.watchQueuedRecordings() = main.launch {
    val attempted = mutableSetOf<String>()
    combine(visibility, operation, transcription, revision) { visible, short, long, _ -> visible to (short ?: long) }.collect { (visible, busy) ->
        if (!visible) { attempted.clear(); return@collect }
        if (busy != null) return@collect
        val snapshot = queuedRecordings.pending.value
        if (snapshot.isEmpty()) return@collect
        val next = withContext(Dispatchers.IO) { runCatching {
            queuedRecordings.next({ clips.get(it) != null }, { journal.runsFor(it).isNotEmpty() },
                { key -> models.items.firstOrNull { it.id == key }?.let(models::ready) == true }, attempted, snapshot)
        }.getOrNull() }
        if (!this@watchQueuedRecordings.visible || operation.value != null || transcription.value != null || next == null) return@collect
        val (clip, model) = next
        attempted += clip // A failed FGS start should not loop on the release signal. Try again on the next visit.
        val id = claimTranscription(clip, model, null) ?: return@collect
        if (!serviceStart(TranscribeService::class.java, id, AppError.TranscriptionStart) {
            putExtra("clip", clip); putExtra("model", model); putExtra("queuedRecording", true)
        }) releaseTranscription(id)
    }
}
