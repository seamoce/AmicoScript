package org.amicoscript.phase0

/** The one transcription that runs, apart from the short work of [Operation]. Telling the voices apart is its last part. */
internal data class Transcription(val id: String, val clip: String, val model: String, /** Null until the new version exists. */ val run: String? = null,
                                  /** Null while the model loads. */ val fraction: Float? = null, val pausing: Boolean = false, val separating: Boolean = false)

/** Work that loads a model of its own, restarts the app or holds the whole library. It never runs together with a transcription. */
private val worksAlone = setOf("model", "reader-generate", "reader-install", "app-update", BACKUP_SAVE, BACKUP_RESTORE)
internal fun sharesWithTranscription(kind: String) = kind !in worksAlone

/** Taking these away would stop the work halfway. */
internal fun modelsInUse(current: Transcription?): Set<String> = setOfNotNull(current?.model, SPEAKER_MODEL.takeIf { current?.separating == true })

/** The person is looking at this transcription, not at another recording or at another version of the same one. */
internal fun Transcription.shownBy(selection: Selection) =
    selection.review == null && selection.clip == clip && (selection.run == null || selection.run == run)

/** Whoever is waiting on the recording follows its new version. Nobody else is moved. */
internal fun Selection.following(clip: String, run: String) =
    if (review == null && this.clip == clip && this.run == null) copy(run = run) else this

/** From the library, the recording being transcribed opens on the version being written, even if its row is not up to date. */
internal fun Selection.onTranscription(current: Transcription?) = if (clip != null && clip == current?.clip) copy(run = current.run) else this
