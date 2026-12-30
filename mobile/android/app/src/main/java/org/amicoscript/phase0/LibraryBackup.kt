package org.amicoscript.phase0

import org.json.JSONException
import java.io.File
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.CharacterCodingException
import java.util.UUID
import java.util.zip.ZipException

internal data class BackupResult(val added: Int, val skipped: Int)
internal enum class BackupStep { Saving, Reading, Restoring, Finishing }
internal data class BackupProgress(val step: BackupStep, val fraction: Float? = null)
private const val MAX_ARCHIVE = BACKUP_TOTAL + 1024 * 1024 * 1024
private const val STAGING = ".library-restore"
private const val INTENT = "publish.txt"

/** A short publication phase is not cancelable. Before it, cancellation can never modify the library. */
internal class BackupWork(private val report: (BackupProgress) -> Unit = {}) {
    private enum class State { Running, Canceled, Finishing }
    @Volatile private var state = State.Running
    private var last: BackupProgress? = null

    @Synchronized fun cancel(): Boolean {
        if (state != State.Running) return false
        state = State.Canceled
        return true
    }

    fun active() { if (state == State.Canceled) throw BackupCanceled() }

    fun progress(step: BackupStep, bytes: Long = 0, total: Long? = null) {
        val fraction = total?.takeIf { it > 0 }?.let { ((100L * bytes / it).coerceIn(0, 100)) / 100f }
        val progress = BackupProgress(step, fraction)
        if (progress != last) { last = progress; report(progress) }
    }

    @Synchronized fun finish() {
        active()
        state = State.Finishing
        progress(BackupStep.Finishing)
    }
}

/** File operations injectable so tests can run against real temp files without depending on Android's Os shim. */
internal class BackupDisk(val space: (File) -> Long = File::getUsableSpace, val sync: (File) -> Unit = ::syncDir,
                          val publish: (File, File) -> Unit = { from, to -> from.publish(to) }) {
    fun reserve(dir: File, bytes: Long = 0) {
        if (space(dir) - DISK_RESERVE < bytes) throw BackupNoSpace()
    }

    fun write(file: File, write: (OutputStream) -> Unit) {
        FileOutputStream(file).use { raw ->
            write(object : FilterOutputStream(raw) {
                override fun write(b: ByteArray, off: Int, len: Int) {
                    reserve(requireNotNull(file.parentFile), len.toLong())
                    out.write(b, off, len)
                }
            })
            raw.fd.sync()
        }
    }
}

