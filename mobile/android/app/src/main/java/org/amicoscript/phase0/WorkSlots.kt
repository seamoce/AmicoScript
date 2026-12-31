package org.amicoscript.phase0

import kotlinx.coroutines.flow.MutableStateFlow
import java.util.UUID

/** Work that loads a model of its own, restarts the app or holds the whole library. It never runs together with a transcription. */
private val aloneFromTranscription = setOf("model", READER_SUMMARY, READER_TITLE, READER_INSTALL, "app-update", BACKUP_SAVE, BACKUP_RESTORE)
internal fun sharesWithTranscription(kind: String) = kind !in aloneFromTranscription

/** Work that restarts the app, or reads or replaces the whole library. An import would be lost halfway, or left out. */
private val aloneFromImport = setOf("app-update", BACKUP_SAVE, BACKUP_RESTORE)
internal fun sharesWithImport(kind: String) = kind !in aloneFromImport

/**
 * Three things can go on at once: one short work, one transcription and one import. Every claim is taken under the same lock, so of
 * two that exclude each other only one can win. Whoever claims must release, with the id it was given.
 */
internal class WorkSlots {
    val operation = MutableStateFlow<Operation?>(null)
    val transcription = MutableStateFlow<Transcription?>(null)
    private class Import(val id: String, val cancel: () -> Unit)
    private var importing: Import? = null
    private val lock = Any()
    /** The service is between two recordings, while a new model is tested. */
    @Volatile private var betweenRecordings = false
    val canTranscribe get() = transcription.value == null && !betweenRecordings && operation.value?.let { !sharesWithTranscription(it.kind) } != true

    fun claim(kind: String, label: String): String? = synchronized(lock) {
        if ((transcription.value != null || betweenRecordings && kind != "model") && !sharesWithTranscription(kind)) return null
        if (importing != null && !sharesWithImport(kind)) return null
        val id = UUID.randomUUID().toString()
        if (operation.compareAndSet(null, Operation(id, kind, label))) id else null
    }

    fun claimTranscription(request: Waiting): String? = synchronized(lock) { if (canTranscribe) begin(request) else null }
    /** From one recording to the next, with no moment in which something else could begin. */
    fun passTranscription(id: String, next: Waiting): String? = synchronized(lock) {
        if (transcription.value?.id == id) begin(next)
        else if (betweenRecordings) { betweenRecordings = false; if (canTranscribe) begin(next) else null }
        else null
    }
    fun pauseBetween(id: String) = synchronized(lock) {
        if (transcription.value?.id == id) { betweenRecordings = true; transcription.value = null }
    }
    private fun begin(request: Waiting) = UUID.randomUUID().toString().also {
        transcription.value = Transcription(it, request.clip, request.model, request.run)
    }
    fun releaseTranscription(id: String) = synchronized(lock) {
        betweenRecordings = false
        if (transcription.value?.id == id) transcription.value = null
    }

    /** One at a time. An open microphone can only be joined the other way round: the recorder would hide that something else began. */
    fun claimImport(cancel: () -> Unit): String? = synchronized(lock) {
        val work = operation.value?.kind
        if (importing != null || work == "mic" || work != null && !sharesWithImport(work)) return null
        UUID.randomUUID().toString().also { importing = Import(it, cancel) }
    }
    /** False once the import has given its slot back, because by then the recording is in the library. */
    fun cancelImport(): Boolean = synchronized(lock) { importing?.cancel?.invoke() != null }
    fun releaseImport(id: String) = synchronized(lock) { if (importing?.id == id) importing = null }
}
