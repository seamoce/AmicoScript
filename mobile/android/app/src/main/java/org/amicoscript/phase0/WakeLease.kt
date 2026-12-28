package org.amicoscript.phase0

/** Holds a wake lock in short leases, so stuck work lets the phone sleep. Once closed, it can never be renewed. */
internal class WakeLease(private val limitMs: Long, private val now: () -> Long,
                         private val acquire: (Long) -> Unit, private val release: () -> Unit) {
    private val began = now()
    private var open = true

    /** Each lease replaces the previous one. None reaches past the overall limit. */
    @Synchronized fun renew(leaseMs: Long) {
        val left = limitMs - (now() - began)
        if (open && left > 0) acquire(minOf(leaseMs, left))
    }

    @Synchronized fun close() {
        if (!open) return
        open = false
        release()
    }
}
