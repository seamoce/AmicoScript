package org.amicoscript.phase0

/** The one transcription that runs, apart from the short work of [Operation]. Telling the voices apart is its last part. */
internal data class Transcription(val id: String, val clip: String, val model: String, /** Null until the new version exists. */ val run: String? = null,
                                  /** Null while the model loads. */ val fraction: Float? = null, val pausing: Boolean = false, val separating: Boolean = false)

/** Work that loads a model of its own, restarts the app or holds the whole library. It never runs together with a transcription. */
private val worksAlone = setOf("model", "reader-generate", "reader-install", "app-update", BACKUP_SAVE, BACKUP_RESTORE)
internal fun sharesWithTranscription(kind: String) = kind !in worksAlone

/** Taking these away would stop the work halfway, or leave the line waiting for nothing. A paused line can wait for its model to come back. */
internal fun modelsInUse(current: Transcription?, queue: QueueState): Set<String> =
    setOfNotNull(current?.model, SPEAKER_MODEL.takeIf { current?.separating == true }) +
        queue.waiting.filter { !queue.paused && it.kind != Waiting.Kind.First }.map(Waiting::model)

/** The person is looking at this transcription, not at another recording or at another version of the same one. */
internal fun Transcription.shownBy(selection: Selection) =
    selection.review == null && selection.clip == clip && (selection.run == null || selection.run == run)

/** Whoever is waiting on the recording follows its new version. Nobody else is moved. */
internal fun Selection.following(clip: String, run: String) =
    if (review == null && this.clip == clip && this.run == null) copy(run = run) else this

/** From the library, the recording being transcribed opens on the version being written, even if its row is not up to date. */
internal fun Selection.onTranscription(current: Transcription?) = if (clip != null && clip == current?.clip) copy(run = current.run) else this

/** The user stopped only the last step: the transcript is complete. */
internal const val VOICES_CANCELED = "voices_canceled"
/** A pause, or a stop by Android, stops the whole line. Deleting a recording or leaving its voices out concerns only that one. */
internal fun stopsQueue(reason: String?) = reason != null && reason != RECORDING_DELETED && reason != VOICES_CANCELED

/** What a screen needs to show the work, from anywhere in the app. To act on it: [PhaseApp.pauseTranscription],
 *  [resumeTranscriptions] and [RecordingQueue.drop]. */
internal data class TranscriptionStatus(val current: Current?, /** In order of request. */ val waiting: List<Waiting>,
                                        /** Nothing starts until the user resumes. The paused recording is the first of [waiting], unless it was taken out. */ val paused: Boolean) {
    enum class Phase { Preparing, Writing, Separating, Pausing }
    data class Current(val clip: String, val run: String?, val fraction: Float?, val phase: Phase)

    /** 0 is the next one. Null when it is not in line. */
    fun place(clip: String): Int? = waiting.indexOfFirst { it.clip == clip }.takeIf { it >= 0 }
}

internal fun transcriptionStatus(current: Transcription?, queue: QueueState) = TranscriptionStatus(current?.let {
    TranscriptionStatus.Current(it.clip, it.run, it.fraction, when {
        it.pausing -> TranscriptionStatus.Phase.Pausing
        it.separating -> TranscriptionStatus.Phase.Separating
        it.fraction == null -> TranscriptionStatus.Phase.Preparing
        else -> TranscriptionStatus.Phase.Writing
    })
}, queue.waiting.filterNot { current?.pausing == true && it.clip == current.clip }, queue.paused)
