package org.amicoscript.phase0

import android.util.JsonReader
import android.util.JsonToken
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

private const val FORMAT = "amicoscript.android.library"
private const val VERSION = 1L
private const val MANIFEST = "manifest.json"
private const val COMPLETE = "complete"
private const val ZIP_COMMENT = 64 // Lowercase SHA-256 of every preceding byte, including the ZIP directories.
internal const val BACKUP_RECORDINGS = 10_000
internal const val BACKUP_RUNS = 1024
internal const val BACKUP_ENTRIES = 80_000
internal const val BACKUP_METADATA = 24 * 1024 * 1024L
internal const val BACKUP_ORIGINAL = 2L * 1024 * 1024 * 1024
internal const val BACKUP_TOTAL = 512L * 1024 * 1024 * 1024
internal const val BACKUP_BUFFER = 128 * 1024

internal class InvalidBackup : IOException()
internal class NewerBackup : IOException()
internal class BackupNoSpace : IOException()
internal class BackupCanceled : IOException()
internal fun backupCheck(ok: Boolean) { if (!ok) throw InvalidBackup() }
internal fun backupId(id: String): String {
    backupCheck(runCatching { UUID.fromString(id).toString() }.getOrNull() == id)
    return id
}

internal data class BackupRecording(val id: String, val runs: List<String>) {
    fun json() = JSONObject().put("id", id).put("runs", JSONArray(runs))
}

internal data class BackupManifest(val recordings: List<BackupRecording>, val folders: List<Folder>) {
    fun json() = JSONObject().put("format", FORMAT).put("version", VERSION)
        .put("recordings", JSONArray(recordings.map(BackupRecording::json)))
        .put("folders", JSONArray(folders.map { JSONObject().put("id", it.id).put("name", it.name) }))

    companion object {
        fun read(json: JSONObject): BackupManifest {
            backupCheck(json.backupText("format") == FORMAT)
            val version = json.backupLong("version")
            if (version > VERSION) throw NewerBackup()
            backupCheck(version == VERSION)
            val recordings = json.getJSONArray("recordings").backupObjects(BACKUP_RECORDINGS).map {
                BackupRecording(backupId(it.backupText("id")), it.getJSONArray("runs").backupTexts(BACKUP_RUNS).map(::backupId))
            }
            val runs = recordings.flatMap(BackupRecording::runs)
            backupCheck(recordings.sumOf { BackupPart.entries.size + it.runs.size } + 2 <= BACKUP_ENTRIES)
            backupCheck(runs.toSet().size == runs.size)
            val folders = json.getJSONArray("folders").backupObjects(BACKUP_RECORDINGS).map {
                val name = it.backupText("name", 4096)
                backupCheck(name.isNotEmpty() && name == cleanFolderName(name))
                Folder(backupId(it.backupText("id")), name)
            }
            backupCheck(recordings.distinctBy(BackupRecording::id).size == recordings.size && folders.map(Folder::id).distinct().size == folders.size)
            return BackupManifest(recordings, folders)
        }
    }
}

/** Entry names are fixed by the format. No name from a ZIP header is ever used as a path. */
internal enum class BackupPart(private val file: String, val limit: Long) {
    Data("data.json", BACKUP_METADATA), Original("original", BACKUP_ORIGINAL), Pcm("mono16.pcm", MAX_FRAMES * 2);
    fun entry(id: String) = "clips/$id/$file"
}

private fun runEntry(clip: String, run: String) = "clips/$clip/runs/$run.json"

internal class BackupZipWriter(output: OutputStream, private val active: () -> Unit, private val advance: (Int) -> Unit) : AutoCloseable {
    private val seal = BackupZipSeal(output)
    private val zip = ZipOutputStream(seal.buffered(BACKUP_BUFFER)).apply { setComment("0".repeat(ZIP_COMMENT)) }
    private var bytes = 0L

    fun manifest(manifest: BackupManifest) = json(MANIFEST, manifest.json().toString().encodeToByteArray())
    fun data(id: String, file: File) = file(BackupPart.Data.entry(id), file, file.length(), BACKUP_METADATA)
    fun run(clip: String, run: String, file: File) = file(runEntry(clip, run), file, file.length(), BACKUP_METADATA)
    fun audio(id: String, part: BackupPart, file: File, length: Long, sha: String? = null) = file(part.entry(id), file, length, part.limit, sha, audio = true)

