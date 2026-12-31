package org.amicoscript.phase0

/** The one transcription that runs, apart from the short work of [Operation]. Telling the voices apart is its last part. */
internal data class Transcription(val id: String, val clip: String, val model: String, /** Null until the new version exists. */ val run: String? = null,
                                  /** Null while the model loads. */ val fraction: Float? = null, val pausing: Boolean = false, val separating: Boolean = false)

/** Work that loads a model of its own, restarts the app or holds the whole library. It never runs together with a transcription. */
private val worksAlone = setOf("model", "reader-generate", "reader-install", "app-update", BACKUP_SAVE, BACKUP_RESTORE)
internal fun sharesWithTranscription(kind: String) = kind !in worksAlone

/** Taking these away would stop the work halfway, or leave the line waiting for nothing. */
internal fun modelsInUse(current: Transcription?, queue: QueueState): Set<String> =
    setOfNotNull(current?.model, SPEAKER_MODEL.takeIf { current?.separating == true }) +
        queue.waiting.filter { it.kind != Waiting.Kind.First }.map(Waiting::model)

/** The person is looking at this transcription, not at another recording or at another version of the same one. */
internal fun Transcription.shownBy(selection: Selection) =
    selection.review == null && selection.clip == clip && (selection.run == null || selection.run == run)

/** Whoever is waiting on the recording follows its new version. Nobody else is moved. */
internal fun Selection.following(clip: String, run: String) =
    if (review == null && this.clip == clip && this.run == null) copy(run = run) else this

/** From the sheet that saves a recording to what comes after it. */
internal fun Selection.leavingReview(clip: String) = if (review != null && this.clip == clip) Selection(clip) else this

/** From the library, the recording being transcribed opens on the version being written, even if its row is not up to date. */
internal fun Selection.onTranscription(current: Transcription?) = if (clip != null && clip == current?.clip) copy(run = current.run) else this

/** The user stopped only the last step: the transcript is complete. */
internal const val VOICES_CANCELED = "voices_canceled"
/** A pause, or a stop by Android, stops the whole line. Deleting a recording or leaving its voices out concerns only that one. */
internal fun stopsQueue(reason: String?) = reason != null && reason != RECORDING_DELETED && reason != VOICES_CANCELED

/** What a screen needs to show the work, from anywhere in the app. To act on it: [PhaseApp.pauseTranscription],
 *  [resumeTranscriptions] and [RecordingQueue.drop]. */
internal data class TranscriptionStatus(/** At work, or stopped by the pause. */ val current: Current? = null, /** In order of request. */ val waiting: List<Waiting> = emptyList(),
                                        /** Nothing starts until the user resumes. */ val paused: Boolean = false) {
    enum class Phase { Preparing, Writing, Separating, Pausing, Paused }
    data class Current(val clip: String, val run: String?, /** What is saved, once known. */ val fraction: Float?, val phase: Phase) {
        /** While the model loads or the voices are told apart, a number would say nothing. */
        val percent get() = fraction.takeIf { phase != Phase.Preparing && phase != Phase.Separating }
    }

    val size get() = waiting.size + if (current == null) 0 else 1

    /** 0 is the next one. Null when it is not in line. */
    fun place(clip: String): Int? = if (clip == current?.clip) null else waiting.indexOfFirst { it.clip == clip }.takeIf { it >= 0 }

    /** The version that was stopped opens with its Resume button, even if a newer one exists. */
    fun opening(selection: Selection) =
        if (current?.phase == Phase.Paused && current.run != null && selection.clip == current.clip && selection.line == null) selection.copy(run = current.run) else selection
}

/** Whatever still waits for a model to arrive is not in line yet: [ready] has the models that can start. Nor is a recording still being saved, or
 *  just deleted: [known] has those of the library. [saved] is the version at work, as written so far. */
internal fun transcriptionStatus(current: Transcription?, queue: QueueState, ready: Set<String>, known: Set<String>, saved: Run? = null): TranscriptionStatus {
    fun written(run: String?) = saved?.takeIf { it.id == run }?.let { (it.completedSeconds / it.duration).toFloat().coerceIn(0f, 1f) }
    val now = current?.let {
        TranscriptionStatus.Current(it.clip, it.run, it.fraction ?: written(it.run), when {
            it.pausing -> TranscriptionStatus.Phase.Pausing
            it.separating -> TranscriptionStatus.Phase.Separating
            it.fraction == null -> TranscriptionStatus.Phase.Preparing
            else -> TranscriptionStatus.Phase.Writing
        })
    } ?: queue.unfinished?.let { TranscriptionStatus.Current(it.clip, it.run, written(it.run), TranscriptionStatus.Phase.Paused) }
    // What has just begun, or is stopping, is still on disk for a moment.
    val waiting = queue.waiting.filterNot { it.clip == now?.clip && it.run == now.run || it.clip !in known || it.kind == Waiting.Kind.First && it.model !in ready }
    return TranscriptionStatus(now, waiting, queue.paused && (current == null || current.pausing))
}
