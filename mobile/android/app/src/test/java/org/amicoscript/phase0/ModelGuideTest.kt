package org.amicoscript.phase0

import org.junit.Assert.assertEquals
import org.junit.Test

class ModelGuideTest {
    private val baseBytes = 59_707_625L
    private val parakeetBytes = 671_607_391L
    private val roomy = 1_000_000_000L
    private val sixGb = 5_300_000_000L

    @Test fun recommendsBaseForTheRamReportedByTheFourGbRedmi() {
        assertEquals(ModelGuide.Base, recommendedModelGuide(3_797_996L * 1024, roomy, baseBytes, parakeetBytes))
    }

    @Test fun recommendsParakeetForTypicalReportedRamOnSixAndEightGbPhones() {
        for (total in listOf(sixGb, 5_800_000_000L, 7_500_000_000L)) {
            assertEquals(ModelGuide.Parakeet, recommendedModelGuide(total, roomy, baseBytes, parakeetBytes))
        }
    }

    @Test fun fallsBackToBaseWhenOnlyItFitsWithTheInstallReserve() {
        val edge = parakeetBytes + DISK_RESERVE
        assertEquals(ModelGuide.Base, recommendedModelGuide(sixGb, baseBytes + DISK_RESERVE + 1, baseBytes, parakeetBytes))
        assertEquals(ModelGuide.Base, recommendedModelGuide(sixGb, edge, baseBytes, parakeetBytes))
        assertEquals(ModelGuide.Parakeet, recommendedModelGuide(sixGb, edge + 1, baseBytes, parakeetBytes))
        assertEquals(ModelGuide.Parakeet, recommendedModelGuide(sixGb, baseBytes + DISK_RESERVE, baseBytes, parakeetBytes))
    }
}
