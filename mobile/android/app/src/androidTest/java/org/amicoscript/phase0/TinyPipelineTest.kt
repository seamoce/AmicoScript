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

/**
 * Opt-in checks with the real weights and public or synthetic audio, never private recordings:
 * put the pinned files, reference.json and WAVs in the debug app's files/[tinyInput] folder. tinyAudio picks another WAV for the service run.
 */
@RunWith(AndroidJUnit4::class)
class TinyPipelineTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext.applicationContext as PhaseApp
    private val source by lazy { File(app.filesDir, requireNotNull(InstrumentationRegistry.getArguments().getString("tinyInput"))) }
    private val model get() = app.models.get("tinyasr-en-es-it-pt")

    @Before fun installVerifiedPack() {
        assumeTrue("supply tinyInput", !InstrumentationRegistry.getArguments().getString("tinyInput").isNullOrBlank())
        app.models.installLocal(model) { url -> File(source, url.substringAfter("/resolve/${model.commit}/")) }
        assertTrue(app.models.ready(model))
    }

    private fun samples(name: String): FloatArray {
        val clip = app.clips.import(name) { File(source, name).inputStream() }
        return PcmSource(clip).use { it.read(Window(0.0, clip.duration, 0.0, clip.duration)) }
    }

    /** reference.json holds the words the same window code gives on the Mac. */
    @Test fun matchesTheMacTextAndWordTimes() {
        app.models.load(model).use { decoder ->
            for (case in JSONArray(File(source, "reference.json").readText()).list { it }) {
                val name = case.getString("wav")
                val words = decoder.decode(samples(name)).lines.flatMap(Line::words)
                val expected = case.getJSONArray("words").list { it }
                assertEquals(name, expected.map { it.getString("text") }, words.map(Word::word))
                words.zip(expected).forEach { (a, b) ->
                    assertEquals(name, b.getDouble("start"), a.start, .05)
                    assertEquals(name, b.getDouble("end"), a.end, .05)
                }
            }
            for (size in listOf(0, 1, 100, 400, 1700)) decoder.decode(FloatArray(size) { (it % 7) * .01f })
        }
    }

    @Test fun aChosenLanguageIsTheOnlyOneUsed() {
        app.models.load(model, "it").use { assertEquals("it", it.decode(samples("mix-1.wav")).language) }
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
        val name = InstrumentationRegistry.getArguments().getString("tinyAudio") ?: "switch.wav"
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
