package org.amicoscript.phase0

import android.content.ContentResolver
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import android.system.Os
import android.system.OsConstants
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.UUID
import kotlin.math.roundToLong

internal const val DISK_RESERVE = 32L * 1024 * 1024
/** An import stops well before the space a recording needs to go on, because the microphone can be open meanwhile. */
internal const val IMPORT_RESERVE = 4 * DISK_RESERVE
/** Write to the disk a little at a time: one long flush would hold up a recording that saves its last second. */
private const val FLUSH_BYTES = 16L * 1024 * 1024
private const val MAX_INPUT = 2L * 1024 * 1024 * 1024
internal const val MAX_FRAMES = SAMPLE_RATE * 60L * 60 * 4
private const val WAVE_FILE = "wave-v1"
internal fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

internal fun syncDir(dir: File) {
    val fd = Os.open(dir.path, OsConstants.O_RDONLY, 0)
    try { Os.fsync(fd) } finally { Os.close(fd) }
}
internal fun File.publish(to: File) {
    Os.rename(path, to.path)
    syncDir(requireNotNull(to.parentFile))
}

internal data class Clip(val id: String, val name: String, val sha: String, val frames: Long, val importSeconds: Double,
                         val bytes: Long, val source: File, val pcm: File, val createdAt: Long? = null,
                         val title: String? = null) {
    val duration get() = frames.toDouble() / SAMPLE_RATE
    /** The imported file's own name without its extension. Null for a recording made here. */
    val fileTitle get() = name.takeUnless { it.startsWith(RECORDING_NAME) }
        ?.let(::audioTitle)
}

internal const val RECORDING_NAME = "Recording · "
private val fileExtension = Regex("\\.[A-Za-z0-9]{1,5}$")
/** The name of an audio file without its extension. */
internal fun audioTitle(name: String) = name.replace(fileExtension, "").trim().ifEmpty { name }

/** A published directory is the import receipt. No URI grants or content provider are needed after publication. */
internal class Clips(internal val root: File) {
    // If filesystem recovery itself fails, never show recordings whose restore did not commit.
    private val backupHidden = mutableSetOf<String>()
    @Synchronized fun hideIncompleteBackup(ids: Collection<String>) { backupHidden.addAll(ids) }
    /** Take the IDs a restore will publish. Until it gives them back, no import can publish them.
     *  Leaves out any that appeared meanwhile, or that wait for [resolvePrepared]. */
    @Synchronized fun reserveForBackup(ids: Collection<String>): Set<String> =
        ids.filter { !File(root, it).exists() && !isRemovalPending(it) && !preparedPath(it).exists() }.toSet().also(backupHidden::addAll)
    @Synchronized fun forgetIncompleteBackup(ids: Collection<String>) { backupHidden.removeAll(ids.toSet()) }
    /** One import at a time for each ID. A removal revokes the claim, so an import still running cannot bring the recording back. */
    private val importing = mutableMapOf<String, Any>()
    init { check(root.mkdirs() || root.isDirectory) }
    private fun valid(id: String) = runCatching { UUID.fromString(id).toString() }.getOrNull() == id
    private fun removalPath(id: String): File {
        require(valid(id))
        return File(root, ".remove-$id")
    }
    /** Only at launch, before anyone else can reach these clips: it would also delete the staging of a running import. */
    fun cleanStaging() { root.listFiles()?.filter { it.name.startsWith(".import-") }?.forEach { it.deleteRecursively() } }
    fun pendingRemovals(): List<String> = root.listFiles().orEmpty().filter { it.name.startsWith(".remove-") }
        .map { it.name.removePrefix(".remove-") }.filter(::valid)
    fun isRemovalPending(id: String) = removalPath(id).exists()

    /** The rename is the durable deletion receipt. Until cleanup, the original is no longer visible. */
    @Synchronized fun hideForRemoval(id: String) {
        importing.remove(id)
        val pending = removalPath(id)
        val source = File(root, id)
        if (source.exists()) {
            check(!pending.exists())
            source.publish(pending)
        }
    }

    fun eraseRemovedFiles(id: String) {
        check(removalPath(id).deleteRecursively())
        syncDir(root)
    }

    @Synchronized fun get(id: String): Clip? {
        if (!valid(id) || id in backupHidden) return null
        val dir = File(root, id)
        return if (dir.isDirectory) read(id, dir) else null
    }