internal class LibraryBackup(private val clips: Clips, private val journal: Journal, private val draftExists: (String) -> Boolean = { false },
                             private val disk: BackupDisk = BackupDisk()) {
    /** Cheap uncompressed estimate; SQLite/WAL lengths are a proxy, not the size of the JSON or compressed ZIP. */
    fun estimateBytes(): Long = clips.list().sumOf { it.bytes + it.frames * 2 + 1024 } + journal.backupBytes() + 1024

    /** The caller owns provider cleanup and has chosen the destination. No local copy of the output is made. */
    fun save(output: OutputStream, work: BackupWork = BackupWork()) {
        work.active()
        disk.reserve(clips.root)
        val places = journal.organization.snapshot()
        val recordings = clips.list()
        backupCheck(recordings.size <= BACKUP_RECORDINGS && places.folders.size <= BACKUP_RECORDINGS)
        val total = recordings.sumOf { it.bytes + it.frames * 2 + 1024 } + journal.backupBytes() + 1024
        var written = 0L
        work.progress(BackupStep.Saving, 0, total)
        BackupZipWriter(output, work::active) {
            written += it
            work.progress(BackupStep.Saving, written, total)
        }.use { zip ->
            val manifest = BackupManifest(recordings.map(Clip::id), places.folders)
            BackupManifest.read(manifest.json())
            zip.manifest(manifest)
            val folders = places.folders.map(Folder::id).toSet()
            for (clip in recordings) {
                work.active()
                val raw = BackupClipData.from(clip, places, journal.backupRows(clip.id, work::active)).json().toString().encodeToByteArray()
                // Validate on save too, so no successful backup contains unreadable metadata.
                backupCheck(raw.size.toLong() <= BACKUP_METADATA)
                BackupClipData.read(raw.inputStream(), folders, work::active)
                zip.data(clip.id, raw)
                zip.audio(clip.id, BackupPart.Original, clip.source, clip.bytes, clip.sha)
                zip.audio(clip.id, BackupPart.Pcm, clip.pcm, clip.frames * 2)
            }
            work.finish()
            zip.complete()
        }
    }

    /** First validate the entire archive and stage new audio. Only then change the local library. */
    fun restore(input: () -> InputStream, sourceBytes: Long? = null, work: BackupWork = BackupWork()): BackupResult {
        recoverLibraryBackup(clips, { journal }, disk)
        disk.reserve(clips.root, sourceBytes?.takeIf { it in 0..MAX_ARCHIVE } ?: 0L)
        backupCheck(sourceBytes == null || sourceBytes in 0..MAX_ARCHIVE)
        work.active()
        val stage = File(clips.root, STAGING)
        check(stage.mkdir())
        try {
            disk.sync(clips.root)
            val archive = File(stage, "incoming.zip")
            var read = 0L
            val seal = BackupZipSeal()
            work.progress(BackupStep.Reading, 0, sourceBytes)
            input().use { source -> disk.write(archive) { out ->
                val copy = object : FilterOutputStream(out) {
                    override fun write(b: ByteArray, off: Int, len: Int) { out.write(b, off, len); seal.write(b, off, len) }
                }
                transfer(source, copy, MAX_ARCHIVE, active = work::active) {
                    read += it
                    work.progress(BackupStep.Reading, read, sourceBytes)
                }
            } }
            val token = UUID.randomUUID().toString()
            val (manifest, added) = checkedInput {
                BackupZipReader(archive, seal, work::active).use { zip -> zip.manifest to stageRecordings(zip, stage, work) }
            }
            // No restore is visible or durable yet. Reclaim space before starting the SQLite transaction.
            check(archive.delete())
            if (added.isNotEmpty()) {
                val intent = File(stage, "publishing")
                disk.write(intent) { it.write((listOf(token) + added).joinToString("\n").encodeToByteArray()) }
                disk.publish(intent, File(stage, INTENT))
            }
            // Hide only the new IDs until the transaction has committed. Readers of existing clips stay free.
            clips.hideIncompleteBackup(added)
            journal.restoreBackup(token.takeIf { added.isNotEmpty() }, manifest.folders, work::active) { accept ->
                val folderIds = manifest.folders.map(Folder::id).toSet()
                for (id in added) {
                    work.active()
                    val dir = File(stage, id)
                    val dataFile = File(dir, "data.json")
                    val data = dataFile.inputStream().use { BackupClipData.read(it, folderIds, work::active) }
                    disk.reserve(clips.root, 2 * dataFile.length())
                    check(dataFile.delete() && dir.setLastModified(data.modified))
                    accept(id, data)
                }
                work.finish()
                // The durable intent makes these renames reversible if SQLite had not committed at launch.
                for (id in added) {
                    val target = File(clips.root, id)
                    check(!target.exists())
                    val dir = File(stage, id)
                    disk.sync(dir)
                    disk.publish(dir, target)
                }
            }
            return BackupResult(added.size, manifest.ids.size - added.size)
        } finally {
            recoverLibraryBackup(clips, { journal }, disk)
        }
    }

    private fun stageRecordings(zip: BackupZipReader, stage: File, work: BackupWork): List<String> {
        val manifest = zip.manifest
        val folders = manifest.folders.map(Folder::id).toSet()
        val added = manifest.ids.filterNot { File(clips.root, it).exists() || clips.isRemovalPending(it) || draftExists(it) }
        fun bytes(ids: List<String>) = ids.sumOf { id -> BackupPart.entries.sumOf { zip.size(id, it) } }
        disk.reserve(stage, bytes(added))
        val total = bytes(manifest.ids)
        val new = added.toHashSet()
        var restored = 0L
        val advance: (Int) -> Unit = { restored += it; work.progress(BackupStep.Restoring, restored, total) }
        work.progress(BackupStep.Restoring, 0, total)
        for (id in manifest.ids) {
            work.active()
            val dir = File(stage, id)
            val metadata = if (id in new) {
                check(dir.mkdir())
                val file = File(dir, "data.json")
                disk.write(file) { zip.read(id, BackupPart.Data, it, work::active, advance = advance) }
                file.inputStream().use { BackupClipData.read(it, folders, work::active) }
            } else {
                zip.metadata(id, work::active) { BackupClipData.read(it, folders, work::active) }
                    .also { advance(zip.size(id, BackupPart.Data).toInt()) }
            }
            backupCheck(metadata.bytes == zip.size(id, BackupPart.Original) && metadata.frames * 2 == zip.size(id, BackupPart.Pcm))
            for ((part, name) in listOf(BackupPart.Original to "original", BackupPart.Pcm to "mono16.pcm")) {
                val sha = metadata.sha.takeIf { part == BackupPart.Original }
                if (id in new) disk.write(File(dir, name)) { zip.read(id, part, it, work::active, sha, advance) }
                else zip.read(id, part, null, work::active, sha, advance)
            }
            if (id in new) disk.write(File(dir, "receipt.json")) { it.write(metadata.receipt.toString().encodeToByteArray()) }
        }
        return added
    }
}

/** Never remove a preexisting clip. Only a synced intent, written after checking IDs, can authorize rollback. */
internal fun recoverLibraryBackup(clips: Clips, journal: () -> Journal, disk: BackupDisk = BackupDisk()) = synchronized(clips) {
    val stage = File(clips.root, STAGING)
    if (!stage.exists()) return@synchronized
    val intent = File(stage, INTENT)
    if (intent.isFile) {
        backupCheck(intent.length() in 36..(BACKUP_RECORDINGS + 1) * 37L)
        val ids = intent.readLines().map(::backupId)
        val token = ids.first()
        val inserted = ids.drop(1)
        clips.hideIncompleteBackup(inserted)
        if (!journal().committedBackup(token)) {
            for (id in inserted) {
                val live = File(clips.root, id)
                if (live.exists()) {
                    val hidden = File(stage, id)
                    check(!hidden.exists())
                    disk.publish(live, hidden)
                }
            }
            // Durably undo the publication before removing the intent that allowed it.
            disk.sync(clips.root)
        }
        clips.forgetIncompleteBackup(inserted)
    }
    check(stage.deleteRecursively())
    disk.sync(clips.root)
}

private fun <T> checkedInput(read: () -> T): T = try { read() }
catch (_: JSONException) { throw InvalidBackup() }
catch (_: ZipException) { throw InvalidBackup() }
catch (_: CharacterCodingException) { throw InvalidBackup() }
catch (_: android.util.MalformedJsonException) { throw InvalidBackup() }
catch (_: java.io.EOFException) { throw InvalidBackup() }
