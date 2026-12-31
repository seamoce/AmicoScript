package org.amicoscript.phase0

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.system.Os
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowContentResolver
import java.io.File
import java.io.FileDescriptor
import java.io.FilterInputStream
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/** Real folders and threads, with invented audio. Only the file calls and the decoder of Android are replaced. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34], shadows = [DiskOs::class, WavExtractor::class])
class ImportConcurrencyTest {
    @get:Rule val folder = TemporaryFolder()
    private val root by lazy { folder.newFolder("clips") }
    private val clips by lazy { Clips(root) }
    private val id = UUID.randomUUID().toString()
    private fun files() = root.list()!!.toSet()

    @Test fun theLibraryAnswersWhileAnImportWaitsForItsSource() = inBackground { background ->
        val old = clips.import("Old.wav") { inventedWav(1).inputStream() }
        val other = clips.import("Other.wav") { inventedWav(2).inputStream() }
        val input = HeldStream(inventedWav(3))
        val import = background.submit<Clip> { clips.import("New.wav") { input } }
        input.awaitRead()
        assertEquals(old, background.submit<Clip?> { clips.get(old.id) }.soon())
        assertEquals(setOf(old, other), background.submit<Set<Clip>> { clips.list().toSet() }.soon())
        assertEquals("Renamed", background.submit<Clip> { clips.rename(old.id, "Renamed") }.soon().title)
        assertTrue(background.submit<List<Float>> { clips.measureWaveform(old) }.soon().isNotEmpty())
        background.submit { clips.hideForRemoval(other.id); clips.eraseRemovedFiles(other.id) }.soon()
        assertFalse(import.isDone)
        input.release()
        assertEquals(setOf(old.id, import.soon().id), files())
    }

    @Test fun aSecondImportOfTheSameIdWaitsAndReturnsTheFirst() = inBackground { background ->
        val input = HeldStream(inventedWav())
        val first = background.submit<Clip> { clips.import("First.wav", id) { input } }
        input.awaitRead()
        // Like a saved draft, the source is gone by the time the second import runs.
        val second = background.submit<Clip> { clips.import("Second.wav", id) { error("Already imported") } }
        val canceled = ImportCancellation()
        val third = background.submit<Clip> { clips.import("Third.wav", id, cancellation = canceled) { error("Canceled") } }
        canceled.request()
        assertTrue(failure(third) is CancellationException)
        assertFalse(second.isDone)
        input.release()
        assertEquals(first.soon(), second.soon())
        assertEquals("First.wav", first.soon().name)
        assertEquals(setOf(id), files())
    }

    @Test fun theSameAudioPreparedTwiceIsPublishedOnce() = inBackground { background ->
        val bothReady = CyclicBarrier(2)
        val imports = listOf("One.wav", "Two.wav").map { name -> background.submit<Clip> {
            clips.import(name, onProgress = { if (it == ImportPhase.Finishing) bothReady.await(10, TimeUnit.SECONDS) }) { inventedWav().inputStream() }
        } }
        val (one, two) = imports.map { it.soon() }
        assertEquals(one, two)
        assertEquals(setOf(one.id), files())
    }

    @Test fun aRecordingRemovedDuringItsImportDoesNotComeBack() = inBackground { background ->
        val input = HeldStream(inventedWav())
        val import = background.submit<Clip> { clips.import("Removed.wav", id) { input } }
        input.awaitRead()
        background.submit { clips.hideForRemoval(id); clips.eraseRemovedFiles(id) }.soon()
        input.release()
        assertTrue(failure(import) is IllegalStateException)
        assertTrue(files().isEmpty())
        assertEquals(id, clips.import("Again.wav", id) { inventedWav().inputStream() }.id)
    }

    @Test fun aCancelThatArrivesWhileWaitingToPublishLeavesNothing() = inBackground { background ->
        val cancellation = ImportCancellation()
        lateinit var importer: Thread
        val finishing = CountDownLatch(1)
        val monitorTaken = CountDownLatch(1)
        val import = background.submit<Clip> {
            importer = Thread.currentThread()
            clips.import("Canceled.wav", cancellation = cancellation, onProgress = {
                if (it == ImportPhase.Finishing) { finishing.countDown(); check(monitorTaken.await(10, TimeUnit.SECONDS)) }
            }) { inventedWav().inputStream() }
        }
        assertTrue(finishing.await(10, TimeUnit.SECONDS))
        synchronized(clips) {
            monitorTaken.countDown()
            val limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            while (importer.state != Thread.State.BLOCKED && System.nanoTime() < limit) Thread.sleep(1)
            // The audio is ready. Only the publication is missing.
            assertTrue(File(root, "${files().single()}/receipt.json").exists())
            cancellation.request()
        }
        assertTrue(failure(import) is CancellationException)
        assertTrue(files().isEmpty())
    }

    @Test fun aCancelAfterPublicationHasNoEffect() {
        val cancellation = ImportCancellation()
        val clip = clips.import("Kept.wav", cancellation = cancellation) { inventedWav().inputStream() }
        cancellation.request()
        assertEquals(listOf(clip), clips.list())
    }

    @Test fun anInterruptedPreparedImportIsHiddenUntilItIsResolved() {
        for (committed in listOf(true, false)) {
            assertThrows(InterruptedImport::class.java) {
                Clips(root).importPrepared("Example.wav", id, prepare = { throw InterruptedImport() }) { inventedWav().inputStream() }
            }
            assertEquals(setOf(".prepared-$id"), files())
            val relaunched = Clips(root)
            relaunched.cleanStaging()
            assertTrue(relaunched.list().isEmpty())
            assertTrue(relaunched.reserveForBackup(listOf(id)).isEmpty())
            relaunched.resolvePrepared(id, committed)
            assertEquals(if (committed) setOf(id) else emptySet<String>(), files())
            assertEquals(committed, relaunched.get(id) != null)
            if (committed) { relaunched.hideForRemoval(id); relaunched.eraseRemovedFiles(id) }
        }
    }

    @Test fun aWaveMeasuredFromReplacedAudioIsNotSaved() {
        val clip = clips.import("New.wav", id) { inventedWav().inputStream() }
        val wave = File(root, "$id/wave-v1")
        assertTrue(wave.delete())
        assertTrue(clips.measureWaveform(clip.copy(sha = "replaced")).isNotEmpty())
        assertFalse(wave.exists())
        clips.measureWaveform(clip)
        assertTrue(wave.exists())
    }

    @Test fun aProviderThatRefusesTheSizeStillGivesTheName() {
        val source = folder.newFile("source.wav").apply { writeBytes(inventedWav()) }
        val app = RuntimeEnvironment.getApplication()
        val provider = NameOnlyProvider(source).apply { attachInfo(app, ProviderInfo().apply { authority = "invented" }) }
        ShadowContentResolver.registerProviderInternal("invented", provider)
        val names = mutableListOf<String>()
        val clip = clips.importUri(app.contentResolver, Uri.parse("content://invented/1"), "Fallback", onName = names::add)
        assertEquals("Lezione inventata.wav", clip.name)
        assertEquals(listOf("Lezione inventata.wav"), names)
    }

    private class InterruptedImport : RuntimeException()

    private class NameOnlyProvider(private val source: File) : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?): Cursor {
            require(projection?.contains(OpenableColumns.SIZE) == false) { "Unknown column" }
            return MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)).apply { addRow(arrayOf("Lezione inventata.wav")) }
        }
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor = ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY)
        override fun getType(uri: Uri) = "audio/wav"
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0
    }
}

/** One second of an invented sound. Each [seed] is a different recording. */
internal fun inventedWav(seed: Int = 0) = wavHeader(SAMPLE_RATE.toLong()) + ByteArray(2 * SAMPLE_RATE) { ((it + seed) % 7).toByte() }

