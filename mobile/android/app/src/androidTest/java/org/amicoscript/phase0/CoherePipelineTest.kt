package org.amicoscript.phase0

import android.content.Intent
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CancellationException
import kotlin.concurrent.thread
import kotlin.math.abs

/**
 * Opt-in checks with the real weights and public or synthetic audio, never private recordings:
 * put the pinned files, reference.json and WAVs in the debug app's files/[cohereInput] folder. cohereAudio picks another WAV for the service run.
 */
@RunWith(AndroidJUnit4::class)
class CoherePipelineTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext.applicationContext as PhaseApp
    private val source by lazy { File(app.filesDir, requireNotNull(InstrumentationRegistry.getArguments().getString("cohereInput"))) }
    private val model get() = app.models.get("cohere-transcribe-2-nano-q4")

    @Before fun installVerifiedPack() {
        assumeTrue("supply cohereInput", !InstrumentationRegistry.getArguments().getString("cohereInput").isNullOrBlank())
        app.models.installLocal(model) { url -> File(source, url.substringAfter("/resolve/${model.commit}/")) }
        assertTrue(app.models.ready(model))
    }

    private fun samples(name: String): FloatArray {
        val clip = app.clips.import(name) { File(source, name).inputStream() }
        return PcmSource(clip).use { it.read(Window(0.0, clip.duration, 0.0, clip.duration)) }
    }

    @Test fun matchesTheReferenceTextAndWordTimes() {
        val report = JSONArray()
        app.models.load(model).use { decoder ->
            for (case in JSONArray(File(source, "reference.json").readText()).list { it }) {
                val audio = samples(case.getString("wav"))
                val started = SystemClock.elapsedRealtime()
                val decoded = decoder.decode(audio)
                val millis = SystemClock.elapsedRealtime() - started
                val words = decoded.lines.flatMap(Line::words)
                val expected = case.getJSONArray("words").list { it }
                val sameWords = words.map(Word::word) == expected.map { it.getString("text") }
                val drift = if (!sameWords) null else words.zip(expected).maxOfOrNull { (a, b) ->
                    maxOf(abs(a.start - b.getDouble("start")), abs(a.end - b.getDouble("end")))
                } ?: 0.0
                report.put(JSONObject().put("wav", case.getString("wav")).put("sameText", decoded.lines.joinToString(" ") { it.text } == case.getString("text"))
                    .put("words", words.size).put("maxDriftSeconds", drift ?: JSONObject.NULL).put("milliseconds", millis)
                    .put("lines", JSONArray(decoded.lines.map(Line::json))))
            }
            // Shorter than one frame, then shorter than one label row.
            assertTrue(decoder.decode(FloatArray(100) { .1f }).lines.isEmpty())
            for (size in listOf(400, 1700)) decoder.decode(FloatArray(size) { (it % 7) * .01f })
        }
        File(source, "report.json").writeText(report.toString(1))
        for (case in report.list { it }) {
            assertTrue(case.getString("wav"), case.getBoolean("sameText"))
            assertTrue(case.getString("wav"), case.getDouble("maxDriftSeconds") <= .05)
        }
    }

    @Test fun cancelStopsTheNativeCall() {
        val audio = samples("mix-1.wav")
        val decoder = app.models.load(model)
        decoder.use {
            thread { SystemClock.sleep(150); decoder.cancel() }
            val started = SystemClock.elapsedRealtime()
            assertThrows(CancellationException::class.java) { decoder.decode(audio) }
            assertTrue(SystemClock.elapsedRealtime() - started < 1500)
        }
    }

    @Test fun pausedTranscriptionResumesToTheSameTextThroughTheService() {
        val name = InstrumentationRegistry.getArguments().getString("cohereAudio") ?: "switch.wav"
        val clip = app.clips.import(name) { File(source, name).inputStream() }
        val activity = instrumentation.startActivitySync(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        // The same audio imported again keeps its clip and earlier runs.
        val known = app.journal.runsFor(clip.id).map { it.id }.toMutableSet()
        fun newRun() = app.journal.runsFor(clip.id).firstOrNull { it.id !in known }
        fun service(run: String? = null) = instrumentation.runOnMainSync {
            val id = requireNotNull(app.claimTranscription(clip.id, model.id, run))
            app.serviceStart(TranscribeService::class.java, id, AppError.TranscriptionStart) {
                putExtra("clip", clip.id); putExtra("model", model.id); run?.let { putExtra("run", it) }
            }
        }
        fun wait(what: String, condition: () -> Boolean) {
            val started = SystemClock.elapsedRealtime()
            while (!condition()) { check(elapsed(started) < 300) { "$what: ${app.notices.value}" }; SystemClock.sleep(20) }
        }
        try {
            instrumentation.waitForIdleSync()
            service()
            wait("whole run") { app.transcription.value == null }
            val whole = requireNotNull(newRun()) { "${app.notices.value}" }.also { known.add(it.id) }
            assertTrue("${app.notices.value}", whole.done)
            service()
            wait("first checkpoint") { (newRun()?.cursor ?: 0) >= 1 }
            val partial = requireNotNull(newRun())
            instrumentation.runOnMainSync {
                app.startService(Intent(app, TranscribeService::class.java).setAction(PAUSE).putExtra(EXTRA_TOKEN, app.transcription.value?.id))
            }
            wait("pause") { app.transcription.value == null }
            val paused = requireNotNull(app.journal.run(partial.id))
            assertFalse("Paused too late to test resume", paused.done)
            service(paused.id)
            wait("resume") { app.transcription.value == null }
            assertTrue(requireNotNull(app.journal.run(paused.id)).done)
            val lines = app.journal.lines(whole.id)
            assertEquals(lines, app.journal.lines(paused.id))
            assertTrue(lines.size > 5 && lines.all { it.words.isNotEmpty() && it.end > it.start && it.end <= clip.duration })
            assertTrue(lines.zipWithNext().all { (a, b) -> a.start <= b.start })
            val health = app.journal.attempts(whole.id).first()
            File(source, "${name.substringBefore('.')}.service.json").writeText(JSONObject().put("pausedAtWindow", paused.cursor).put("audioSeconds", clip.duration)
                .put("wallSeconds", health.getDouble("wallSeconds")).put("loadSeconds", health.getDouble("loadSeconds"))
                .put("peakRssBytes", health.getJSONObject("health").get("peakRssBytes")).put("lines", JSONArray(lines.map(Line::json)))
                .put("srt", TranscriptFormat.SRT.render(lines, includeTimes = true, title = name)).toString(1))
        } finally { instrumentation.runOnMainSync { activity.finish() } }
    }
}
