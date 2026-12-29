package org.amicoscript.phase0

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import org.json.JSONArray
import org.json.JSONObject
import java.io.DataInputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.zip.ZipInputStream

private const val THREADS = 4
/** Whisper keeps gaining past 4 threads (one encoder pass on a Redmi 10: 5.8 s with 4, 4.6 s with 6). Leave two cores for the phone. */
private val WHISPER_THREADS = (Runtime.getRuntime().availableProcessors() - 2).coerceIn(THREADS, 6)
internal data class Artifact(val name: String, val size: Long, val sha: String, val repo: String?, val revision: String?)
internal class Model(val pin: JSONObject) {
    val id = pin.getString("id")
    val label = pin.getString("label")
    val source = "https://huggingface.co/${pin.getString("repo")}"
    val commit = pin.getString("revision")
    val sourcePage get() = "$source/tree/$commit"
    fun artifactUrl(file: Artifact) = "${file.repo?.let { "https://huggingface.co/$it" } ?: source}/resolve/${file.revision ?: commit}/${file.name}"
    val files = pin.getJSONArray("files").list {
        Artifact(it.getString("name"), it.getLong("bytes"), it.getString("sha256"),
            it.optString("repo").ifEmpty { null }, it.optString("revision").ifEmpty { null })
    }
    val speakers get() = id == SPEAKER_MODEL
    val bytes = files.sumOf { it.size }
    // Bump for changes to adapter interpretation, silence policy, PCM pipeline, or native decode settings.
    val revision = "adapter-v1:" + MessageDigest.getInstance("SHA-256").digest(pin.toString().encodeToByteArray()).hex()
    val sherpa = id.startsWith("parakeet")
    val cohere = id.startsWith("cohere")
}

internal data class PackStorage(val ready: Boolean, val bytes: Long, val hasFiles: Boolean, val removalPending: Boolean)

internal fun hasModelSpace(freeBytes: Long, modelBytes: Long) = freeBytes > modelBytes + DISK_RESERVE

/** Where a pack's files live. One download at a time serves every store. */
internal interface PackStore {
    fun ready(model: Model): Boolean
    fun remaining(model: Model): Long
    fun cancelDownload(model: Model)
    suspend fun download(model: Model, progress: (Long) -> Unit, active: () -> Unit, source: RangeSource,
                         withProbeSlot: suspend (suspend () -> Unit) -> Unit)
}

internal class Models(private val context: Context, private val root: File) : PackStore {
    val items = JSONArray(context.assets.open("models.json").bufferedReader().use { it.readText() }).list(::Model)
    init { check(root.mkdirs() || root.isDirectory) }
    fun get(id: String) = items.first { it.id == id }
    private fun directory(model: Model) = File(root, "${model.id}-${model.revision.substringAfter(':')}")
    private fun partial(model: Model) = File(root, partialName(model.id, model.revision))
    override fun remaining(model: Model): Long = model.files.sumOf { it.size - partialBytes(File(partial(model), it.name), it) }
    override fun cancelDownload(model: Model) { check(discardPartial(partial(model))); syncDir(root) }
    fun receipt(model: Model): JSONObject? = runCatching { JSONObject(File(directory(model), "receipt.json").readText()) }.getOrNull()
    override fun ready(model: Model): Boolean = receipt(model)?.optString("revision") == model.revision &&
        model.files.all { File(directory(model), it.name).length() == it.size }
    private fun packPattern(model: Model) = Regex("${Regex.escape(model.id)}-[0-9a-f]{64}")
    private fun copies(model: Model): List<File> {
        val pattern = packPattern(model)
        return root.listFiles().orEmpty().filter { pattern.matches(it.name.removePrefix(".remove-")) }
    }