    private fun read(id: String, dir: File): Clip {
        val manifest = JSONObject(File(dir, "receipt.json").readText())
        val source = File(dir, "original")
        val pcm = File(dir, "mono16.pcm")
        val frames = manifest.getLong("frames")
        check(source.length() == manifest.getLong("bytes") && pcm.length() == frames * 2)
        return Clip(id, manifest.getString("name"), manifest.getString("sha256"), frames,
            manifest.getDouble("importSeconds"), source.length(), source, pcm,
            manifest.optLong("createdAt").takeIf { it > 0L }, manifest.optString("title").takeIf(String::isNotBlank))
    }

    /** Replace the receipt in one rename. `name` stays the original file name; audio and checkpoints are untouched. */
    @Synchronized fun rename(id: String, title: String): Clip {
        val clean = title.replace(Regex("[\\s\\p{Cntrl}]+"), " ").trim()
        require(clean.isNotEmpty())
        requireNotNull(get(id))
        val dir = File(root, id)
        val receipt = File(dir, "receipt.json")
        val manifest = JSONObject(receipt.readText()).put("title", clean)
        val modified = dir.lastModified()
        val stage = File(root, ".import-${UUID.randomUUID()}") // Launch clears this if the app dies before publication.
        try {
            FileOutputStream(stage).use { it.write(manifest.toString().encodeToByteArray()); it.fd.sync() }
            stage.publish(receipt)
        } finally { stage.delete() }
        dir.setLastModified(modified) // Undated recordings are ordered by this.
        return requireNotNull(get(id))
    }
    /** The saved wave, or an empty list for a recording made before waves were kept. */
    fun waveform(clip: Clip): List<Float> = runCatching { waveLevels(File(clip.pcm.parentFile, WAVE_FILE).readBytes()) }.getOrDefault(emptyList())

    /** Measure an older recording once. A wave that cannot be saved is still shown. */
    fun measureWaveform(clip: Clip): List<Float> {
        val bytes = waveBytes(clip.pcm, clip.frames)
        synchronized(this) {
            val dir = File(root, clip.id)
            runCatching {
                if (get(clip.id)?.sha != clip.sha) return@runCatching // Removed, or replaced, while it was being measured.
                val modified = dir.lastModified()
                val stage = File(root, ".import-${UUID.randomUUID()}")
                try { stage.writeBytes(bytes); stage.publish(File(dir, WAVE_FILE)) } finally { stage.delete() }
                dir.setLastModified(modified) // Undated recordings are ordered by this.
            }
        }
        return waveLevels(bytes)
    }
    @Synchronized fun backupCandidates(): List<File> = root.listFiles().orEmpty()
        .filter { it.isDirectory && valid(it.name) && it.name !in backupHidden }.sortedByDescending(File::lastModified)

    fun list(onUnreadable: ((Exception) -> Unit)? = null): List<Clip> = backupCandidates().mapNotNull {
        try { get(it.name) } catch (e: Exception) {
            if (onUnreadable == null) throw e
            onUnreadable(e)
            null
        }
    }

    fun importUri(resolver: ContentResolver, uri: Uri, fallbackName: String,
                  cancellation: ImportCancellation = ImportCancellation(),
                  onName: (String) -> Unit = {}, onProgress: (ImportPhase) -> Unit = {}): Clip {
        require(uri.scheme == ContentResolver.SCHEME_CONTENT)
        fun query(vararg columns: String) = runCatching { resolver.query(uri, columns,
            null, null, null, cancellation.signal)?.use { cursor ->
            if (!cursor.moveToFirst()) null else {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                (if (nameIndex >= 0) cursor.getString(nameIndex) else null) to
                    (if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) cursor.getLong(sizeIndex).takeIf { it > 0 } else null)
            }
        } }.getOrNull()
        val metadata = query(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        cancellation.check()
        // Some providers refuse the whole query because of the size.
        val displayName = metadata?.first ?: query(OpenableColumns.DISPLAY_NAME)?.first
        cancellation.check()
        val name = displayName.orEmpty().filterNot(Char::isISOControl).take(100).ifBlank { fallbackName }
        onName(name)
        return import(name, null, System.currentTimeMillis(), null, cancellation, metadata?.second, onProgress) {
            requireNotNull(resolver.openAssetFileDescriptor(uri, "r", cancellation.signal)).createInputStream()
        }
    }

    fun import(name: String, id: String? = null, createdAt: Long = System.currentTimeMillis(),
               cancellation: ImportCancellation = ImportCancellation(), onProgress: (ImportPhase) -> Unit = {},
               input: () -> InputStream): Clip =
        import(name, id, createdAt, null, cancellation, null, onProgress, input)

