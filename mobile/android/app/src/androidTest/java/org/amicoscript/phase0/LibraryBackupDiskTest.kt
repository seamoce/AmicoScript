package org.amicoscript.phase0

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.file.Files

/** Smoke test for actual Android filesystem publication, with invented quiet audio only. */
@RunWith(AndroidJUnit4::class)
class LibraryBackupDiskTest {
    @Test fun streamsAnImportedClipAcrossTwoLocalLibraries() {
        val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val root = Files.createTempDirectory(cache.toPath(), "backup-test-").toFile()
        try {
            val source = Clips(File(root, "source"))
            val target = Clips(File(root, "target"))
            val frames = 2L * SAMPLE_RATE
            val wav = wavHeader(frames) + ByteArray(2 * frames.toInt())
            val clip = source.import("Invented.wav") { wav.inputStream() }
            val document = File(root, "backup.zip")
            Journal(File(root, "source.db")).use { journal ->
                journal.savePeople(clip.id, listOf("Ada"))
                document.outputStream().use { LibraryBackup(source, journal).save(it) }
            }
            Journal(File(root, "target.db")).use { journal ->
                val backup = LibraryBackup(target, journal)
                assertEquals(BackupResult(1, 0), backup.restore({ document.inputStream() }, document.length()))
                assertEquals(BackupResult(0, 1), backup.restore({ document.inputStream() }, document.length()))
                assertEquals(listOf("Ada"), journal.people(clip.id))
                assertEquals(clip.sha, target.get(clip.id)?.sha)
                assertEquals(listOf(clip.id), target.root.list().orEmpty().toList())
            }
        } finally { root.deleteRecursively() }
    }
}
