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
internal data class BackupSaveResult(val saved: Int, val excluded: Int)
internal enum class BackupStep { Saving, Reading, Restoring, Finishing }
internal data class BackupPosition(val current: Int, val total: Int)
internal data class BackupProgress(val step: BackupStep, val fraction: Float? = null, val position: BackupPosition? = null)
private const val MAX_ARCHIVE = BACKUP_TOTAL + 1024 * 1024 * 1024
private const val STAGING = ".library-restore"
private const val SAVING = ".library-save"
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

    fun progress(step: BackupStep, bytes: Long = 0, total: Long? = null, position: BackupPosition? = null) {
        // Reading copies the ZIP; restoring validates and unpacks it. Share one progress bar across both.
        val part = total?.takeIf { it > 0 }?.let { (bytes.toDouble() / it).coerceIn(0.0, 1.0) }
        val percent = when (step) {
            BackupStep.Saving -> part?.let { it * 100 }
            BackupStep.Reading -> part?.let { it * 30 }
            BackupStep.Restoring -> part?.let { 30 + it * 70 }
            BackupStep.Finishing -> 100.0
        }
        val progress = BackupProgress(step, percent?.toInt()?.div(100f), position)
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

    fun write(file: File, durable: Boolean = true, write: (OutputStream) -> Unit) {
        FileOutputStream(file).use { raw ->
            write(object : FilterOutputStream(raw) {
                override fun write(b: ByteArray, off: Int, len: Int) {
                    reserve(requireNotNull(file.parentFile), len.toLong())
                    out.write(b, off, len)
                }
            })
            if (durable) raw.fd.sync()
        }
    }
}

