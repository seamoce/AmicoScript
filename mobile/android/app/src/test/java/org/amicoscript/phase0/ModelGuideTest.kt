package org.amicoscript.phase0

import org.junit.Assert.assertEquals
import org.junit.Test

class ModelGuideTest {
    private val baseBytes = 59_707_625L
    private val parakeetBytes = 671_607_391L
    private val roomy = 1_000_000_000L
    private val eightGb = 7_500_000_000L

    @Test fun recommendsBaseForTheRamReportedByTheFourGbRedmi() {
        assertEquals(ModelGuide.Base, recommendedModelGuide(3_797_996L * 1024, roomy, baseBytes, parakeetBytes))
    }

    @Test fun recommendsBaseForReportedRamOnSixGbPhones() {
        assertEquals(ModelGuide.Base, recommendedModelGuide(5_800_000_000L, roomy, baseBytes, parakeetBytes))
    }

    @Test fun recommendsParakeetFromSevenBillionReportedBytes() {
        assertEquals(ModelGuide.Base, recommendedModelGuide(6_999_999_999L, roomy, baseBytes, parakeetBytes))
        assertEquals(ModelGuide.Parakeet, recommendedModelGuide(7_000_000_000L, roomy, baseBytes, parakeetBytes))
        assertEquals(ModelGuide.Parakeet, recommendedModelGuide(eightGb, roomy, baseBytes, parakeetBytes))
    }

    @Test fun fallsBackToBaseWhenOnlyItFitsWithTheInstallReserve() {
        val edge = parakeetBytes + DISK_RESERVE
        assertEquals(ModelGuide.Base, recommendedModelGuide(eightGb, baseBytes + DISK_RESERVE + 1, baseBytes, parakeetBytes))
        assertEquals(ModelGuide.Base, recommendedModelGuide(eightGb, edge, baseBytes, parakeetBytes))
        assertEquals(ModelGuide.Parakeet, recommendedModelGuide(eightGb, edge + 1, baseBytes, parakeetBytes))
        assertEquals(ModelGuide.Parakeet, recommendedModelGuide(eightGb, baseBytes + DISK_RESERVE, baseBytes, parakeetBytes))
    }
}
