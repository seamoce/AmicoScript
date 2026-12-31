package org.amicoscript.phase0

import java.io.DataInputStream
import java.io.File
import java.util.concurrent.CancellationException

internal object TinyNative {
    init { System.loadLibrary("amico_tiny") }
    external fun open(recognizer: String, voice: String, language: String, threads: Int, requestedLanguage: String?): Long
    external fun decode(handle: Long, input: FloatArray): ByteArray?
    external fun cancel(handle: Long)
    external fun close(handle: Long)
}

/** TinyASR reads one language at a time: tinyasr_window.h picks it phrase by phrase, unless the user chose one. */
internal class TinyDecoder(files: List<File>, threads: Int, requestedLanguage: String?) : Decoder {
    private var handle = files.let { (recognizer, voice, language) ->
        TinyNative.open(recognizer.path, voice.path, language.path, threads, requestedLanguage)
    }.also { check(it != 0L) }
    @Volatile private var cancelled = false

    override fun decode(samples: FloatArray): Decoded =
        tinyDecoded(TinyNative.decode(handle, samples) ?: if (cancelled) throw CancellationException() else error("TinyASR decode failed"))

    @Synchronized override fun cancel() { cancelled = true; if (handle != 0L) TinyNative.cancel(handle) }
    @Synchronized override fun close() { if (handle != 0L) { TinyNative.close(handle); handle = 0L } }
}

internal fun tinyDecoded(bytes: ByteArray): Decoded = DataInputStream(bytes.inputStream()).use { reader ->
    fun string() = ByteArray(reader.readInt().also { check(it in 0..1_000_000) }).also(reader::readFully).decodeToString()
    val language = string().ifEmpty { null }
    reader.readInt() // stretches read again, for benchmarks
    val words = List(reader.readInt().also { check(it in 0..4096) }) {
        val start = reader.readInt() / 1000.0
        val end = reader.readInt() / 1000.0
        Word(string().trim(), start, maxOf(start, end))
    }.filter { it.word.isNotEmpty() }
    val seconds = reader.readInt() / 1000.0
    val unknown = List(reader.readInt().also { check(it in 0..4096) }) {
        string() to ForeignVoice(reader.readInt() / 1000.0, reader.readInt() / 1000.0)
    }.toMap()
    Decoded(if (words.isEmpty()) emptyList() else spokenLines(words.joinToString(" ") { it.word }, words), language,
        HeardVoice(seconds, unknown).takeIf { seconds > 0 })
}