    /**
     * Keep audio hidden until the caller has committed its matching transcript. The bundled audio is short, so this holds the
     * monitor throughout: [resolvePrepared] can never meet a half-written folder. [prepare] may lock SQLite under the monitor,
     * so never enter the monitor from inside a SQLite transaction.
     */
    @Synchronized fun importPrepared(name: String, id: String, prepare: (Clip) -> Unit, input: () -> InputStream): Clip =
        import(name, id, System.currentTimeMillis(), prepare, ImportCancellation(), null, {}, input)

    private fun preparedPath(id: String): File {
        require(valid(id))
        return File(root, ".prepared-$id")
    }

    @Synchronized fun resolvePrepared(id: String, committed: Boolean) {
        val stage = preparedPath(id)
        if (!stage.exists()) return
        if (committed) stage.publish(File(root, id)) else check(stage.deleteRecursively())
    }

    /** A removal or a restore in progress owns its ID. */
    private fun existing(id: String): Clip? {
        check(!isRemovalPending(id) && id !in backupHidden)
        return get(id)
    }

    private fun import(name: String, id: String?, createdAt: Long, prepare: ((Clip) -> Unit)?,
                       cancellation: ImportCancellation, size: Long?, progress: (ImportPhase) -> Unit,
                       input: () -> InputStream): Clip {
        val clipID = id ?: UUID.randomUUID().toString()
        val claim = Any()
        synchronized(this) {
            while (clipID in importing) {
                cancellation.check()
                @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN") (this as Object).wait(100) // Frees the monitor; short, to notice a cancel.
            }
            existing(clipID)?.let { return it }
            importing[clipID] = claim
        }
        try { return stageAndPublish(name, id, clipID, claim, createdAt, prepare, cancellation, size, progress, input) }
        finally { synchronized(this) { importing.remove(clipID, claim) } }
    }

    /** Prepare the audio in a private folder without the monitor, then check everything again and publish under it. */
    private fun stageAndPublish(name: String, id: String?, clipID: String, claim: Any, createdAt: Long, prepare: ((Clip) -> Unit)?,
                                cancellation: ImportCancellation, size: Long?, progress: (ImportPhase) -> Unit,
                                input: () -> InputStream): Clip {
        val start = SystemClock.elapsedRealtime()
        val stage = if (prepare == null) File(root, ".import-${UUID.randomUUID()}") else preparedPath(clipID)
        check(stage.mkdir())
        var needsResolution = false
        try {
            val source = File(stage, "original")
            val hash = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(256 * 1024)
            var bytes = 0L
            var flushed = 0L
            val reserve = if (id == null) IMPORT_RESERVE else DISK_RESERVE
            progress(ImportPhase.Copying(0, size))
            cancellation.check()
            input().use { src ->
                cancellation.attach(src)
                try { FileOutputStream(source).use { dst ->
                while (true) {
                    cancellation.check()
                    val count = src.read(buffer)
                    cancellation.check()
                    if (count < 0) break
                    bytes += count
                    check(bytes <= MAX_INPUT && stage.usableSpace > reserve + count)
                    hash.update(buffer, 0, count)
                    dst.write(buffer, 0, count)
                    if (bytes - flushed >= FLUSH_BYTES) { dst.fd.sync(); flushed = bytes }
                    progress(ImportPhase.Copying(bytes, size))
                }
                dst.fd.sync()
                if (size != null && bytes != size) progress(ImportPhase.Copying(bytes, null))
                } } finally { cancellation.detach(src) }
            }
            cancellation.check()
            val digest = hash.digest().hex()
            fun sameAudio() = if (id == null) list().firstOrNull { it.sha == digest } else null
            sameAudio()?.let { return it }
            val frames = normalize(source, File(stage, "mono16.pcm"), reserve, cancellation, progress)
            progress(ImportPhase.Finishing)
            cancellation.check()
            runCatching { File(stage, WAVE_FILE).writeBytes(waveBytes(File(stage, "mono16.pcm"), frames, checkCanceled = cancellation::check)) }
            cancellation.check()
            val manifest = JSONObject().put("name", name).put("sha256", digest).put("bytes", bytes).put("frames", frames)
                .put("importSeconds", (SystemClock.elapsedRealtime() - start) / 1000.0).put("pipeline", "pts-pcm16-box-v1")
                .put("createdAt", createdAt)
            FileOutputStream(File(stage, "receipt.json")).use { it.write(manifest.toString().encodeToByteArray()); it.fd.sync() }
            syncDir(stage)
            synchronized(this) {
                cancellation.check()
                check(importing[clipID] === claim) // Otherwise removed while it was being prepared.
                (existing(clipID) ?: sameAudio())?.let { return it }
                cancellation.check() // The last chance to cancel.
                if (prepare != null) {
                    syncDir(root) // The staged name must survive before the journal can commit.
                    needsResolution = true
                    prepare(read(clipID, stage))
                }
                stage.publish(File(root, clipID))
                return requireNotNull(get(clipID))
            }
        } finally { if (!needsResolution) stage.deleteRecursively() }
    }
}

