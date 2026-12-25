package org.amicoscript.phase0

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SummaryReportTest {
    private val notes = SummaryNotes(listOf(SummaryPoint("Laura moves the launch.", 0, 1.0, false), SummaryPoint("Call Marco.", 1, 4.0, true)), false)

    @Test fun `a report leaves the summary out unless the user adds it`() {
        val body = reportBody(ReportReason.OFFENSIVE, "0.16-beta (16)", "Gemma 4 E2B", null)
        assertEquals("Reason: offensive or harmful\nApp: 0.16-beta (16)\nModel: Gemma 4 E2B\n", body)
        assertFalse("Laura" in body)
    }

    @Test fun `an included summary lists every point`() {
        assertEquals("Reason: wrong or misleading\nApp: 0.16-beta (16)\nModel: Gemma 4 E2B\n\nSummary:\n- Laura moves the launch.\n- Call Marco.\n",
            reportBody(ReportReason.WRONG, "0.16-beta (16)", "Gemma 4 E2B", notes))
    }
}
