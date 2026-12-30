package org.amicoscript.phase0

import android.content.ContentResolver
import android.content.res.Resources
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteFullException
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import androidx.annotation.StringRes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.FilterOutputStream

/** Owns provider access and cancellation; the engine knows nothing about Android document URIs. */
internal const val BACKUP_MIME = "application/zip"
internal const val BACKUP_SAVE = "backup-save"
internal const val BACKUP_RESTORE = "backup-restore"
internal fun Operation?.isBackup() = this?.kind == BACKUP_SAVE || this?.kind == BACKUP_RESTORE

internal fun BackupResult.details(resources: Resources): String {
    if (added == 0 && skipped == 0) return resources.getString(R.string.backup_restored_empty)
    val addedText = if (added == 0) resources.getString(R.string.backup_added_none)
        else resources.getQuantityString(R.plurals.backup_added, added, added)
    if (skipped == 0) return addedText
    val skippedText = resources.getQuantityString(R.plurals.backup_skipped, skipped, skipped)
    return resources.getString(R.string.backup_counts, addedText, skippedText)
}

internal class BackupOperations(private val app: PhaseApp, private val engine: () -> LibraryBackup) {
    private var current: Pair<String, BackupWork>? = null
    private val lastRestore = MutableStateFlow<BackupResult?>(null)
    private val currentProgress = MutableStateFlow<BackupProgress?>(null)
    val result = lastRestore.asStateFlow()
    val progress = currentProgress.asStateFlow()
    fun clearResult() { lastRestore.value = null }

    /** Pass only a fresh document from CreateDocument, never an existing user file. */
    fun save(uri: Uri): Boolean = start(BACKUP_SAVE, R.string.backup_saving, R.string.backup_save_failed) { work ->
        val resolver = app.contentResolver
        require(DocumentsContract.isDocumentUri(app, uri))
        var saved = false
        val result = try {
            val fd = requireNotNull(resolver.openFileDescriptor(uri, "wt"))
            ParcelFileDescriptor.AutoCloseOutputStream(fd).use { output ->
                // A local document exposes free space; a pipe or remote provider need not expose its quota.
                val file = fd.fileDescriptor
                val regular = runCatching { OsConstants.S_ISREG(Os.fstat(file).st_mode) }.getOrDefault(false)
                fun reserve(bytes: Int) {
                    val available = if (regular) runCatching { Os.fstatvfs(file).let { it.f_bavail * it.f_frsize } }.getOrNull() else null
                    if (available != null && available - DISK_RESERVE < bytes) throw BackupNoSpace()
                }
                reserve(0)
                engine().save(object : FilterOutputStream(output) {
                    override fun write(b: ByteArray, off: Int, len: Int) { reserve(len); out.write(b, off, len) }
                }, work)
            }.also { saved = true }
        } finally {
            if (!saved) removePartial(resolver, uri)
        }
        if (result.excluded == 0) app.notice(NoticeKind.Success, R.string.backup_saved)
        else app.notice(NoticeKind.Info, app.resources.getQuantityString(R.plurals.backup_save_partial, result.excluded, result.excluded))
    }.also { started ->
        if (!started && DocumentsContract.isDocumentUri(app, uri)) app.io.launch { removePartial(app.contentResolver, uri) }
    }

    fun restore(uri: Uri): Boolean = start(BACKUP_RESTORE, R.string.backup_reading, R.string.backup_restore_failed) { work ->
        require(uri.scheme == ContentResolver.SCHEME_CONTENT)
        val resolver = app.contentResolver
        val size = runCatching { resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst() && !it.isNull(0)) it.getLong(0).takeIf { bytes -> bytes >= 0 } else null
        } }.getOrNull()
        val restored = engine().restore({ requireNotNull(resolver.openInputStream(uri)) }, size, work)
        lastRestore.value = restored
        app.notice(NoticeKind.Success, restored.details(app.resources), summarizedOn = SettingsPage.Backup)
    }

    @Synchronized fun cancel(): Boolean {
        val (id, work) = current ?: return false
        if (!work.cancel()) return false
        app.update(id, app.getString(R.string.backup_canceling), pausing = true)
        return true
    }

    @Synchronized private fun start(kind: String, @StringRes label: Int, @StringRes error: Int, action: (BackupWork) -> Unit): Boolean {
        val id = app.claim(kind, app.getString(label)) ?: run {
            app.notice(NoticeKind.Info, R.string.backup_busy)
            return false
        }
        if (kind == BACKUP_RESTORE) lastRestore.value = null
        currentProgress.value = null
        val work = BackupWork { progress ->
            currentProgress.value = progress
            val message = when (progress.step) {
                BackupStep.Saving -> R.string.backup_saving
                BackupStep.Reading -> R.string.backup_reading
                BackupStep.Restoring -> R.string.backup_restoring
                BackupStep.Finishing -> R.string.backup_finishing
            }
            app.update(id, app.getString(message), progress.fraction, pausing = progress.step == BackupStep.Finishing)
        }
        current = id to work
        app.io.launch {
            try { action(work) }
            catch (_: BackupCanceled) { app.notice(NoticeKind.Info, R.string.backup_canceled) }
            catch (_: NewerBackup) { app.notice(NoticeKind.Error, R.string.backup_newer) }
            catch (e: Exception) {
                val message = when {
                    generateSequence<Throwable>(e) { it.cause }.any { it is BackupNoSpace || it is SQLiteFullException || it is ErrnoException && it.errno == OsConstants.ENOSPC } -> R.string.backup_no_space
                    kind == BACKUP_RESTORE && (e is InvalidBackup || e is SQLiteConstraintException) -> R.string.backup_invalid
                    else -> error
                }
                // Do not log paths, URIs or exceptions containing library data or document names.
                app.notice(NoticeKind.Error, message)
            } finally { synchronized(this@BackupOperations) { current = null; app.release(id); currentProgress.value = null } }
        }
        return true
    }

    private fun removePartial(resolver: ContentResolver, uri: Uri) {
        if (runCatching { DocumentsContract.deleteDocument(resolver, uri) }.getOrDefault(false)) return
        // Not all providers support deleting. Try to leave an unmistakably invalid (empty) file instead.
        runCatching { resolver.openOutputStream(uri, "wt")?.close() }
    }
}
