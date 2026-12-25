package org.amicoscript.phase0

import android.content.Intent
import android.os.Debug
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class SpeakerPipelineTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as PhaseApp

    @Test fun correctionsAndReopenPreserveNamesAndManualAssignments() {
        val file = File.createTempFile("speakers", ".sqlite", app.cacheDir)
        try {
            lateinit var run: Run
            lateinit var saved: SpeakerLabels
            Journal(file).use { journal ->
                run = journal.create("clip", 12.0, "test", "pin")
                run = Runner(journal).next(run, { FloatArray(1) }, {
                    Decoded(listOf(Line(0.0, 3.0, "First"), Line(4.0, 8.0, "Answer")))
                }, {})
                journal.savePeople("clip", listOf("Ada"))
                val turns = listOf(VoiceTurn(0.0, 4.0, "a"), VoiceTurn(4.0, 9.0, "b"))
                val first = journal.lines(run.id).first()
                val initial = journal.applySpeakerTurns(run, turns, journal.people("clip"))
                saved = initial.name(initial.voices[1], "Ada Rossi").reassign(first, initial.voices[1]).copy(confirmed = true)
                journal.saveSpeakers(run.id, saved)
                journal.correct(run.id, first.id, "Corrected")
            }
            Journal(file).use { journal ->
                assertEquals(saved, journal.speakers(run.id))
                assertEquals(listOf("Ada"), journal.people("clip"))
                val lines = journal.lines(run.id)
                assertEquals("Corrected", lines.first().text)
                val names = saved.assignments.mapValues { saved.displayName(app, it.value) }
                for (format in TranscriptFormat.entries) {
                    val exported = format.render(lines, includeTimes = true, title = "Local interview", speakers = names)
                    assertTrue(exported.contains("Ada Rossi") && exported.contains("Corrected"))
                }
                journal.removeClip("clip")
                assertNull(journal.people("clip"))
                assertNull(journal.speakers(run.id))
            }
        } finally { file.delete() }
    }

    /** Opt-in public VoxConverse check through the real import, verified pack install, foreground service, and journal. */
    @Test fun publicVoxConverseThroughService() {
        val args = InstrumentationRegistry.getArguments()
        val input = args.getString("speakerPipelineInput")
        assumeTrue("supply speakerPipelineInput", !input.isNullOrBlank())
        val asrID = args.getString("speakerPipelineAsr") ?: "parakeet-v3-int8"
        val source = File(app.filesDir, "speaker-validation")
        val audio = File(source, requireNotNull(input))
        check(audio.isFile && audio.name == input)
        val asr = app.models.get(asrID)
        for (model in listOf(asr, app.models.get(SPEAKER_MODEL))) {
            app.models.download(model, {}, {}, {}, source = ModelSource { url, _, read ->
                File(source, url.substringAfterLast('/')).inputStream().use(read)
            })
        }
        val clip = app.clips.import(audio.name) { audio.inputStream() }
        app.journal.savePeople(clip.id, listOf("Guest"))
        val activity = instrumentation.startActivitySync(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            instrumentation.waitForIdleSync()
            val clock = SystemClock.elapsedRealtime()
            instrumentation.runOnMainSync {
                app.serviceStart(TranscribeService::class.java, "asr", app.getString(R.string.loading_model)) {
                    putExtra("clip", clip.id); putExtra("model", asr.id)
                }
            }
            val speakerMessage = app.getString(R.string.speaker_separating)
            var started = 0L
            var maxRss = 0L
            var maxHeap = 0L
            while (app.operation.value != null && elapsed(clock) < 3600) {
                if (app.operation.value?.message == speakerMessage || started > 0) {
                    if (started == 0L) started = SystemClock.elapsedRealtime()
                    val status = File("/proc/self/status").useLines { rows -> rows.first { it.startsWith("VmRSS:") } }
                    maxRss = maxOf(maxRss, status.trim().split(Regex("\\s+"))[1].toLong() * 1024)
                    val runtime = Runtime.getRuntime()
                    maxHeap = maxOf(maxHeap, runtime.totalMemory() - runtime.freeMemory())
                }
                SystemClock.sleep(100)
            }
            check(app.operation.value == null) { "Service did not finish" }
            val wall = elapsed(clock)
            val duration = elapsed(started)
            val run = requireNotNull(app.journal.runsFor(clip.id).firstOrNull())
            assertTrue(run.done)
            val labels = requireNotNull(app.journal.speakers(run.id)) { "Missing speaker result: ${app.notices.value}" }
            val report = JSONObject().put("audioSeconds", clip.duration).put("wallSeconds", wall)
                .put("diarizeWallSeconds", duration).put("peakRssBytes", maxRss).put("peakJavaHeapBytes", maxHeap)
                .put("javaHeapLimitBytes", Runtime.getRuntime().maxMemory()).put("pssAfterKb", Debug.getPss())
                .put("speakers", JSONArray(labels.voices))
                .put("turns", JSONArray(labels.turns.map { JSONObject().put("start", it.start).put("end", it.end).put("speaker", it.voice) }))
                .put("segments", JSONArray(app.journal.lines(run.id).map { line ->
                    line.json().put("speaker", labels.assignments[line.id] ?: JSONObject.NULL)
                }))
            File(source, "${audio.nameWithoutExtension}.app.diarization.json").writeText(report.toString(1))
            assertEquals(2, labels.voices.size)
            assertTrue(started > 0)
        } finally { instrumentation.runOnMainSync { activity.finish() } }
    }
}
