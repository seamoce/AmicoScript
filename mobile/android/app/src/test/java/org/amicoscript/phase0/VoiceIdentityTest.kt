package org.amicoscript.phase0

import org.junit.Assert.*
import org.junit.Test

class VoiceIdentityTest {
    @Test fun onlyIndependentGuardedSingleVoiceExcerptsAreSelected() {
        val labels = SpeakerLabels(voices = listOf("a", "b"), turns = listOf(
            VoiceTurn(0.0, 9.0, "a"), VoiceTurn(3.0, 6.0, "b"),
            VoiceTurn(18.0, 31.0, "a"), VoiceTurn(35.0, 38.0, "a"), VoiceTurn(35.1, 37.9, "b"),
            VoiceTurn(50.0, 51.0, "a"), VoiceTurn(Double.NaN, 55.0, "a"),
        ).reversed())
        val selected = identityExcerpts(labels, "a", 55L * SAMPLE_RATE).toList().chunked(2)
        assertEquals(3, selected.size)
        assertTrue(selected.all { (start, end) -> end - start in 2L * SAMPLE_RATE..4L * SAMPLE_RATE })
        assertTrue(selected.zipWithNext().all { (first, next) -> next[0] - first[1] >= SAMPLE_RATE * 3 / 4 })
        assertTrue(selected.none { (start, end) -> start < 6L * SAMPLE_RATE && end > 3L * SAMPLE_RATE })
        assertTrue(selected.none { (start, _) -> start > 31L * SAMPLE_RATE })
        assertTrue(identityExcerpts(labels.copy(merged = setOf("a")), "a", 55L * SAMPLE_RATE).isEmpty())
        val continuous = SpeakerLabels(listOf("a"), listOf(VoiceTurn(0.0, 100.0, "a")))
        assertTrue(identityExcerpts(continuous, "a", 100L * SAMPLE_RATE).isEmpty())
    }

    @Test fun candidateOrderIsIrrelevantAndUnknownOrAmbiguousAbstain() {
        val candidate = profile("id-a", "Test A", 1f, 0f, 0f)
        val other = profile("id-b", "Test B", 0f, 1f, 0f)
        val match = evidence(1f, 0f, 0f)
        val list = listOf(other, candidate)
        val policy = IdentityPolicy.experimental
        assertEquals(candidate.profile, suggestIdentity(match, list, "pin", policy))
        assertEquals(candidate.profile, suggestIdentity(match, list.reversed(), "pin", policy))
        assertNull(suggestIdentity(evidence(0f, 0f, 1f), list, "pin", policy))
        assertNull(suggestIdentity(match, list, "new-pin", policy))
        assertNull(suggestIdentity(null, list, "pin", policy))
        assertNull(suggestIdentity(match, listOf(candidate, profile("tie", "Test C", 0.99f, 0.03f, 0f)), "pin", policy))
        val disagreeing = IdentityEvidence.from(arrayOf(floatArrayOf(1f, 0f, 0f), floatArrayOf(0.65f, 0.75f, 0f)))
        assertNull(suggestIdentity(disagreeing, list, "pin", policy))
        assertNull(IdentityEvidence.from(arrayOf(floatArrayOf(Float.NaN, 0f), floatArrayOf(1f, 0f))))
    }

    @Test fun experimentalPolicyAcceptsModerateSimilarityOnlyWithConsistentEvidenceAndMargin() {
        val target = profile("id-a", "Test A", 1f, 0f, 0f)
        val runnerUp = profile("id-b", "Test B", 0f, 1f, 0f)
        val moderate = floatArrayOf(0.75f, 0.6614378f, 0f)
        val weak = floatArrayOf(0.69f, 0.7238094f, 0f)
        val policy = IdentityPolicy.experimental

        assertEquals(0.70, policy.minimum, 0.0)
        assertEquals(0.15, policy.margin, 0.0)
        assertEquals(target.profile, suggestIdentity(evidence(*moderate), listOf(target), "pin", policy))
        assertNull(suggestIdentity(evidence(*moderate), listOf(target, runnerUp), "pin", policy))
        assertNull(suggestIdentity(evidence(*weak), listOf(target), "pin", policy))
        val mixed = IdentityEvidence.from(arrayOf(moderate, weak))
        assertNull(suggestIdentity(mixed, listOf(target), "pin", policy))
    }

    @Test fun acceptingNeverRenamesOrSwapsAnExistingSpeaker() {
        val profile = VoiceProfile("id", "Example", "pin")
        val labels = SpeakerLabels(voices = listOf("a", "b"), names = mapOf("a" to "Manual"), confirmed = true)
        assertSame(labels, labels.acceptIdentity("a", profile))
        assertSame(labels, labels.acceptIdentity("b", profile.copy(name = "manual")))
        assertEquals(mapOf("a" to "Manual", "b" to "Example"), labels.acceptIdentity("b", profile).names)
        assertEquals(mapOf("a" to "Manual"), labels.names)
    }

    private fun profile(id: String, name: String, vararg vector: Float) =
        IdentityCandidate(VoiceProfile(id, name, "pin"), checkNotNull(VoicePrint.normalized(vector)))

    private fun evidence(vararg vector: Float) = IdentityEvidence.from(arrayOf(vector, vector))
}
