package org.amicoscript.phase0

/** Audio and SQLite cannot share a transaction. Hide the clip durably, then retry cleanup as needed. */
internal class ClipRemoval(private val clips: Clips, private val drafts: Drafts, private val journal: Journal) {
    @Synchronized fun remove(id: String) {
        clips.hideForRemoval(id)
        finish(id)
    }

    /** Attempt all outstanding deletions independently on launch. Always leave a receipt on failure. */
    @Synchronized fun recover(): Boolean {
        var allRemoved = true
        for (id in clips.pendingRemovals()) {
            try { finish(id) } catch (_: Exception) { allRemoved = false }
        }
        return allRemoved
    }

    private fun finish(id: String) {
        drafts.discard(id) // A saved recording's interrupted draft cleanup must not resurrect it.
        journal.removeClip(id)
        clips.eraseRemovedFiles(id)
    }
}