/** A source that stops at its first read, like a slow provider. */
internal class HeldStream(bytes: ByteArray) : FilterInputStream(bytes.inputStream()) {
    private val reading = CountDownLatch(1)
    private val free = CountDownLatch(1)
    fun awaitRead() = assertTrue(reading.await(10, TimeUnit.SECONDS))
    fun release() = free.countDown()
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        reading.countDown()
        check(free.await(30, TimeUnit.SECONDS))
        return super.read(b, off, len)
    }
}

internal fun inBackground(test: (ExecutorService) -> Unit) {
    val background = Executors.newCachedThreadPool()
    try { test(background) } finally { background.shutdownNow() }
}
internal fun <T> Future<T>.soon(): T = get(10, TimeUnit.SECONDS)
internal fun failure(work: Future<*>): Throwable? = assertThrows(ExecutionException::class.java) { work.soon() }.cause

@Implements(Os::class)
internal class DiskOs {
    companion object {
        @JvmStatic @Implementation fun rename(from: String, to: String) {
            Files.move(File(from).toPath(), File(to).toPath(), StandardCopyOption.ATOMIC_MOVE)
        }
        @JvmStatic @Implementation fun open(path: String, flags: Int, mode: Int): FileDescriptor {
            check(File(path).exists())
            return FileDescriptor()
        }
        @JvmStatic @Implementation fun fsync(fd: FileDescriptor) = Unit
        @JvmStatic @Implementation fun close(fd: FileDescriptor) = Unit
    }
}

/** Reads the PCM of [inventedWav]. */
@Implements(MediaExtractor::class)
internal class WavExtractor {
    private var pcm = ByteArray(0)
    private var done = false
    @Implementation fun setDataSource(path: String) { pcm = File(path).readBytes().drop(44).toByteArray() }
    @Implementation fun getTrackCount() = 1
    @Implementation fun getTrackFormat(index: Int): MediaFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_RAW, SAMPLE_RATE, 1)
    @Implementation fun selectTrack(index: Int) = Unit
    @Implementation fun readSampleData(buffer: ByteBuffer, offset: Int): Int = if (done) -1 else pcm.size.also { buffer.put(pcm) }
    @Implementation fun getSampleTime() = if (done) -1L else 0L
    @Implementation fun advance(): Boolean { done = true; return false }
    @Implementation fun release() = Unit
}
