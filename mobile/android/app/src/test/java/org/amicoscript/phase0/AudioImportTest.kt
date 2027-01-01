package org.amicoscript.phase0

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.InputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** From the request to the last of its row, with real folders and threads and invented audio. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34], shadows = [DiskOs::class, WavExtractor::class])
class AudioImportTest {
    @get:Rule val folder = TemporaryFolder()
    private val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val clips by lazy { Clips(folder.newFolder("clips")) }
    private val slots = WorkSlots()
    private val imports = AudioImport(slots, background)
    private val published = CopyOnWriteArrayList<Clip>()
    private val failures = CopyOnWriteArrayList<Throwable>()
    private val row get() = imports.progress.value

    @After fun stop() = background.cancel()

    private fun start(name: String = "Lezione.wav", finishing: () -> Unit = {}, then: suspend (Clip) -> Unit = {}, input: () -> InputStream) =
        imports.start("Audio", { cancellation, onName, onProgress ->
            onName(name)
            clips.import(name, cancellation = cancellation, onProgress = { onProgress(it); if (it == ImportPhase.Finishing) finishing() }, input = input)
        }, published = { published += it; then(it) }, failed = { failures += it })
    private fun wait(what: String, condition: () -> Boolean) {
        val limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (!condition()) { check(System.nanoTime() < limit) { "$what: $row" }; Thread.sleep(1) }
    }

    @Test fun theRowFollowsItsImportUntilTheRecordingCanReplaceIt() {
        val input = HeldStream(inventedWav())
        assertTrue(start { input })
        input.awaitRead()
        assertEquals("Lezione.wav", row?.name)
        assertEquals(true, row?.row()?.cancelable)
        assertFalse("one at a time", start { inventedWav(1).inputStream() })
        input.release()
        wait("the recording") { published.size == 1 }
        val clip = published.single()
        assertEquals(clip.id, row?.clip)
        assertEquals("not listed yet", false, row?.row(listOf("old"))?.cancelable)
        assertNull(row?.row(listOf(clip.id)))
        wait("the end of the row") { row == null }
        assertEquals(listOf(clip), clips.list())
        assertTrue(failures.isEmpty())
    }

    @Test fun aCancelBeforePublicationLeavesNothingAndIsNoFailure() {
        val reached = CountDownLatch(1)
        val go = CountDownLatch(1)
        assertTrue(start(finishing = { reached.countDown(); check(go.await(10, TimeUnit.SECONDS)) }) { inventedWav().inputStream() })
        assertTrue(reached.await(10, TimeUnit.SECONDS))
        imports.cancel()
        assertEquals(true, row?.canceling)
        assertNull("still working until it lets go", slots.claimImport())
        go.countDown()
        wait("the end") { row == null }
        assertTrue(clips.list().isEmpty())
        assertTrue(published.isEmpty())
        assertTrue(failures.isEmpty())
        assertNotNull(slots.claimImport())
    }

    @Test fun aCancelFreesAnImportThatWaitsForItsSource() {
        val closed = CountDownLatch(1)
        val reading = CountDownLatch(1)
        assertTrue(start {
            object : InputStream() {
                override fun read(): Int { reading.countDown(); check(closed.await(10, TimeUnit.SECONDS)); return -1 }
                override fun read(b: ByteArray, off: Int, len: Int) = read()
                override fun close() = closed.countDown()
            }
        })
        assertTrue(reading.await(10, TimeUnit.SECONDS))
        imports.cancel()
        wait("the end") { row == null }
        assertTrue(clips.list().isEmpty())
        assertTrue(failures.isEmpty())
    }

    @Test fun aCancelAfterPublicationChangesNothing() {
        start { inventedWav().inputStream() }
        wait("the recording") { published.size == 1 }
        imports.cancel()
        assertEquals(false, row?.canceling)
        assertEquals(published.single().id, row?.clip)
        wait("the end of the row") { row == null }
        assertEquals(published.toList(), clips.list())
    }

    @Test fun aSecondImportKeepsItsOwnRowWhileTheFirstEnds() {
        start("Prima.wav") { inventedWav(1).inputStream() }
        wait("the first recording") { published.size == 1 }
        // Its row is still there, but its slot is free.
        val input = HeldStream(inventedWav(2))
        assertTrue(start("Seconda.wav") { input })
        input.awaitRead()
        val second = requireNotNull(row)
        assertEquals("Seconda.wav", second.name)
        assertNull("not the recording of the first", second.clip)
        Thread.sleep(IMPORT_ROW_MS + 200) // The first one is over by now.
        assertEquals(second.id, row?.id)
        assertNull("the slot is still taken", slots.claimImport())
        imports.cancel()
        assertEquals(true, row?.canceling)
        input.release()
        wait("the end") { row == null }
        assertEquals(listOf(published.single()), clips.list())
    }

    @Test fun whatComesAfterDoesNotHoldTheNextImport() {
        val go = CountDownLatch(1)
        start(then = { go.await(10, TimeUnit.SECONDS) }) { inventedWav(1).inputStream() }
        wait("the recording") { published.size == 1 }
        assertNotNull(slots.claimImport())
        go.countDown()
    }

    @Test fun aFailureIsToldOnceAndFreesTheSlot() {
        for (error in listOf(IllegalStateException("broken"), UnsatisfiedLinkError("no decoder"))) {
            failures.clear()
            start { throw error }
            wait("the end") { row == null }
            assertEquals(listOf(error), failures.toList())
        }
        assertTrue(clips.list().isEmpty())
        assertNotNull(slots.claimImport())
    }
}