    fun storage(model: Model): PackStorage {
        val copies = copies(model)
        val partialBytes = partial(model).walkTopDown().filter(File::isFile).sumOf(File::length)
        val bytes = copies.sumOf { copy -> copy.walkTopDown().filter(File::isFile).sumOf(File::length) } + partialBytes
        return PackStorage(ready(model), bytes, copies.isNotEmpty() || partialBytes > 0, copies.any { it.name.startsWith(".remove-") })
    }
    fun freeBytes(): Long = root.usableSpace

    fun cleanStaging(): Boolean {
        val stagingClean = cleanModelStages(root, items.map { partial(it).name }.toSet())
        val removalClean = items.flatMap(::copies).filter { it.name.startsWith(".remove-") }.map { runCatching { erase(it) }.isSuccess }.all { it }
        return stagingClean && removalClean
    }

    /** Caller holds the operation slot and has excluded preparation of this model. */
    fun remove(model: Model) {
        cancelDownload(model)
        val copies = copies(model)
        copies.filter { it.name.startsWith(".remove-") }.forEach(::erase)
        for (copy in copies.filterNot { it.name.startsWith(".remove-") }) {
            val hidden = File(root, ".remove-${copy.name}")
            check(!hidden.exists())
            copy.publish(hidden) // Hide the receipt before unlinking weights. Finish hidden removals at next launch.
            erase(hidden)
        }
    }

    private fun erase(hidden: File) {
        check(hidden.deleteRecursively())
        syncDir(root)
    }

    fun prepare(model: Model, uri: Uri, progress: (Long) -> Unit, loading: () -> Unit, active: () -> Unit = {}) {
        require(uri.scheme == "content")
        installPack(model, progress, loading, active) { write ->
            val remaining = model.files.associateBy { it.name }.toMutableMap()
            ZipInputStream(requireNotNull(context.contentResolver.openInputStream(uri)).buffered()).use { zip ->
                while (true) {
                    active()
                    val entry = zip.nextEntry ?: break
                    val expected = remaining.remove(entry.name) ?: throw InvalidWeights()
                    if (entry.isDirectory) throw InvalidWeights()
                    write(expected, zip)
                }
            }
            if (remaining.isNotEmpty()) throw InvalidWeights()
        }
    }

    override suspend fun download(model: Model, progress: (Long) -> Unit, active: () -> Unit, source: RangeSource,
                                  withProbeSlot: suspend (suspend () -> Unit) -> Unit) {
        active()
        if (ready(model)) return
        copies(model).filter { it.name.startsWith(".remove-") }.forEach(::erase)
        val remaining = remaining(model)
        if (!hasModelSpace(freeBytes(), remaining)) throw ModelSpace()
        val stage = partial(model)
        check(stage.isDirectory || stage.mkdir())
        val start = SystemClock.elapsedRealtime()
        var bytes = model.bytes - remaining
        for (artifact in model.files) {
            active()
            val target = File(stage, artifact.name)
            bytes -= partialBytes(target, artifact)
            receiveArtifact(target, artifact, model.artifactUrl(artifact), source, active,
                room = { if (stage.usableSpace <= DISK_RESERVE) throw ModelSpace() }, progress = { progress(bytes + it) })
            bytes += artifact.size
        }
        val copied = SystemClock.elapsedRealtime()
        withProbeSlot { probeAndPublish(model, stage, "downloadAndVerifySeconds", copied - start, active) }
    }

