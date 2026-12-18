package org.amicoscript.phase0

import android.os.Build
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.k2fsa.sherpa.onnx.FastClusteringConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarization
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarizationConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationPyannoteModelConfig
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/**
 * Measurement spike for post-transcription speaker diarization; not app code or UI.
 * sherpa-onnx OfflineSpeakerDiarization = pyannote segmentation 3.0 + a speaker embedding extractor + agglomerative clustering.
 *
 * Copy the models and 16 kHz mono PCM16 WAVs (and optional NAME.transcript.json) into the debug app's private
 * files/diarization folder, e.g. `adb push x /data/local/tmp/ && adb shell run-as org.amicoscript.debug cp /data/local/tmp/x files/diarization/`,
 * then run for example:
 *   ./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=org.amicoscript.phase0.SpeakerDiarizationSpikeTest \
 *     -Pandroid.testInstrumentationRunnerArguments.diarizationInputs=a.wav,b.wav
 * Optional arguments: diarizationEmbedding (file name), diarizationClusters (-1 = by threshold), diarizationThreshold, diarizationThreads.
 * Writes NAME.TAG.diarization.json next to each input. Nothing leaves the device.
 */
@RunWith(AndroidJUnit4::class)
class SpeakerDiarizationSpikeTest {
    private val arguments = InstrumentationRegistry.getArguments()

    @Test fun assignsEachSegmentTheSpeakerWithMostOverlap() {
        val turns = listOf(Turn(0.0, 4.0, 0), Turn(3.5, 9.0, 1), Turn(9.5, 12.0, 0))
        val picks = assign(listOf(0.5 to 3.9, 3.0 to 6.0, 8.8 to 10.0, 12.5 to 13.0), turns)
        assertEquals(listOf(0, 1, 0, null), picks.map { it.first })
        assertEquals(0.5 / 1.2, picks[2].second, 1e-9) // 0.5 s of speaker 0 beats 0.2 s of speaker 1
    }