internal class PcmSource(clip: Clip) : AutoCloseable {
    private val reader = RandomAccessFile(clip.pcm, "r")
    fun read(window: Window): FloatArray {
        val first = (window.readStart * SAMPLE_RATE).roundToLong()
        val last = (window.readEnd * SAMPLE_RATE).roundToLong()
        val count = (last - first).toInt()
        require(count in 1..30 * SAMPLE_RATE)
        reader.seek(first * 2)
        val buf = ByteArray(count * 2).also(reader::readFully)
        val shorts = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        return FloatArray(count) { shorts.get() / 32768f }
    }
    override fun close() = reader.close()
}

/** Stream one track to a seekable 16 kHz sidecar. Memory is independent of input length. */
private fun normalize(input: File, output: File, reserve: Long, cancellation: ImportCancellation, progress: (ImportPhase) -> Unit): Long {
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(input.path)
        val track = (0 until extractor.trackCount).first { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
        val format = extractor.getTrackFormat(track)
        val mime = requireNotNull(format.getString(MediaFormat.KEY_MIME))
        extractor.selectTrack(track)
        val declared = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
        require(declared <= MAX_FRAMES * 1_000_000 / SAMPLE_RATE)
        val duration = declared.takeIf { it > 0 }
        fun report(position: Long) { cancellation.check(); progress(ImportPhase.Preparing(position, duration)) }
        report(0)
        FileOutputStream(output).use { stream ->
            val pcm = PcmWriter(output, stream, reserve, stream.fd::sync, cancellation::check)
            if (mime == MediaFormat.MIMETYPE_AUDIO_RAW) {
                val capacity = maxOf(256 * 1024, format.integer(MediaFormat.KEY_MAX_INPUT_SIZE, 0))
                require(capacity <= 4 * 1024 * 1024)
                val buffer = ByteBuffer.allocateDirect(capacity)
                while (true) {
                    cancellation.check()
                    buffer.clear()
                    val size = extractor.readSampleData(buffer, 0)
                    if (size < 0) break
                    buffer.position(0); buffer.limit(size)
                    pcm.consume(buffer, format, extractor.sampleTime)
                    report(extractor.sampleTime)
                    extractor.advance()
                }
            } else decodeCompressed(extractor, mime, format, pcm, cancellation, ::report)
            cancellation.check()
            pcm.finish()
            check(pcm.frames > 0)
            return pcm.frames
        }
    } finally { extractor.release() }
}

private fun MediaFormat.integer(key: String, fallback: Int) = if (containsKey(key)) getInteger(key) else fallback

