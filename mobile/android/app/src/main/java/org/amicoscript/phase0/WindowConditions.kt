package org.amicoscript.phase0

/** What Android allowed while one window was processed. Null means not known. Technical state only. */
internal data class WindowConditions(
    val visible: Boolean? = null, // for the whole window
    val screenOn: Boolean? = null,
    val allowedCpus: String? = null,
    val thermal: Int? = null,
    val plugged: Int? = null
)

internal data class ProcessStatus(val rssBytes: Long?, val allowedCpus: String?)

/** Reads the two useful lines of /proc/self/status in one pass. */
internal fun processStatus(lines: Sequence<String>): ProcessStatus {
    var rss: Long? = null
    var cpus: String? = null
    for (line in lines) {
        if (line.startsWith("VmRSS:")) rss = line.substringAfter(':').trim().substringBefore(' ').toLongOrNull()?.times(1024)
        else if (line.startsWith("Cpus_allowed_list:")) cpus = line.substringAfter(':').trim().ifEmpty { null }
        if (rss != null && cpus != null) break
    }
    return ProcessStatus(rss, cpus)
}
