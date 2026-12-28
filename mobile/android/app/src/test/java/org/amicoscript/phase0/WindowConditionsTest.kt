package org.amicoscript.phase0

import org.junit.Assert.assertEquals
import org.junit.Test

class WindowConditionsTest {
    @Test fun readsMemoryAndAllowedProcessors() {
        val status = sequenceOf("Name:\tamico", "VmHWM:\t 1504448 kB", "VmRSS:\t 1105920 kB", "Cpus_allowed:\t33", "Cpus_allowed_list:\t0-1,4-5", "Mems_allowed_list:\t0")
        assertEquals(ProcessStatus(1105920L * 1024, "0-1,4-5"), processStatus(status))
    }

    @Test fun missingOrUnreadableLinesAreUnknown() {
        assertEquals(ProcessStatus(null, null), processStatus(sequenceOf("Name:\tamico", "VmRSS:\t?", "Cpus_allowed_list:\t")))
        assertEquals(ProcessStatus(null, null), processStatus(emptySequence()))
    }
}
