package org.amicoscript.phase0

import android.os.Process
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class VoiceIdentityStoryTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as PhaseApp
    private val model = "test-adapter:original"
    private val policy = IdentityPolicy.experimental

    /** Three separate instrument invocations, with the isolated package force-stopped between them. */
    @Test fun story() {
        val step = InstrumentationRegistry.getArguments().getString("identityStory")
        assumeTrue(BuildConfig.VOICE_IDENTITY_PROTOTYPE && step in listOf("A", "B", "C"))
        val runKey = InstrumentationRegistry.getArguments().getString("identityStoryRun") ?: "default"
        require(runKey.matches(Regex("[A-Za-z0-9_-]{1,32}")))
        val root = File(app.noBackupFilesDir, "identity-story-$runKey").apply { mkdirs() }
        val marker = File(root, "process")
        if (step != "A") assertTrue(marker.readText().toInt() != Process.myPid())
        val profiles = VoiceProfiles(root)
        Journal(File(root, "story.sqlite")).use { journal ->
            when (step) {
                "A" -> {
                    assertTrue(profiles.roster().isEmpty())
                    val (run, labels) = recording(journal, "A", "a", "other")
                    journal.saveSpeakers(run.id, labels.name("a", "Example A").copy(confirmed = true))
                    val first = profiles.enroll("Example A", model, evidence(1f, 0f, 0f))
                    profiles.enroll("Example Z", model, evidence(0f, 0f, 1f))
                    File(root, "expected-id").writeText(first.id)
                }
                "B" -> {
                    val id = File(root, "expected-id").readText()
                    val (run, labels) = recording(journal, "B", "unknown-first", "a-last")
                    assertEquals(listOf("unknown-first", "a-last"), labels.voices)
                    val before = profiles.candidates(model)
                    assertNull(suggestIdentity(evidence(0f, 1f, 0f), before, model, policy))
                    assertNull(suggestIdentity(evidence(1f, 0f, 0f), before, "test-adapter:upgraded", policy))
                    assertTrue(profiles.candidates("test-adapter:upgraded").isEmpty())
                    val suggestion = checkNotNull(suggestIdentity(evidence(1f, 0.02f, 0f), before, model, policy))
                    assertEquals(id, suggestion.id)
                    assertNull(journal.speakers(run.id)?.names?.get("a-last")) // Suggestion itself writes nothing.
                    val accepted = labels.acceptIdentity("a-last", suggestion).copy(confirmed = true)
                    journal.saveSpeakers(run.id, accepted)
                    assertEquals("Example A", journal.speakers(run.id)?.names?.get("a-last"))
                    journal.saveSpeakers(run.id, accepted.name("a-last", "Manual correction"))
                    assertEquals("Example A", profiles.roster().single { it.id == id }.name)
                    profiles.rename(id, "Renamed profile")
                    assertTrue(profiles.roster().any { it.id == id && it.name == "Renamed profile" })
                    assertEquals("Manual correction", journal.speakers(run.id)?.names?.get("a-last"))
                    profiles.forget(id)
                }
                "C" -> {
                    val (run, _) = recording(journal, "C", "a", "unknown")
                    assertNull(suggestIdentity(evidence(1f, 0.02f, 0f), profiles.candidates(model), model, policy))
                    assertTrue(profiles.roster().none { it.id == File(root, "expected-id").readText() })
                    assertTrue(journal.speakers(run.id)?.names.orEmpty().isEmpty())
                    assertEquals("Example A", journal.speakers(journal.runsFor("A").single().id)?.names?.get("a"))
                    assertEquals("Manual correction", journal.speakers(journal.runsFor("B").single().id)?.names?.get("a-last"))
                    assertTrue(File(root, "voice-profiles-v1").listFiles().orEmpty().none { it.name.startsWith(".") })
                }
            }
        }
        marker.writeText(Process.myPid().toString())
    }

    private fun recording(journal: Journal, clip: String, first: String, second: String): Pair<Run, SpeakerLabels> {
        val opened = journal.create(clip, 12.0, "test-fixture", "pin")
        val run = Runner(journal).next(opened, { FloatArray(1) }, {
            Decoded(listOf(Line(0.5, 3.0, "Fixture"), Line(7.5, 10.0, "Fixture")))
        }, {})
        val labels = SpeakerLabels(voices = listOf(first, second), turns = listOf(VoiceTurn(0.5, 3.0, first), VoiceTurn(7.5, 10.0, second)))
        journal.saveSpeakers(run.id, labels)
        return run to labels
    }

    private fun evidence(vararg vector: Float) = checkNotNull(IdentityEvidence.from(arrayOf(vector, vector)))
}