private fun decodeCompressed(extractor: MediaExtractor, mime: String, format: MediaFormat, pcm: PcmWriter,
                             cancellation: ImportCancellation, report: (Long) -> Unit) {
    val codec = MediaCodec.createDecoderByType(mime)
    try {
        codec.configure(format, null, null, 0)
        codec.start()
        var inputDone = false
        var outputFormat = format
        val info = MediaCodec.BufferInfo()
        var lastProgress = SystemClock.elapsedRealtime()
        while (true) {
            cancellation.check()
            if (!inputDone) {
                val index = codec.dequeueInputBuffer(5_000)
                if (index >= 0) {
                    val buffer = requireNotNull(codec.getInputBuffer(index)).apply { clear() }
                    val size = extractor.readSampleData(buffer, 0)
                    if (size < 0) {
                        codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                    lastProgress = SystemClock.elapsedRealtime()
                }
            }
            when (val idx = codec.dequeueOutputBuffer(info, 5_000)) {
                MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> outputFormat = codec.outputFormat
                in 0..Int.MAX_VALUE -> {
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        val buffer = requireNotNull(codec.getOutputBuffer(idx))
                        buffer.position(info.offset); buffer.limit(info.offset + info.size)
                        pcm.consume(buffer, outputFormat, info.presentationTimeUs)
                        report(info.presentationTimeUs)
                    }
                    codec.releaseOutputBuffer(idx, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    lastProgress = SystemClock.elapsedRealtime()
                }
            }
            check(SystemClock.elapsedRealtime() - lastProgress < 10_000) { "Audio decoder stalled" }
        }
    } finally { codec.release() }
}

internal class PcmWriter(private val file: File, private val out: OutputStream, private val reserve: Long, private val syncOutput: () -> Unit,
                         private val checkCanceled: () -> Unit) {
    private val block = ByteArray(64 * 1024)
    private var used = 0
    private var rate = 0
    private var sourceFrames = 0L
    private var baseUs = 0L
    private var accumulator = 0L
    private var count = 0
    private var phase = 0
    var frames = 0L; private set
    fun consume(buffer: ByteBuffer, format: MediaFormat, ptsUs: Long) {
        val newRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val encoding = format.integer(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
        require(newRate in 8_000..192_000 && channels in 1..8)
        val width = when (encoding) {
            AudioFormat.ENCODING_PCM_16BIT -> 2
            AudioFormat.ENCODING_PCM_FLOAT, AudioFormat.ENCODING_PCM_32BIT -> 4
            AudioFormat.ENCODING_PCM_24BIT_PACKED -> 3
            AudioFormat.ENCODING_PCM_8BIT -> 1
            else -> error("Unsupported PCM encoding")
        }
        buffer.order(ByteOrder.LITTLE_ENDIAN)
        val numberOfFrames = buffer.remaining() / (channels * width)
        val expected = if (rate == 0) 0 else baseUs + sourceFrames * 1_000_000 / rate
        // Follow presentation time for real gaps; ignore rounding noise in packet clocks.
        if (newRate != rate || kotlin.math.abs(ptsUs - expected) > 2_000) {
            rate = newRate; sourceFrames = 0; baseUs = ptsUs; accumulator = 0; count = 0; phase = 0
        }
        val target = (baseUs * (SAMPLE_RATE / 1e6)).roundToLong() + sourceFrames * SAMPLE_RATE / rate
        require(target in -MAX_FRAMES..MAX_FRAMES)
        if (frames < target) while (frames < target) sample(0)
        var position = target
        repeat(numberOfFrames) {
            var sum = 0
            repeat(channels) {
                sum += when (encoding) {
                    AudioFormat.ENCODING_PCM_16BIT -> buffer.short.toInt()
                    AudioFormat.ENCODING_PCM_FLOAT -> (buffer.float.coerceIn(-1f, 1f) * 32767).toInt()
                    AudioFormat.ENCODING_PCM_32BIT -> buffer.int shr 16
                    AudioFormat.ENCODING_PCM_24BIT_PACKED -> { buffer.get(); (buffer.get().toInt() and 255) or (buffer.get().toInt() shl 8) }
                    else -> ((buffer.get().toInt() and 255) - 128) shl 8
                }
            }
            accumulator += sum / channels
            count++
            phase += SAMPLE_RATE
            if (phase >= rate) {
                val mono = (accumulator / count).toInt()
                while (phase >= rate) {
                    if (position >= frames) sample(mono)
                    position++
                    phase -= rate
                }
                accumulator = 0; count = 0
            }
        }
        sourceFrames += numberOfFrames
    }
    private fun sample(value: Int) {
        check(frames < MAX_FRAMES)
        if (frames % 65536 == 0L) { checkCanceled(); check(file.usableSpace > reserve) }
        if (frames > 0 && frames % (FLUSH_BYTES / 2) == 0L) sync()
        if (used == block.size) writeBlock()
        block[used++] = value.toByte(); block[used++] = (value shr 8).toByte(); frames++
    }
    private fun writeBlock() {
        if (used == 0) return
        out.write(block, 0, used)
        used = 0
    }
    // The fd can only sync the bytes already handed to it, including a full block at the 16 MiB boundary.
    private fun sync() { writeBlock(); syncOutput() }
    fun finish() = sync()
}

internal fun wavHeader(frames: Long): ByteArray = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
    val bytes = (frames * 2).toInt()
    put("RIFF".encodeToByteArray()); putInt(bytes + 36); put("WAVEfmt ".encodeToByteArray()); putInt(16)
    putShort(1); putShort(1); putInt(SAMPLE_RATE); putInt(SAMPLE_RATE * 2); putShort(2); putShort(16)
    put("data".encodeToByteArray()); putInt(bytes)
}.array()