internal class LibraryBackup(private val clips: Clips, private val journal: Journal, private val draftExists: (String) -> Boolean = { false },
                             private val disk: BackupDisk = BackupDisk()) {
    /** Cheap uncompressed estimate; SQLite/WAL lengths are a proxy, not the size of the JSON or compressed ZIP. */
    fun estimateBytes(): Long = clips.backupCandidates().sumOf { audioBytes(it) + 1024 } + journal.backupBytes() + 1024

    /** Stage and validate one recording before writing any of it to the (possibly nonseekable) provider. */
    fun save(output: OutputStream, work: BackupWork = BackupWork()): BackupSaveResult {
        work.active()
        disk.reserve(clips.root)
        val places = journal.organization.snapshot()
        val source = clips.backupCandidates().map { it to 2 * audioBytes(it) }
        val folders = places.folders.map(Folder::id).toSet()
        BackupManifest.read(BackupManifest(emptyList(), places.folders).json())
        val total = source.sumOf { it.second }
        val stage = File(clips.root, SAVING)
        cleanBackupSave(clips)
        check(stage.mkdir())
        val saved = mutableListOf<BackupRecording>()
        var entries = 2
        var bytes = 0L
        var completed = 0L
        var clipBytes = 0L
        var budget = 0L
        var position: BackupPosition? = null
        var firstFailure: Exception? = null
        val advance: (Int) -> Unit = { n ->
            clipBytes += n
            work.progress(BackupStep.Saving, completed + minOf(clipBytes, budget), total, position)
        }
        work.progress(BackupStep.Saving, 0, total)
        try {
            BackupZipWriter(output, work::active, advance).use { zip ->
                for ((index, entry) in source.withIndex()) {
                    work.active()
                    val (candidate, plannedBytes) = entry
                    budget = plannedBytes
                    clipBytes = 0
                    position = BackupPosition(index + 1, source.size)
                    work.progress(BackupStep.Saving, completed, total, position)
                    val dir = File(stage, candidate.name)
                    check(dir.mkdir())
                    try {
                        val staged = try {
                            backupCheck(saved.size < BACKUP_RECORDINGS)
                            val clip = clips.get(candidate.name) ?: throw InvalidBackup()
                            val recording = stageForSave(clip, dir, places, folders, work, advance)
                            val files = dir.listFiles() ?: throw IOException()
                            val size = files.sumOf(File::length)
                            val count = BackupPart.entries.size + recording.runs.size
                            backupCheck(entries + count <= BACKUP_ENTRIES && bytes + size <= BACKUP_TOTAL - BACKUP_METADATA)
                            entries += count
                            bytes += size
                            clip to recording
                        } catch (e: BackupCanceled) { throw e }
                        catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (e: Exception) {
                            if (firstFailure == null) firstFailure = e
                            null
                        }
                        if (staged != null) {
                            val (clip, recording) = staged
                            // Provider errors (or failure to read our already validated scratch copy) are not clip errors.
                            zip.data(clip.id, File(dir, "data.json"))
                            recording.runs.forEach { zip.run(clip.id, it, runFile(dir, it)) }
                            zip.audio(clip.id, BackupPart.Original, File(dir, "original"), clip.bytes, clip.sha)
                            zip.audio(clip.id, BackupPart.Pcm, File(dir, "mono16.pcm"), clip.frames * 2)
                            saved.add(recording)
                        }
                    } finally { check(dir.deleteRecursively()) }
                    completed += plannedBytes
                }
                work.active()
                if (saved.isEmpty()) throw (firstFailure as? BackupNoSpace ?: InvalidBackup())
                val manifest = BackupManifest(saved, places.folders)
                BackupManifest.read(manifest.json())
                zip.manifest(manifest)
                work.finish()
                zip.complete()
            }
            return BackupSaveResult(saved.size, source.size - saved.size)
        } finally { cleanBackupSave(clips) }
    }

    private fun stageForSave(clip: Clip, dir: File, places: LibraryOrganization, folders: Set<String>, work: BackupWork,
                             advance: (Int) -> Unit): BackupRecording {
        val dataFile = File(dir, "data.json")
        val runs = journal.backupRows(clip.id, work::active) { run, records ->
            val data = if (run == null) BackupClipData.from(clip, places, records).json() else records
            val raw = data.toString().encodeToByteArray()
            backupCheck(raw.size.toLong() <= BACKUP_METADATA)
            disk.write(if (run == null) dataFile else runFile(dir, run), durable = false) { it.write(raw) }
        }
        dataFile.inputStream().use { BackupClipData.read(it, folders, work::active) }
        for (run in runs) runFile(dir, run).inputStream().use { readBackupRun(it, run, clip.duration, work::active) }
        disk.reserve(dir, clip.bytes + clip.frames * 2)
        fun copy(src: File, name: String, size: Long, limit: Long, sha: String? = null) {
            backupCheck(size in 1..limit)
            disk.write(File(dir, name), durable = false) { out ->
                src.inputStream().use { transfer(it, out, size, size, sha = sha, active = work::active, advance = advance) }
            }
        }
        copy(clip.source, "original", clip.bytes, BACKUP_ORIGINAL, clip.sha)
        copy(clip.pcm, "mono16.pcm", clip.frames * 2, MAX_FRAMES * 2)
        return BackupRecording(clip.id, runs)
    }

    /** First validate the entire archive and stage new audio. Only then change the local library. */
    fun restore(input: () -> InputStream, sourceBytes: Long? = null, work: BackupWork = BackupWork()): BackupResult {
        recoverLibraryBackup(clips, { journal }, disk)
        disk.reserve(clips.root, sourceBytes?.takeIf { it in 0..MAX_ARCHIVE } ?: 0L)
        backupCheck(sourceBytes == null || sourceBytes in 0..MAX_ARCHIVE)
        work.active()
        val stage = File(clips.root, STAGING)
        check(stage.mkdir())
        var reserved = emptySet<String>()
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
            val (manifest, staged) = checkedInput {
                BackupZipReader(archive, seal, work::active).use { zip -> zip.manifest to stageRecordings(zip, stage, work) }
            }
            // No restore is visible or durable yet. Reclaim space before starting the SQLite transaction.
            check(archive.delete())
            // The intent lets recovery delete these IDs. Reserve them first, so none can be a recording imported meanwhile.
            // They stay hidden until the transaction has committed. Readers of existing clips stay free.
            reserved = clips.reserveForBackup(staged.map(BackupRecording::id))
            val added = staged.filter { it.id in reserved }
            if (added.isNotEmpty()) {
                val intent = File(stage, "publishing")
                disk.write(intent) { it.write((listOf(token) + added.map(BackupRecording::id)).joinToString("\n").encodeToByteArray()) }
                disk.publish(intent, File(stage, INTENT))
            }
            journal.restoreBackup(token.takeIf { added.isNotEmpty() }, manifest.folders, work::active) { accept, acceptRun ->
                val folderIds = manifest.folders.map(Folder::id).toSet()
                for ((id, runs) in added) {
                    work.active()
                    val dir = File(stage, id)
                    val dataFile = File(dir, "data.json")
                    val data = dataFile.inputStream().use { BackupClipData.read(it, folderIds, work::active) }
                    disk.reserve(clips.root, 2 * dataFile.length())
                    check(dataFile.delete())
                    accept(id, data)
                    for (run in runs) {
                        val file = runFile(dir, run)
                        val rows = file.inputStream().use { readBackupRun(it, run, data.duration, work::active) }
                        disk.reserve(clips.root, 2 * file.length())
                        check(file.delete())
                        acceptRun(id, run, rows)
                    }
                    check(dir.setLastModified(data.modified))
                }
                work.finish()
                // The durable intent makes these renames reversible if SQLite had not committed at launch.
                for ((id) in added) {
                    val target = File(clips.root, id)
                    check(!target.exists())
                    val dir = File(stage, id)
                    disk.sync(dir)
                    disk.publish(dir, target)
                }
            }
            return BackupResult(added.size, manifest.recordings.size - added.size)
        } finally {
            recoverLibraryBackup(clips, { journal }, disk)
            clips.forgetIncompleteBackup(reserved) // Also when it stopped before the intent.
        }
    }

    private fun stageRecordings(zip: BackupZipReader, stage: File, work: BackupWork): List<BackupRecording> {
        val manifest = zip.manifest
        val folders = manifest.folders.map(Folder::id).toSet()
        val added = manifest.recordings.filterNot { (id) -> File(clips.root, id).exists() || clips.isRemovalPending(id) || draftExists(id) }
        fun bytes(recordings: List<BackupRecording>) = recordings.sumOf { (id, runs) ->
            BackupPart.entries.sumOf { zip.size(id, it) } + runs.sumOf { zip.runSize(id, it) }
        }
        disk.reserve(stage, bytes(added))
        val total = bytes(manifest.recordings)
        val new = added.map(BackupRecording::id).toHashSet()
        var restored = 0L
        for ((index, recording) in manifest.recordings.withIndex()) {
            work.active()
            val (id, runs) = recording
            val position = BackupPosition(index + 1, manifest.recordings.size)
            val advance: (Int) -> Unit = { restored += it; work.progress(BackupStep.Restoring, restored, total, position) }
            work.progress(BackupStep.Restoring, restored, total, position)
            val dir = File(stage, id)
            val metadata = if (id in new) {
                check(dir.mkdir())
                val file = File(dir, "data.json")
                disk.write(file) { zip.read(id, BackupPart.Data, it, work::active, advance = advance) }
                file.inputStream().use { BackupClipData.read(it, folders, work::active) }
            } else {
                zip.metadata(id, null, work::active) { BackupClipData.read(it, folders, work::active) }
                    .also { advance(zip.size(id, BackupPart.Data).toInt()) }
            }
            for (run in runs) {
                if (id in new) {
                    val file = runFile(dir, run)
                    disk.write(file, durable = false) { zip.readRun(id, run, it, work::active, advance) }
                    file.inputStream().use { readBackupRun(it, run, metadata.duration, work::active) }
                } else {
                    zip.metadata(id, run, work::active) { readBackupRun(it, run, metadata.duration, work::active) }
                    advance(zip.runSize(id, run).toInt())
                }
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

private fun runFile(dir: File, run: String) = File(dir, "$run.json")
private fun audioBytes(dir: File) = File(dir, "original").length() + File(dir, "mono16.pcm").length()
internal fun cleanBackupSave(clips: Clips) { check(File(clips.root, SAVING).deleteRecursively()) }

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
