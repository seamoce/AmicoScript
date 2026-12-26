package org.amicoscript.phase0

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

@RunWith(AndroidJUnit4::class)
class VoiceIdentityNativeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as PhaseApp

    @Test fun pinnedCamPlusReadsIndependentBoundedWindows() {
        assumeTrue(BuildConfig.VOICE_IDENTITY_PROTOTYPE && InstrumentationRegistry.getArguments().getString("identityNative") == "true")
        val root = File(app.noBackupFilesDir, "synthetic-identity-smoke").apply { mkdirs() }
        val models = nativeModels(app)
        val full = 3600L * SAMPLE_RATE
        val turns = listOf(VoiceTurn(0.0, 3.2, "target"), VoiceTurn(25.0, 29.0, "target"),
            VoiceTurn(25.0, 29.0, "overlap"), VoiceTurn(1950.0, 1953.2, "target"), VoiceTurn(3595.0, 3598.2, "target"))
        val labels = SpeakerLabels(voices = listOf("target", "overlap"), turns = turns)
        val ranges = identityExcerpts(labels, "target", full)
        assertEquals(6, ranges.size)
        val clip = syntheticClip(root, "bounded", full, listOf(Tone(0.0, 3.2, 0), Tone(1950.0, 1953.2, 0, 1)))
        try {
            // Third excerpt (near the far end) is silent. It is rejected in native code; two independent windows remain.
            val evidence = measure(instrumentation) { models.identityEvidence(clip, labels, "target") }
            assertNotNull(evidence)
            assertEquals(2, evidence?.windows?.size)
            assertNotNull(evidence?.centroid?.cosine(evidence.centroid))
            assertNull(models.identityEvidence(clip, labels, "overlap"))
            // Existing global separation path still opens and runs the same verified pack.
            val short = syntheticClip(root, "diarization", 10L * SAMPLE_RATE, listOf(Tone(0.5, 3.0, 0), Tone(5.5, 8.0, 1)))
            assertTrue(models.diarize(short, 2).all { it.start >= 0 && it.end > it.start && it.end <= short.duration + 0.1 })
        } finally { root.deleteRecursively() } // only generated fixtures
    }
}

internal fun nativeModels(app: PhaseApp): Models {
    val source = File(app.filesDir, "identity-weights")
    val models = app.models
    val model = models.get(SPEAKER_MODEL)
    models.download(model, {}, {}, {}, source = ModelSource { url, _, read ->
        File(source, url.substringAfterLast('/')).inputStream().use(read)
    })
    return models
}

/** No human speech: independent parameterized tones, with response and noise perturbations. */
internal data class Tone(val start: Double, val end: Double, val speaker: Int, val take: Int = 0,
                         val microphone: Int = 0, val noise: Double = 0.0)

internal fun syntheticClip(root: File, id: String, frames: Long, tones: List<Tone>): Clip {
    val path = File(root, "$id.pcm")
    // Sparse file: write only generated excerpts, including actual sums for overlap cases.
    val spans = tones.map { (it.start * SAMPLE_RATE).toLong() until (it.end * SAMPLE_RATE).toLong() }.sortedBy { it.first }
    val united = mutableListOf<LongRange>()
    for (span in spans) {
        val previous = united.lastOrNull()
        if (previous != null && span.first <= previous.last) united[united.lastIndex] = previous.first..maxOf(previous.last, span.last)
        else united += span
    }
    val random = Random(2718 + tones.sumOf { it.take * 31 + it.speaker })
    RandomAccessFile(path, "rw").use { file ->
        file.setLength(0)
        file.setLength(frames * 2)
        for (span in united) {
            file.seek(span.first * 2)
            for (frame in span) {
                val time = frame.toDouble() / SAMPLE_RATE
                val value = tones.sumOf { tone ->
                    if (time < tone.start || time >= tone.end) 0.0 else {
                        val t = time - tone.start
                        val fundamental = 93.0 + tone.speaker * 47 + tone.take * 2
                        val pulse = 0.6 + 0.35 * sin(2 * PI * (t * (2.1 + tone.take * 0.3)))
                        val phase = 2 * PI * fundamental * t + sin(t * 7) + tone.take
                        val resonance = 440 + tone.speaker * 160
                        val dry = (sin(phase) + 0.4 * sin(2 * phase) + 0.2 * sin(3 * phase)) *
                            (0.55 + 0.45 * sin(2 * PI * resonance * t))
                        val mic = if (tone.microphone == 0) dry else 0.45 * dry + 0.24 * sin(2 * phase - 0.7)
                        0.21 * pulse * mic + tone.noise * (2 * random.nextDouble() - 1)
                    }
                }
                file.writeShort(java.lang.Short.reverseBytes((value * 32767).toInt().coerceIn(-32768, 32767).toShort()).toInt())
            }
        }
    }
    return Clip(id, id, "", frames, 0.0, path.length(), path, path)
}

/** Report counters only. No raw evidence, scores, samples, or transcript text. */
internal fun <T> measure(instrumentation: android.app.Instrumentation, operation: () -> T): T {
    fun rss() = File("/proc/self/status").useLines { rows ->
        rows.first { it.startsWith("VmRSS:") }.trim().split(Regex("\\s+"))[1].toLong() * 1024
    }
    val runtime = Runtime.getRuntime()
    val beginRss = rss()
    var peakRss = beginRss
    var peakHeap = runtime.totalMemory() - runtime.freeMemory()
    val running = AtomicBoolean(true)
    val sampler = Thread {
        while (running.get()) {
            peakRss = maxOf(peakRss, rss())
            peakHeap = maxOf(peakHeap, runtime.totalMemory() - runtime.freeMemory())
            Thread.sleep(25)
        }
    }
    sampler.start()
    val clock = SystemClock.elapsedRealtime()
    try { return operation() } finally {
        val elapsed = SystemClock.elapsedRealtime() - clock
        running.set(false)
        sampler.join()
        instrumentation.sendStatus(2, android.os.Bundle().apply {
            putLong("identityWallMs", elapsed)
            putLong("identityBaselineRssBytes", beginRss)
            putLong("identityPeakRssBytes", peakRss)
            putLong("identityPeakJavaHeapBytes", peakHeap)
        })
    }
}
