package org.amicoscript.phase0

import org.junit.Assert.assertEquals
import org.junit.Test

class AppLanguageTest {
    @Test fun italianResourcesShowItalianAndEverythingElseFallsBackToEnglish() {
        assertEquals("Italiano", appLanguageLabel("it"))
        assertEquals("English", appLanguageLabel("en"))
        assertEquals("English", appLanguageLabel("fr"))
    }
}