    private fun file(entry: String, file: File, length: Long, limit: Long, sha: String? = null, audio: Boolean = false) {
        active()
        backupCheck(length in 1..limit)
        zip.putNextEntry(ZipEntry(entry))
        file.inputStream().use { input -> transfer(input, zip, length, length, sha = sha, active = active) {
            advanced(it)
            if (audio) advance(it)
        } }
        zip.closeEntry()
    }
    private fun json(name: String, raw: ByteArray) {
        active()
        backupCheck(raw.size.toLong() in 1..BACKUP_METADATA)
        zip.putNextEntry(ZipEntry(name)); zip.write(raw); zip.closeEntry()
        advanced(raw.size)
    }
    private fun advanced(count: Int) {
        bytes += count
        backupCheck(bytes <= BACKUP_TOTAL)
    }
    fun complete() {
        zip.putNextEntry(ZipEntry(COMPLETE)); zip.closeEntry()
        zip.finish()
        zip.flush()
        seal.appendDigest()
    }
    override fun close() = zip.close()
}

/** Leave a fixed tail out of the digest. For writing, withhold the placeholder ZIP comment until success. */
internal class BackupZipSeal(private val output: OutputStream? = null) : OutputStream() {
    private val digest = MessageDigest.getInstance("SHA-256")
    private val tail = ByteArray(ZIP_COMMENT)
    private var held = 0

    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
    override fun write(b: ByteArray, off: Int, len: Int) {
        val release = (held + len - tail.size).coerceAtLeast(0)
        val old = minOf(held, release)
        val new = release - old
        if (old > 0) {
            digest.update(tail, 0, old)
            output?.write(tail, 0, old)
            tail.copyInto(tail, 0, old, held)
            held -= old
        }
        if (new > 0) {
            digest.update(b, off, new)
            output?.write(b, off, new)
        }
        b.copyInto(tail, held, off + new, off + len)
        held += len - new
    }

    /** A failure before this point cannot leave a sealed v1 file, even if close() writes a ZIP directory. */
    fun appendDigest() {
        check(held == tail.size && tail.all { it == '0'.code.toByte() })
        requireNotNull(output).write(digest.digest().hex().encodeToByteArray())
    }

    fun verify() = backupCheck(held == tail.size && tail.contentEquals(digest.digest().hex().encodeToByteArray()))
    override fun flush() { output?.flush() }
    override fun close() { output?.close() }
}

/** The URI may be a pipe. Open the bounded, on-disk copy with ZipFile so a missing ZIP directory/end record is not accepted. */
internal class BackupZipReader(file: File, seal: BackupZipSeal, active: () -> Unit) : AutoCloseable {
    private val zip = openZip(file)
    val manifest: BackupManifest
    private val entries: Map<String, ZipEntry>

    init {
        try {
            val manifestEntry = zip.getEntry(MANIFEST) ?: throw InvalidBackup()
            backupCheck(manifestEntry.size in 1..BACKUP_METADATA)
            val json = parse(manifestEntry, active) { readBackupJson(it, active) }
            manifest = BackupManifest.read(json)
            seal.verify()
            val expected = buildMap {
                put(MANIFEST, BACKUP_METADATA)
                put(COMPLETE, 0L)
                for ((id, runs) in manifest.recordings) {
                    for (part in BackupPart.entries) put(part.entry(id), part.limit)
                    for (run in runs) put(runEntry(id, run), BACKUP_METADATA)
                }
            }
            backupCheck(zip.size() == expected.size)
            var total = 0L
            entries = buildMap {
                val all = zip.entries()
                while (all.hasMoreElements()) {
                    active()
                    val entry = all.nextElement()
                    val limit = expected[entry.name] ?: throw InvalidBackup()
                    backupCheck(entry.name !in this && !entry.isDirectory && entry.crc in 0..0xffffffffL &&
                        entry.size in (if (limit == 0L) 0L else 1L)..limit && entry.compressedSize in 0..file.length())
                    total += entry.size
                    backupCheck(total <= BACKUP_TOTAL)
                    put(entry.name, entry)
                }
            }
            read(entries.getValue(COMPLETE), null, active)
        } catch (e: Exception) {
            zip.close()
            throw e
        }
    }

    fun size(id: String, part: BackupPart): Long = entries.getValue(part.entry(id)).size
    fun runSize(id: String, run: String): Long = entries.getValue(runEntry(id, run)).size

