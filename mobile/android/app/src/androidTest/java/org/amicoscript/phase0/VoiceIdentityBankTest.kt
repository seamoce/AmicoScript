package org.amicoscript.phase0

import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

private enum class Split { Enroll, Calibrate, Evaluate }
private enum class Condition { Clean, Microphone, Noise, Short, Overlap }
private class Case(val recording: String, val session: String, val split: Split, val subject: String,
                   val condition: Condition, val microphone: String, val evidence: () -> IdentityEvidence?)
private class Query(val condition: Condition, val expected: String?, val evidence: IdentityEvidence?)
private data class Counts(val queries: Int, val known: Int, val unknown: Int, val evidence: Int,
                          val wrong: Int, val missedKnown: Int, val abstained: Int, val acceptedUnknown: Int) {
    fun report() = "wrong=$wrong/$queries; missedKnown=$missedKnown/$known; abstained=$abstained/$queries; " +
        "acceptedUnknown=$acceptedUnknown/$unknown; evidence=$evidence/$queries"
}

@RunWith(AndroidJUnit4::class)
class VoiceIdentityBankTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as PhaseApp

    @Test fun disjointLocalBank() {
        val mode = InstrumentationRegistry.getArguments().getString("identityBank")
        assumeTrue(BuildConfig.VOICE_IDENTITY_PROTOTYPE && mode in listOf("synthetic", "authorized"))
        val root = File(app.noBackupFilesDir, "synthetic-identity-bank")
        val real = mode == "authorized"
        val authorized = File(app.noBackupFilesDir, "authorized-identity-bank.json")
        if (real && !authorized.isFile) {
            report("eligibleReal" to "0; no explicitly authorized manifest")
            return
        }
        val models = nativeModels(app)
        val model = models.get(SPEAKER_MODEL).identityRevision()
        try {
            val cases = if (real) authorizedCases(authorized, models) else syntheticCases(root, models)
            check(cases.map { it.recording }.distinct().size == cases.size)
            check(cases.groupBy { it.session }.values.all { group -> group.map { it.split }.distinct().size == 1 })
            val enrolled = cases.filter { it.split == Split.Enroll }
            val microphones = enrolled.associate { it.subject to it.microphone }
            val known = microphones.keys
            check(known.size == enrolled.size && enrolled.size >= 2)
            check(cases.filter { it.split != Split.Enroll && it.condition == Condition.Microphone && it.subject in known }
                .all { it.microphone != microphones[it.subject] })
            check(cases.filterNot { it.subject in known }.groupBy { it.subject }.values.all { group ->
                group.map { it.split }.distinct().size == 1
            })
            if (real) check(Split.entries.drop(1).all { split ->
                val partition = cases.filter { it.split == split }
                partition.count { it.subject in known } >= 20 && partition.count { it.subject !in known } >= 20 &&
                    partition.map { it.condition }.toSet() == Condition.entries.toSet()
            }) { "Insufficient eligible cases for the authorized protocol" }

            val profiles = enrolled.map { case ->
                val evidence = checkNotNull(case.evidence()) { "An enrollment lacks independent usable excerpts" }
                IdentityCandidate(VoiceProfile(case.subject, "", model), evidence.centroid)
            }
            fun queries(split: Split) = cases.filter { it.split == split }.map {
                Query(it.condition, it.subject.takeIf(known::contains), it.evidence())
            }
            val calibration = queries(Split.Calibrate)
            val policy = if (real) choose(calibration, profiles, model) else IdentityPolicy.experimental
            report("eligibleReal" to if (real) "${cases.size - enrolled.size}" else "0; synthetic only, no real consented bank")
            if (policy == null) {
                report("calibration" to "no policy with zero wrong and at least one correct match; evaluate as abstain-all")
            } else if (real) {
                report("policy" to "minimum=${policy.minimum}; margin=${policy.margin}")
                report("calibration" to counts(calibration, profiles, model, policy).report())
            } else {
                report("calibration" to "not performed; ${calibration.size} synthetic plumbing cases")
            }
            val evaluation = queries(Split.Evaluate)
            report("evaluation" to counts(evaluation, profiles, model, policy).report())
            for (condition in Condition.entries) report(condition.name to counts(evaluation.filter { it.condition == condition }, profiles, model, policy).report())
            if (!real) {
                assertTrue(evaluation.any { it.condition == Condition.Clean && it.evidence != null })
                assertTrue(evaluation.none { it.condition in listOf(Condition.Short, Condition.Overlap) && it.evidence != null })
            }
        } finally { if (!real) root.deleteRecursively() } // only generated fixtures
    }

    private fun choose(calibration: List<Query>, profiles: List<IdentityCandidate>, model: String): IdentityPolicy? =
        listOf(0.65, 0.70, 0.75, 0.80, 0.85, 0.90, 0.95).flatMap { minimum ->
            listOf(0.10, 0.15, 0.20, 0.25).map { margin -> IdentityPolicy(minimum, margin) }
        }.map { it to counts(calibration, profiles, model, it) }
            .filter { (_, tally) -> tally.wrong == 0 && tally.missedKnown < tally.known }
            .minWithOrNull(compareBy<Pair<IdentityPolicy, Counts>> { it.second.missedKnown }
                .thenByDescending { it.first.minimum }.thenByDescending { it.first.margin })?.first

    private fun counts(queries: List<Query>, profiles: List<IdentityCandidate>, model: String, policy: IdentityPolicy?): Counts {
        var wrong = 0
        var missed = 0
        var abstained = 0
        var acceptedUnknown = 0
        for (query in queries) {
            val match = policy?.let { suggestIdentity(query.evidence, profiles, model, it)?.id }
            if (match == null) abstained++
            if (match != null && match != query.expected) wrong++
            if (match != null && query.expected == null) acceptedUnknown++
            if (query.expected != null && match != query.expected) missed++
        }
        return Counts(queries.size, queries.count { it.expected != null }, queries.count { it.expected == null },
            queries.count { it.evidence != null }, wrong, missed, abstained, acceptedUnknown)
    }

    private fun report(vararg fields: Pair<String, String>) = instrumentation.sendStatus(2, Bundle().apply {
        for ((key, value) in fields) putString(key, value)
    })

    private fun authorizedCases(manifest: File, models: Models): List<Case> {
        // Private fixture, never output or copied by the test. The preparer must have explicit identity consent
        // for ALL speakers, including non-enrolled voices, and hand-check the diarization/reference pairings.
        try {
            val json = JSONObject(manifest.readText())
            check(json.getString("purpose") == "every-speaker-consented-to-local-identity-evaluation")
            val list = json.getJSONArray("cases")
            val recordingDigests = mutableSetOf<String>() // recording checksums only; used in memory to reject re-imported audio
            return List(list.length()) { i ->
                val row = list.getJSONObject(i)
                val clip = checkNotNull(app.clips.get(row.getString("clip")))
                check(recordingDigests.add(clip.sha))
                val run = checkNotNull(app.journal.run(row.getString("run")))
                check(run.clip == clip.id && run.done)
                val labels = checkNotNull(app.journal.speakers(run.id))
                val voice = row.getString("voice")
                check(voice in labels.voices)
                val session = row.getString("session").also { check(it.isNotBlank()) }
                val subject = row.getString("speaker").also { check(it.isNotBlank()) }
                val microphone = row.getString("microphone").also { check(it.isNotBlank()) }
                Case(clip.id, session, Split.valueOf(row.getString("split")), subject, Condition.valueOf(row.getString("condition")), microphone) {
                    models.identityEvidence(clip, labels, voice)
                }
            }
        } catch (_: Exception) { error("Invalid authorized identity bank; no details are logged") }
    }

    private fun syntheticCases(root: File, models: Models): List<Case> {
        check(root.mkdirs() || root.isDirectory)
        fun fixture(split: Split, speaker: Int, condition: Condition, take: Int): Case {
            val recording = "${split.name}-$speaker-$take"
            return Case(recording, "session-$take", split, speaker.toString(), condition, if (condition == Condition.Microphone) "m1" else "m0") {
                val end = if (condition == Condition.Short) 1.8 else 3.8
                val spans = listOf(0.4 to end, 5.2 to 5.2 + end - 0.4, 10.1 to 10.1 + end - 0.4)
                val tones = spans.mapIndexed { i, (start, stop) ->
                    Tone(start, stop, speaker, 3 * take + i, microphone = if (condition == Condition.Microphone) 1 else 0,
                        noise = if (condition == Condition.Noise) 0.055 else 0.0)
                }
                val crosstalk = if (condition == Condition.Overlap) spans.map { (start, stop) -> Tone(start + 0.35, stop - 0.35, (speaker + 1) % 4, take) } else emptyList()
                val turns = tones.map { VoiceTurn(it.start, it.end, "probe") } + crosstalk.map { VoiceTurn(it.start, it.end, "other") }
                val clip = syntheticClip(root, recording, 15L * SAMPLE_RATE, tones + crosstalk)
                models.identityEvidence(clip, SpeakerLabels(voices = listOf("probe", "other"), turns = turns), "probe")
            }
        }
        return listOf(fixture(Split.Enroll, 0, Condition.Clean, 1), fixture(Split.Enroll, 1, Condition.Clean, 2)) +
            listOf(Split.Calibrate, Split.Evaluate).flatMapIndexed { phase, split ->
                Condition.entries.flatMapIndexed { conditionIndex, condition ->
                    listOf((phase + conditionIndex) % 2, 2 + phase).mapIndexed { i, speaker ->
                        fixture(split, speaker, condition, 10 + phase * 10 + conditionIndex * 2 + i)
                    }
                }
            }
    }
}
