package org.amicoscript.phase0

import org.junit.Assert.*
import org.junit.Test

class WakeLeaseTest {
    private var now = 1_000L
    private val leases = mutableListOf<Long>()
    private var releases = 0
    private fun lease(limit: Long) = WakeLease(limit, { now }, { leases += it }, { releases++ })

    @Test fun everyRenewalStaysInsideTheOverallLimit() {
        val lease = lease(limit = 100)
        lease.renew(40)
        now += 30
        lease.renew(40)
        now += 40
        lease.renew(40)
        assertEquals(listOf(40L, 40L, 30L), leases)
        now += 30
        lease.renew(40)
        assertEquals(3, leases.size)
        lease.close()
        assertEquals(1, releases)
    }

    @Test fun aWindowSavedAfterPauseCannotTakeTheLockBack() {
        val lease = lease(limit = 100)
        lease.renew(40)
        lease.close()
        lease.renew(40)
        lease.close()
        assertEquals(listOf(40L), leases)
        assertEquals(1, releases)
    }
}