    @Test fun diarizeRequestedFiles() {
        val inputs = arguments.getString("diarizationInputs")?.split(',')?.filter { it.isNotBlank() }.orEmpty()
        assumeTrue("no diarizationInputs argument", inputs.isNotEmpty())
        val folder = File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "diarization")
        val embedding = arguments.getString("diarizationEmbedding") ?: "wespeaker_en_voxceleb_resnet34_LM.onnx"
        val segmentation = arguments.getString("diarizationSegmentation") ?: "seg-model.onnx"
        val clusters = arguments.getString("diarizationClusters")?.toInt() ?: -1
        val threshold = arguments.getString("diarizationThreshold")?.toFloat() ?: 0.5f
        val threads = arguments.getString("diarizationThreads")?.toInt() ?: 4
        val tag = embedding.substringBeforeLast('.') + (if (segmentation == "seg-model.onnx") "" else "-" + segmentation.substringBeforeLast('.')) +
            (if (clusters > 0) "-k$clusters" else "-t$threshold") + (if (threads == 4) "" else "-j$threads")
        for (name in inputs) {
            val audio = File(folder, name)
            val stem = name.substringBeforeLast('.')
            val sampler = RssSampler().also { it.start() }
            val baseline = sampler.current()
            var start = SystemClock.elapsedRealtimeNanos()
            val diarizer = OfflineSpeakerDiarization(null, OfflineSpeakerDiarizationConfig(
                segmentation = OfflineSpeakerSegmentationModelConfig(
                    pyannote = OfflineSpeakerSegmentationPyannoteModelConfig(File(folder, segmentation).path),
                    numThreads = threads, debug = false, provider = "cpu"),
                embedding = SpeakerEmbeddingExtractorConfig(File(folder, embedding).path, threads, false, "cpu"),
                clustering = FastClusteringConfig(numClusters = clusters, threshold = threshold),
            ))
            val loadSeconds = seconds(start)
            start = SystemClock.elapsedRealtimeNanos()
            val samples = readWav(audio)
            val readSeconds = seconds(start)
            start = SystemClock.elapsedRealtimeNanos()
            val result = diarizer.process(samples)
            val diarizeSeconds = seconds(start)
            val peak = sampler.stop()
            diarizer.release()
            val audioSeconds = samples.size / 16_000.0
            val turns = result.map { Turn(it.start.toDouble(), it.end.toDouble(), it.speaker) }.sortedBy { it.start }
            val report = JSONObject()
                .put("input", name).put("inputSHA256", sha256(audio)).put("audioSeconds", audioSeconds)
                .put("device", "${Build.MANUFACTURER} ${Build.MODEL} (${Build.HARDWARE}), Android ${Build.VERSION.RELEASE}")
                .put("emulator", Build.HARDWARE.contains("ranchu") || Build.PRODUCT.contains("sdk"))
                .put("package", "sherpa-onnx 2.0.4 AAR").put("segmentation", segmentation).put("embedding", embedding)
                .put("modelBytes", File(folder, segmentation).length() + File(folder, embedding).length())
                .put("numClusters", clusters).put("threshold", threshold.toDouble()).put("threads", threads)
                .put("loadSeconds", loadSeconds).put("readSeconds", readSeconds).put("diarizeWallSeconds", diarizeSeconds)
                .put("realTimeFactor", diarizeSeconds / audioSeconds)
                .put("baselineRssBytes", baseline).put("peakRssBytes", peak).put("peakJavaHeapBytes", sampler.peakHeap)
                .put("speakers", JSONArray(turns.map { "S${it.speaker}" }.distinct().sorted()))
                .put("turns", JSONArray(turns.map { JSONObject().put("start", it.start).put("end", it.end).put("speaker", "S${it.speaker}") }))
            val transcript = File(folder, "$stem.transcript.json")
            if (transcript.exists()) {
                val segments = JSONObject(transcript.readText()).getJSONArray("segments")
                val spans = (0 until segments.length()).map { segments.getJSONObject(it).run { getDouble("start") to getDouble("end") } }
                val labeled = JSONArray()
                assign(spans, turns).forEachIndexed { index, (speaker, coverage) ->
                    val segment = segments.getJSONObject(index)
                    labeled.put(JSONObject().put("start", segment.getDouble("start")).put("end", segment.getDouble("end"))
                        .put("text", segment.optString("text")).put("speaker", speaker?.let { "S$it" } ?: JSONObject.NULL)
                        .put("coverage", coverage))
                }
                report.put("segments", labeled)
            }
            File(folder, "$stem.$tag.diarization.json").writeText(report.toString(1))
            println("DiarizationSpike $name $tag: ${turns.map { it.speaker }.distinct().size} speakers, load $loadSeconds s, diarize $diarizeSeconds s, peak RSS $peak")
        }
    }

    data class Turn(val start: Double, val end: Double, val speaker: Int)

    companion object {
        /** Speaker with the most overlap in time per span, and its share of the span; ties go to the earlier speaker. */
        fun assign(spans: List<Pair<Double, Double>>, turns: List<Turn>): List<Pair<Int?, Double>> {
            val sorted = turns.sortedBy { it.start }
            val order = sorted.map { it.speaker }.distinct().withIndex().associate { (index, speaker) -> speaker to index }
            return spans.map { (start, end) ->
                val overlap = HashMap<Int, Double>()
                for (turn in sorted) {
                    if (turn.start >= end) break
                    val shared = minOf(end, turn.end) - maxOf(start, turn.start)
                    if (shared > 0) overlap.merge(turn.speaker, shared, Double::plus)
                }
                val best = overlap.entries.maxWithOrNull(compareBy<Map.Entry<Int, Double>> { it.value }.thenByDescending { order[it.key] })
                if (best == null) null to 0.0 else best.key to (if (end > start) minOf(1.0, best.value / (end - start)) else 0.0)
            }
        }

        private fun seconds(start: Long) = (SystemClock.elapsedRealtimeNanos() - start) / 1e9

        /** 16 kHz mono PCM16 WAV. */
        fun readWav(file: File): FloatArray = RandomAccessFile(file, "r").use { wav -> readPcm(wav) }

        private fun readPcm(wav: RandomAccessFile): FloatArray {
            val header = ByteArray(12).also { wav.readFully(it) }
            check(String(header, 0, 4) == "RIFF" && String(header, 8, 4) == "WAVE") { "not a WAV file" }
            while (true) {
                val chunk = ByteArray(8).also { wav.readFully(it) }
                val size = ByteBuffer.wrap(chunk, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xffffffffL
                val id = String(chunk, 0, 4)
                if (id == "fmt ") {
                    val format = ByteArray(size.toInt()).also { wav.readFully(it) }
                    val fields = ByteBuffer.wrap(format).order(ByteOrder.LITTLE_ENDIAN)
                    check(fields.getShort(2).toInt() == 1 && fields.getInt(4) == 16_000 && fields.getShort(14).toInt() == 16) {
                        "expected 16 kHz mono PCM16"
                    }
                } else if (id == "data") {
                    // Chunked, so the only whole-file allocation is the FloatArray sherpa's Kotlin API requires.
                    val samples = FloatArray((size / 2).toInt())
                    val buffer = ByteArray(1 shl 20)
                    var written = 0
                    while (written < samples.size) {
                        val bytes = minOf(buffer.size, (samples.size - written) * 2)
                        wav.readFully(buffer, 0, bytes)
                        val pcm = ByteBuffer.wrap(buffer, 0, bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                        while (pcm.hasRemaining()) samples[written++] = pcm.get() / 32768f
                    }
                    return samples
                } else wav.seek(wav.filePointer + size + (size and 1))
            }
        }

        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(1 shl 20)
                while (true) { val read = input.read(buffer); if (read < 0) break; digest.update(buffer, 0, read) }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }

    /** Samples VmRSS from /proc every 100 ms. RSS counts shared resident pages in full; it is not PSS. */
    private class RssSampler {
        @Volatile private var running = true
        @Volatile var peak = 0L
        @Volatile var peakHeap = 0L
        private val thread = Thread {
            while (running) { sample(); Thread.sleep(100) }
        }

        fun current(): Long = File("/proc/self/status").readLines().first { it.startsWith("VmRSS:") }
            .split(Regex("\\s+"))[1].toLong() * 1024

        fun start() { sample(); thread.start() }
        fun stop(): Long { running = false; thread.join(); sample(); return peak }
        private fun sample() {
            peak = maxOf(peak, current())
            val runtime = Runtime.getRuntime()
            peakHeap = maxOf(peakHeap, runtime.totalMemory() - runtime.freeMemory())
        }
    }
}