    private fun installPack(model: Model, progress: (Long) -> Unit, loading: () -> Unit, active: () -> Unit,
                            transfer: ((Artifact, java.io.InputStream) -> Unit) -> Unit) {
        active()
        if (ready(model)) return
        copies(model).filter { it.name.startsWith(".remove-") }.forEach(::erase)
        if (!hasModelSpace(freeBytes(), model.bytes)) throw ModelSpace()
        val stage = File(root, ".stage-${model.id}")
        check(stage.deleteRecursively() && stage.mkdir())
        try {
            val start = SystemClock.elapsedRealtime()
            val buffer = ByteArray(256 * 1024)
            var bytes = 0L
            transfer { expected, input ->
                val hash = MessageDigest.getInstance("SHA-256")
                var size = 0L
                val target = File(stage, expected.name) // catalog names only; some keep the source's folder
                check(target.parentFile!!.isDirectory || target.parentFile!!.mkdirs())
                FileOutputStream(target).use { file ->
                    while (true) {
                        active()
                        val count = input.read(buffer)
                        if (count < 0) break
                        active()
                        size += count
                        if (size > expected.size) throw InvalidWeights()
                        if (stage.usableSpace <= DISK_RESERVE) throw ModelSpace()
                        hash.update(buffer, 0, count)
                        file.write(buffer, 0, count)
                        bytes += count
                        progress(bytes)
                    }
                    file.fd.sync()
                }
                if (size != expected.size || hash.digest().hex() != expected.sha) throw InvalidWeights()
            }
            active()
            val copied = SystemClock.elapsedRealtime()
            loading()
            probeAndPublish(model, stage, "verifiedCopySeconds", copied - start, active)
            runCatching { cancelDownload(model) } // The published ZIP now covers any download of this revision.
        } finally { stage.deleteRecursively() }
    }

    private fun probeAndPublish(model: Model, stage: File, timing: String, copiedMs: Long, active: () -> Unit) {
        active()
        val probe = SystemClock.elapsedRealtime()
        // Run native decode, not just init. Do not mark the pack ready on JNI/decode failure.
        if (model.speakers) model.diarize(stage, clip = null)
        else openDecoder(model, stage).use { it.decode(FloatArray(SAMPLE_RATE)) }
        active()
        val receipt = JSONObject().put("revision", model.revision).put("installedAtEpochMs", System.currentTimeMillis())
            .put(timing, copiedMs / 1000.0).put("firstLoadAndProbeSeconds", (SystemClock.elapsedRealtime() - probe) / 1000.0)
        FileOutputStream(File(stage, "receipt.json")).use { it.write(receipt.toString().encodeToByteArray()); it.fd.sync() }
        model.files.mapNotNull { File(stage, it.name).parentFile }.distinct().filter { it != stage }.forEach(::syncDir)
        syncDir(stage)
        active()
        check(directory(model).deleteRecursively())
        stage.publish(directory(model))
    }

    fun diarize(clip: Clip, count: Int?): List<VoiceTurn> {
        val model = get(SPEAKER_MODEL)
        check(ready(model))
        return model.diarize(directory(model), clip, count)
    }

    fun identityEvidence(clip: Clip, labels: SpeakerLabels, voice: String): IdentityEvidence? {
        val ranges = identityExcerpts(labels, voice, clip.frames)
        if (ranges.isEmpty()) return null
        val model = get(SPEAKER_MODEL)
        if (!ready(model)) return null
        val weights = File(directory(model), model.files[1].name)
        return IdentityEvidence.from(SpeakerNative.embed(weights.path, clip.pcm.path, clip.frames, ranges))
    }

    fun load(model: Model, requestedLanguage: String? = null): Decoder {
        check(!model.speakers && ready(model))
        require(requestedLanguage == spokenLanguageFor(model.id, requestedLanguage))
        return openDecoder(model, directory(model), requestedLanguage)
    }
}

internal interface Decoder : AutoCloseable {
    fun decode(samples: FloatArray): Decoded
    fun cancel() {} // Sherpa's blocking offline decode has no abort API; discard its uncommitted output.
}

private fun openDecoder(model: Model, dir: File, requestedLanguage: String? = null): Decoder = when {
    model.sherpa -> SherpaDecoder(dir)
    model.cohere -> CohereDecoder(dir, THREADS, requestedLanguage)
    else -> WhisperDecoder(File(dir, model.files.single().name), requestedLanguage)
}

