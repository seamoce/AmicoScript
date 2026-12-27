package org.amicoscript.phase0

import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.SequenceInputStream
import java.util.UUID

internal data class PendingDraft(val id: String, val frames: Long?, val createdAt: Long?) {
    val duration get() = frames?.let { it.toDouble() / SAMPLE_RATE }
    val canResume get() = frames != null && frames < MAX_FRAMES
}

/** Only published, whole PCM parts participate in recovery. A .part file can be torn at any byte. */
internal class Drafts(private val root: File, private val clips: Clips) {
    init { check(root.mkdirs() || root.isDirectory) }

    private fun valid(id: String) = runCatching { UUID.fromString(id).toString() }.getOrNull() == id
    private fun directory(id: String): File {
        require(valid(id))
        return File(root, id)
    }

    fun begin(): String = UUID.randomUUID().toString().also { id ->
        val dir = directory(id)
        check(dir.mkdir())
        try {
            FileOutputStream(File(dir, "started-at")).use {
                it.write(System.currentTimeMillis().toString().encodeToByteArray()); it.fd.sync()
            }
            syncDir(dir)
            syncDir(root)
        } catch (e: Exception) {
            dir.deleteRecursively()
            throw e
        }
    }

    private fun startedAt(dir: File): Long? = runCatching {
        File(dir, "started-at").readText().trim().toLong().takeIf { it > 0L }
    }.getOrNull()

    private fun parts(id: String): List<File> = directory(id).listFiles().orEmpty()
        .filter { it.extension == "pcm" }.sortedBy { it.nameWithoutExtension.toIntOrNull() }

    private fun validLength(parts: List<File>): Long? {
        if (parts.any {
                val size = it.length()
                !it.isFile || (it.nameWithoutExtension.toIntOrNull() ?: -1) !in 0 until Int.MAX_VALUE ||
                    size !in 2..2L * SAMPLE_RATE || size % 2 != 0L
            }) return null
        return parts.sumOf { it.length() / 2 }.takeIf { it in 1..MAX_FRAMES }
    }

    fun next(id: String) = (parts(id).lastOrNull()?.nameWithoutExtension?.toIntOrNull() ?: -1) + 1
    fun getPending(id: String): PendingDraft? {
        val dir = directory(id)
        if (!dir.isDirectory || clips.isRemovalPending(id) || clips.get(id) != null) return null
        return PendingDraft(id, validLength(parts(id)), startedAt(dir))
    }
    fun pending(): List<PendingDraft> = root.listFiles().orEmpty().filter { it.isDirectory && valid(it.name) }
        .sortedByDescending(File::lastModified).mapNotNull { getPending(it.name) }

    fun append(id: String, ordinal: Int, bytes: ByteArray, length: Int) {
        val dir = directory(id)
        check(dir.isDirectory && length in 2..minOf(bytes.size, 2 * SAMPLE_RATE) && length % 2 == 0 && dir.usableSpace > DISK_RESERVE + length)
        val temp = File(dir, "$ordinal.part")
        FileOutputStream(temp).use { it.write(bytes, 0, length); it.fd.sync() }
        val final = File(dir, "$ordinal.pcm")
        check(!final.exists())
        temp.publish(final)
    }

    fun save(id: String): Clip {
        check(!clips.isRemovalPending(id))
        val saved = clips.get(id) ?: run {
            val parts = parts(id)
            val total = requireNotNull(validLength(parts))
            val start = startedAt(directory(id)) ?: System.currentTimeMillis()
            val name = "$RECORDING_NAME${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(start))}"
            clips.import(name, id, createdAt = start) {
                val sources = sequence<() -> InputStream> {
                    yield { ByteArrayInputStream(wavHeader(total)) }
                    parts.forEach { part -> yield { part.inputStream() } }
                }.iterator()
                SequenceInputStream(object : java.util.Enumeration<InputStream> {
                    override fun hasMoreElements() = sources.hasNext()
                    override fun nextElement() = sources.next()()
                })
            }
        }
        // The clip receipt already hides this draft. If cleanup fails, launch can safely retry.
        runCatching { discard(id) }
        return saved
    }

    fun discard(id: String) {
        val source = directory(id)
        val removed = File(root, ".discard-$id")
        if (source.exists()) {
            check(!removed.exists())
            source.publish(removed)
        }
        if (removed.exists()) { check(removed.deleteRecursively()); syncDir(root) }
    }

    fun recoverCleanup() {
        for (dir in root.listFiles().orEmpty()) {
            val id = dir.name.removePrefix(".discard-")
            if (valid(id) && (dir.name.startsWith(".discard-") || clips.get(id) != null)) discard(id)
        }
    }
}