    fun <T> metadata(id: String, run: String?, active: () -> Unit, read: (InputStream) -> T): T =
        parse(entries.getValue(if (run == null) BackupPart.Data.entry(id) else runEntry(id, run)), active, read)

    fun readRun(id: String, run: String, output: OutputStream, active: () -> Unit, advance: (Int) -> Unit) =
        read(entries.getValue(runEntry(id, run)), output, active, advance = advance)

    private fun <T> parse(entry: ZipEntry, active: () -> Unit, read: (InputStream) -> T): T {
        val crc = CRC32()
        var bytes = 0L
        val input = object : FilterInputStream(zip.getInputStream(entry)) {
            private fun count(n: Int) { bytes += n; backupCheck(bytes <= entry.size) }
            override fun read(): Int {
                active()
                return super.read().also { if (it >= 0) { count(1); crc.update(it) } }
            }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                active()
                return super.read(b, off, len).also { if (it > 0) { count(it); crc.update(b, off, it) } }
            }
        }
        val parsed = input.use(read)
        backupCheck(bytes == entry.size && crc.value == entry.crc)
        return parsed
    }

    fun read(id: String, part: BackupPart, output: OutputStream?, active: () -> Unit, sha: String? = null, advance: (Int) -> Unit = {}) =
        read(entries.getValue(part.entry(id)), output, active, sha, advance)

    private fun read(entry: ZipEntry, output: OutputStream?, active: () -> Unit, sha: String? = null, advance: (Int) -> Unit = {}) {
        zip.getInputStream(entry).use { transfer(it, output, entry.size, entry.size, entry.crc, sha, active, advance) }
    }

    override fun close() = zip.close()
}

private fun openZip(file: File): ZipFile {
    // Bound the central directory before ZipFile opens it. A missing/truncated end record is invalid.
    RandomAccessFile(file, "r").use { raw ->
        // A bare ZIP can still tell us its format is newer; v1 always requires its checksum below.
        val end = listOf(ZIP_COMMENT, 0).firstNotNullOfOrNull { comment ->
            (raw.length() - 22 - comment).takeIf { it >= 0 }?.takeIf {
                raw.seek(it)
                raw.readInt() == 0x504b0506 && raw.readInt() == 0 && run { raw.seek(it + 20); raw.zipShort() == comment }
            }
        } ?: throw InvalidBackup()
        raw.seek(end + 8)
        val onDisk = raw.zipShort()
        var count = raw.zipShort().toLong()
        var size = raw.zipInt()
        var offset = raw.zipInt()
        backupCheck(onDisk.toLong() == count)
        var directoryEnd = end
        if (count == 0xffffL || size == 0xffffffffL || offset == 0xffffffffL) {
            // ZIP64 keeps large offsets (including for archives bigger than 4 GiB) in a separate end record.
            backupCheck(end >= 20)
            raw.seek(end - 20)
            backupCheck(raw.readInt() == 0x504b0607 && raw.zipInt() == 0L)
            directoryEnd = raw.zipLong()
            backupCheck(directoryEnd == end - 20 - 56 && directoryEnd >= 0 && raw.zipInt() == 1L)
            raw.seek(directoryEnd)
            backupCheck(raw.readInt() == 0x504b0606 && raw.zipLong() == 44L)
            raw.skipBytes(4) // Versions.
            backupCheck(raw.zipInt() == 0L && raw.zipInt() == 0L)
            val countOnDisk = raw.zipLong()
            count = raw.zipLong()
            size = raw.zipLong()
            offset = raw.zipLong()
            backupCheck(countOnDisk == count)
        }
        backupCheck(count in 1..BACKUP_ENTRIES.toLong() &&
            size in 1..(16L * 1024 * 1024) && offset in 0..directoryEnd && directoryEnd - offset == size)
    }
    return ZipFile(file)
}

private fun RandomAccessFile.zipShort() = java.lang.Short.reverseBytes(readShort()).toInt() and 0xffff
private fun RandomAccessFile.zipInt() = Integer.reverseBytes(readInt()).toLong() and 0xffffffffL
private fun RandomAccessFile.zipLong() = java.lang.Long.reverseBytes(readLong())

