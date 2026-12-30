package org.amicoscript.phase0

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.io.File
import java.nio.ByteBuffer
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class ExampleRecordingTest {
    @get:Rule val folder = TemporaryFolder()
    private val assets = File("src/main/assets")
    private fun examples() = ExampleAsset.read(File(assets, EXAMPLE_MANIFEST).readText())

    @Test fun bothLanguagesHaveOrderedLinesAndWordsInsideTheirOwnAudioFile() {
        val all = examples() // The production parser checks line order, word order, bounds, text, speakers and credit.
        assertEquals(setOf("en", "it"), all.keys)
        assertEquals(2, all.values.map(ExampleAsset::audio).toSet().size)
        for (example in all.values) {
            val duration = movieDuration(File(assets, example.audio))
            assertTrue(duration in 30.0..45.0)
            example.checkDuration(duration)
            assertTrue(canZoom(duration))
        }
    }

    @Test fun bothExamplesHaveDistinctSpeakerIdsThatCanBeBackedUp() {
        val all = examples()
        val voices = all.values.flatMap { it.speakers.voices }
        assertEquals(4, voices.toSet().size)
        voices.forEach { assertEquals(it, UUID.fromString(it).toString()) }
        val manifest = File(assets, EXAMPLE_MANIFEST).readText()
        assertThrows(IllegalArgumentException::class.java) { ExampleAsset.read(manifest.replace(voices.first(), "a")) }
    }

    @Test fun onlyFreshInstallsQualifyAndDecliningSurvivesReopening() {
        assertTrue(isNewExampleInstall(12, 12, welcomed = false))
        assertFalse(isNewExampleInstall(12, 12, welcomed = true))
        assertFalse(isNewExampleInstall(12, 13, welcomed = false))
        val db = folder.newFile("jobs.sqlite")
        Journal(db).use { journal ->
            journal.initializeExampleOffer(eligible = true)
            assertEquals(ExampleOffer.Offered, journal.exampleOffer())
        }
        Journal(db).use { journal ->
            journal.initializeExampleOffer(eligible = false)
            assertEquals(ExampleOffer.Offered, journal.exampleOffer())
            assertTrue(journal.declineExample())
        }
        Journal(db).use { journal ->
            journal.initializeExampleOffer(eligible = true)
            assertEquals(ExampleOffer.Declined, journal.exampleOffer())
        }
    }

    @Test fun exampleHasACompleteEditableRunButNoTranscriptionMeasurementsOrInvite() {
        val asset = examples().getValue("en")
        val file = folder.newFile("unused")
        val clip = Clip(EXAMPLE_CLIP, "example.m4a", "", (asset.duration * SAMPLE_RATE).toLong(), 0.0, 0, file, file)
        val model = File(assets, "models.json").readText().let { org.json.JSONArray(it).list(::Model).first { !it.speakers } }
        Journal(folder.newFile("jobs.sqlite")).use { journal ->
            journal.initializeExampleOffer(eligible = true)
            val real = journal.create("another-clip", 30.0, model.id, model.revision)
            journal.acceptExample(clip, asset)
            val run = journal.runsFor(clip.id).single()
            assertTrue(run.done && run.isExample)
            assertEquals(asset.lines, journal.lines(run.id))
            assertEquals(asset.speakers, journal.speakers(run.id))
            assertEquals(0.0, run.processingSeconds, 0.0)
            assertTrue(journal.attempts(run.id).isEmpty())
            assertEquals(real, journal.latestTranscriptionRun())
            assertNull(journal.transcriptionPace(model))
            assertFalse(showModelInvite(run, 1, hasSpeech = true, models = listOf(model.id), answered = false))
            journal.correct(run.id, 0, "A small correction")
            assertEquals("A small correction", journal.lines(run.id).first().text)
            assertTrue(journal.lines(run.id).first().words.isEmpty())
            val again = journal.create(clip.id, clip.duration, model.id, model.revision)
            val runner = Runner(journal)
            val decoded = Decoded(listOf(Line(1.0, 3.0, "Retried transcription")))
            val partial = runner.next(again, { FloatArray(1) }, { decoded }, {}, { WindowConditions(visible = true) })
            val complete = runner.next(partial, { FloatArray(1) }, { Decoded(emptyList()) }, {}, { WindowConditions(visible = true) })
            assertTrue(complete.done && !complete.isExample)
            assertTrue(journal.lines(complete.id).isNotEmpty())
            assertEquals(complete, journal.latestTranscriptionRun())
            assertNull(journal.transcriptionPace(model))
            journal.removeClip(clip.id)
            assertEquals(ExampleOffer.Accepted, journal.exampleOffer())
        }
    }

    /** Read MP4's movie header so this JVM test checks the actual file without a media codec or ffprobe. */
    private fun movieDuration(file: File): Double {
        val header = ByteBuffer.wrap(file.readBytes()).box("moov").box("mvhd")
        val version = header.get().toInt()
        require(version == 0 || version == 1)
        header.position(if (version == 0) 12 else 20)
        val scale = header.int.toUInt().toDouble()
        val duration = if (version == 0) header.int.toUInt().toDouble() else header.long.toDouble()
        return duration / scale
    }

    private fun ByteBuffer.box(type: String): ByteBuffer {
        while (remaining() >= 8) {
            val size = int - 8
            val name = ByteArray(4).also { get(it) }.decodeToString()
            require(size in 0..remaining())
            if (name == type) return slice().apply { limit(size) }
            position(position() + size)
        }
        error("Missing MP4 box $type")
    }
}
