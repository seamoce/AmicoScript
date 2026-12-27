package org.amicoscript.phase0

import org.json.JSONObject
import java.io.File
import java.util.concurrent.CancellationException

internal object CohereNative {
    init { System.loadLibrary("amico_cohere") }
    external fun open(encoder: String, decoder: String, threads: Int): Long
    external fun decode(handle: Long, features: FloatArray, prompt: IntArray): IntArray?
    external fun labelScores(handle: Long, classes: IntArray): FloatArray
    external fun boundaryLogits(handle: Long): FloatArray
    external fun cancel(handle: Long)
    external fun close(handle: Long)
}

/** ▁ <|startofcontext|> <|startoftranscript|> <|pnc|> <|verbatim|> <|unklang|>, from the pinned tokenizer: detect the language per window. */
private val PROMPT = intArrayOf(13764, 7, 4, 5, 221, 21)

internal class CohereDecoder(dir: File, threads: Int) : Decoder {
    private val text: CohereText
    private val labels: CohereLabels
    private var handle: Long
    @Volatile private var cancelled = false

    init {
        val spoken = JSONObject(File(dir, "tokenizer.json").readText())
        text = CohereText(spoken.vocabulary(), spoken.getJSONArray("added_tokens").list { it.getInt("id") }.toSet())
        val timing = JSONObject(File(dir, "alignment_tokenizer/tokenizer.json").readText())
        val merges = timing.getJSONObject("model").getJSONArray("merges")
        labels = CohereLabels(timing.vocabulary(), List(merges.length()) { i -> merges.getJSONArray(i).let { it.getString(0) to it.getString(1) } })
        handle = CohereNative.open(File(dir, "onnx/encoder_model_q4.onnx").path, File(dir, "onnx/decoder_model_merged_q4.onnx").path, threads)
        check(handle != 0L)
    }

    private fun JSONObject.vocabulary() = getJSONObject("model").getJSONObject("vocab").let { v -> v.keys().asSequence().associateWith(v::getInt) }

    override fun decode(samples: FloatArray): Decoded {
        val frames = CohereMel.frames(samples.size)
        if (frames < 2) return Decoded(emptyList()) // under 20 ms
        val features = CohereMel.features(samples)
        val ids = CohereNative.decode(handle, features, PROMPT) ?: if (cancelled) throw CancellationException() else error("Cohere decode failed")
        val transcript = text.decode(ids)
        if (transcript.isEmpty()) return Decoded(emptyList())
        val words = labeledWords(transcript, labels::encode)
        val timed = if (words.isEmpty()) null else {
            val classes = (words.flatMap { it.labels } + labels.blank).distinct().toIntArray()
            val columns = classes.withIndex().associate { (column, label) -> label to column }
            val scores = CohereNative.labelScores(handle, classes)
            alignWords(words, frames, labels.blank, { row, label -> scores[row * classes.size + columns.getValue(label)] }, CohereNative.boundaryLogits(handle))
        }
        // Text the audio is too short to align keeps the window's own extent, not invented word times.
        return Decoded(if (timed == null) listOf(Line(0.0, frames / 100.0, transcript)) else spokenLines(transcript, timed))
    }

    @Synchronized override fun cancel() { cancelled = true; if (handle != 0L) CohereNative.cancel(handle) }
    @Synchronized override fun close() { CohereNative.close(handle); handle = 0L }
}