/** Work in bounded chunks even if a provider or a ZIP header lies about the size. */
internal fun transfer(input: InputStream, output: OutputStream?, limit: Long, length: Long? = null, crc: Long? = null,
                      sha: String? = null, active: () -> Unit, advance: (Int) -> Unit = {}) {
    val crc32 = crc?.let { CRC32() }
    val digest = sha?.let { MessageDigest.getInstance("SHA-256") }
    val buffer = ByteArray(BACKUP_BUFFER)
    var bytes = 0L
    while (true) {
        active()
        val n = input.read(buffer)
        if (n == -1) break
        backupCheck(n > 0)
        bytes += n
        backupCheck(bytes <= limit)
        crc32?.update(buffer, 0, n)
        digest?.update(buffer, 0, n)
        output?.write(buffer, 0, n)
        advance(n)
    }
    backupCheck(length == null || bytes == length)
    backupCheck(crc == null || crc32?.value == crc)
    backupCheck(sha == null || digest?.digest()?.hex() == sha)
}

/** Strict UTF-8/JSON, with depth and token limits before creating objects. JSON numbers keep their integer precision. */
internal fun readBackupJson(input: InputStream, active: () -> Unit): JSONObject = InputStreamReader(input, Charsets.UTF_8.newDecoder()
    .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)).use { text ->
    JsonReader(text.buffered()).use { reader ->
        var tokens = 0
        var budget = 48 * 1024 * 1024
        fun spend(estimatedBytes: Int) { budget -= estimatedBytes; backupCheck(budget >= 0) }
        fun value(depth: Int): Any {
            backupCheck(depth <= 16 && ++tokens <= 1_000_000)
            spend(32) // Scalars, boxed numbers and container slots can be larger than their JSON spelling.
            if (tokens % 256 == 0) active()
            return when (reader.peek()) {
                JsonToken.BEGIN_OBJECT -> JSONObject().apply {
                    spend(192)
                    reader.beginObject()
                    while (reader.hasNext()) {
                        val key = reader.nextName()
                        backupCheck(key.length <= 256 && !has(key))
                        spend(80 + 2 * key.length)
                        put(key, value(depth + 1))
                    }
                    reader.endObject()
                }
                JsonToken.BEGIN_ARRAY -> JSONArray().apply {
                    spend(64)
                    reader.beginArray()
                    while (reader.hasNext()) put(value(depth + 1))
                    reader.endArray()
                }
                JsonToken.STRING -> reader.nextString().also { backupCheck(it.length <= 1_000_000); spend(2 * it.length) }
                JsonToken.NUMBER -> reader.nextString().let { it.toLongOrNull() ?: it.toDoubleOrNull()?.takeIf(Double::isFinite) ?: throw InvalidBackup() }
                JsonToken.BOOLEAN -> reader.nextBoolean()
                JsonToken.NULL -> { reader.nextNull(); JSONObject.NULL }
                else -> throw InvalidBackup()
            }
        }
        val root = value(0)
        backupCheck(reader.peek() == JsonToken.END_DOCUMENT)
        root as? JSONObject ?: throw InvalidBackup()
    }
}

internal fun JSONObject.backupText(key: String, limit: Int = 1_000_000) = (get(key) as? String)?.also {
    backupCheck(it.length <= limit)
} ?: throw InvalidBackup()
internal fun JSONObject.backupNullable(key: String, limit: Int = 1_000_000) = if (get(key) == JSONObject.NULL) null else backupText(key, limit)
internal fun JSONObject.backupLong(key: String, min: Long = 0, max: Long = Long.MAX_VALUE): Long {
    val n = when (val v = get(key)) { is Int -> v.toLong(); is Long -> v; else -> throw InvalidBackup() }
    backupCheck(n in min..max)
    return n
}
internal fun JSONObject.backupNumber(key: String, max: Double = Double.MAX_VALUE): Double =
    ((get(key) as? Number)?.toDouble() ?: throw InvalidBackup()).also { backupCheck(it in 0.0..max) }
internal fun JSONObject.backupBool(key: String) = get(key) as? Boolean ?: throw InvalidBackup()
internal fun JSONArray.backupObjects(limit: Int): List<JSONObject> {
    backupCheck(length() <= limit)
    return list { it }
}
internal fun JSONArray.backupTexts(limit: Int): List<String> {
    backupCheck(length() <= limit)
    return List(length()) { get(it) as? String ?: throw InvalidBackup() }
}