/** Short readable lines when the timed words account for the whole text. */
internal fun timedLines(text: String, words: List<Word>): List<Line> {
    val grouped = words.chunked(9)
    return if (grouped.size == 1 || words.joinToString(" ") { it.word } != text) listOf(Line(words.first().start, words.maxOf(Word::end), text, words))
    else grouped.map { Line(it.first().start, it.maxOf(Word::end), it.joinToString(" ") { w -> w.word }, it) }
}

private class SherpaDecoder(dir: File) : Decoder {
    private val recognizer = OfflineRecognizer(config = OfflineRecognizerConfig(
        featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
        modelConfig = OfflineModelConfig(
            transducer = OfflineTransducerModelConfig(
                encoder = File(dir, "encoder.int8.onnx").path,
                decoder = File(dir, "decoder.int8.onnx").path,
                joiner = File(dir, "joiner.int8.onnx").path),
            tokens = File(dir, "tokens.txt").path, numThreads = THREADS, provider = "cpu", modelType = "nemo_transducer"),
        decodingMethod = "greedy_search"))

    override fun decode(samples: FloatArray): Decoded {
        val stream = recognizer.createStream()
        try {
            stream.acceptWaveform(samples, SAMPLE_RATE)
            recognizer.decode(stream)
            val r = recognizer.getResult(stream)
            val text = r.text.replace('▁', ' ').trim()
            if (text.isEmpty()) return Decoded(emptyList())
            check(r.tokens.size == r.timestamps.size && r.timestamps.size == r.durations.size) { "Missing TDT timings" }
            val tokens = r.tokens.indices.map { i ->
                Word(r.tokens[i], r.timestamps[i].toDouble(), r.timestamps[i].toDouble() + r.durations[i])
            }
            val words = timedWords(tokens, sentencePiece = true, allowPoints = true)
            val language = r.lang.ifBlank { null }
            if (words.isEmpty() || words.any { it.word.contains("<0x") }) {
                // Keep actual token extent if the tokenizer sequence cannot be safely reconciled.
                check(tokens.isNotEmpty())
                return Decoded(listOf(Line(tokens.first().start, tokens.maxOf(Word::end), text)), language)
            }
            return Decoded(timedLines(text, words), language)
        } finally { stream.release() }
    }
    override fun close() = recognizer.release()
}

internal object WhisperNative {
    init { System.loadLibrary("amico_whisper") }
    external fun open(path: String, requestedLanguage: String?): Long
    external fun decode(handle: Long, input: FloatArray, threads: Int): ByteArray?
    external fun cancel(handle: Long)
    external fun close(handle: Long)
}

private class WhisperDecoder(file: File, requestedLanguage: String?) : Decoder {
    private var handle = WhisperNative.open(file.path, requestedLanguage).also { check(it != 0L) }
    private var cancelled = false
    override fun decode(samples: FloatArray): Decoded {
        val bytes = WhisperNative.decode(handle, samples, WHISPER_THREADS) ?: synchronized(this) {
            if (cancelled) throw CancellationException() else error("Whisper decode failed")
        }
        return DataInputStream(bytes.inputStream()).use { reader ->
            fun string() = ByteArray(reader.readInt().also { check(it in 0..1_000_000) }).also(reader::readFully).decodeToString()
            fun time() = reader.readInt() / 100.0
            val lang = string().ifEmpty { null }
            val lines = List(reader.readInt().also { check(it in 0..4096) }) {
                val start = time(); val end = time(); val text = string()
                val tokens = List(reader.readInt().also { check(it in 0..4096) }) {
                    val s = time(); val e = time(); Word(string(), s, e)
                }
                val words = timedWords(tokens, sentencePiece = false)
                    .takeIf { w -> w.none { '\uFFFD' in it.word } }.orEmpty()
                Line(start, end, text, words)
            }
            Decoded(lines.mapNotNull(::withoutWhisperBlankAudio), lang)
        }
    }
    @Synchronized override fun cancel() { cancelled = true; if (handle != 0L) WhisperNative.cancel(handle) }
    @Synchronized override fun close() { WhisperNative.close(handle); handle = 0L }
}
