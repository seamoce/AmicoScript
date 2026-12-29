package org.amicoscript.phase0

import java.io.DataInputStream
import java.io.File
import java.util.concurrent.CancellationException

internal const val WHISPER_BASE_MODEL_ID = "whisper-base-q5_1"

internal enum class WhisperBackend(val reportName: String) {
    Generic("armv8-a"), Dotprod("armv8-a+dotprod");

    companion object {
        fun forResume(recorded: String?): WhisperBackend =
            if (recorded == null) Generic else entries.single { it.reportName == recorded }
    }
}

/** A pinned run must not change kernels between committed windows. */
internal fun chooseWhisperBackend(
    modelId: String, pinned: WhisperBackend?, supportsDotprod: () -> Boolean, loadDotprod: () -> Boolean,
): WhisperBackend {
    if (pinned == WhisperBackend.Generic || modelId != WHISPER_BASE_MODEL_ID) {
        check(pinned != WhisperBackend.Dotprod)
        return WhisperBackend.Generic
    }
    if (supportsDotprod() && loadDotprod()) return WhisperBackend.Dotprod
    check(pinned != WhisperBackend.Dotprod) { "Whisper backend used by this run is no longer available" }
    return WhisperBackend.Generic
}

private interface WhisperBindings {
    fun open(path: String, requestedLanguage: String?): Long
    fun decode(handle: Long, input: FloatArray, threads: Int): ByteArray?
    fun cancel(handle: Long)
    fun close(handle: Long)
}

private object WhisperCpu {
    val dotprod = try {
        System.loadLibrary("amico_whisper_caps")
        hasDotprod()
    } catch (_: LinkageError) { false }

    private external fun hasDotprod(): Boolean
}

private object WhisperNative : WhisperBindings {
    init { System.loadLibrary("amico_whisper") }
    external override fun open(path: String, requestedLanguage: String?): Long
    external override fun decode(handle: Long, input: FloatArray, threads: Int): ByteArray?
    external override fun cancel(handle: Long)
    external override fun close(handle: Long)
}

// Only initialize this object after the generic capability probe succeeds.
private object WhisperDotNative : WhisperBindings {
    val loaded = try {
        System.loadLibrary("amico_whisper_dot")
        true
    } catch (_: LinkageError) { false }

    external override fun open(path: String, requestedLanguage: String?): Long
    external override fun decode(handle: Long, input: FloatArray, threads: Int): ByteArray?
    external override fun cancel(handle: Long)
    external override fun close(handle: Long)
}

internal class WhisperDecoder private constructor(
    val backend: WhisperBackend, private val native: WhisperBindings, private var handle: Long,
) : Decoder {
    private var cancelled = false
    val threads = THREADS

    companion object {
        // Whisper keeps gaining past 4 threads on Redmi 10. Leave two cores for the phone.
        private val THREADS = (Runtime.getRuntime().availableProcessors() - 2).coerceIn(4, 6)

        fun open(file: File, modelId: String, requestedLanguage: String?, pinned: WhisperBackend?): WhisperDecoder {
            val preferred = chooseWhisperBackend(modelId, pinned, { WhisperCpu.dotprod }, { WhisperDotNative.loaded })
            if (preferred == WhisperBackend.Dotprod) {
                val handle = try {
                    WhisperDotNative.open(file.path, requestedLanguage)
                } catch (failure: LinkageError) {
                    if (pinned != null) throw failure
                    0L
                }
                if (handle != 0L) return WhisperDecoder(preferred, WhisperDotNative, handle)
                check(pinned == null) { "Cannot reopen this run's Whisper backend" }
            }
            val handle = WhisperNative.open(file.path, requestedLanguage).also { check(it != 0L) }
            return WhisperDecoder(WhisperBackend.Generic, WhisperNative, handle)
        }
    }

    override fun decode(samples: FloatArray): Decoded {
        val bytes = native.decode(handle, samples, threads) ?: synchronized(this) {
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

    @Synchronized override fun cancel() { cancelled = true; if (handle != 0L) native.cancel(handle) }
    @Synchronized override fun close() { if (handle != 0L) { native.close(handle); handle = 0L } }
}
