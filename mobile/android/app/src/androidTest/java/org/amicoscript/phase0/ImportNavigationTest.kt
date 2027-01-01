package org.amicoscript.phase0

import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Random

/** Opt-in, with the argument importNavigation: it moves around the real app. The audio is invented. */
@RunWith(AndroidJUnit4::class)
class ImportNavigationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext.applicationContext as PhaseApp
    private val before by lazy { app.clips.list().map(Clip::id).toSet() }
    private var opened = false

    @Before fun open() {
        assumeTrue("supply importNavigation", InstrumentationRegistry.getArguments().getString("importNavigation") == "true")
        before
        app.preferences.edit().putBoolean("welcomed", true).commit()
        shell("am start -n ${app.packageName}/${MainActivity::class.java.name}")
        opened = true
        wait("the library") { app.visible && app.awaitsImport }
    }

    @After fun close() {
        if (!opened) return
        app.audioImport.cancel()
        wait("the end") { app.audioImport.progress.value == null }
        app.selection.value = Selection()
        added().forEach { app.clips.hideForRemoval(it.id); app.journal.removeClip(it.id); app.clips.eraseRemovedFiles(it.id) }
        app.changed()
        shell("input keyevent KEYCODE_HOME")
    }

    private fun shell(command: String) =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { it.readBytes() }
    private fun added() = app.clips.list().filter { it.id !in before }
    private fun wait(what: String, condition: () -> Boolean) {
        val started = SystemClock.elapsedRealtime()
        while (!condition()) { check(elapsed(started) < 20) { "$what: ${app.notices.value}, ${app.audioImport.progress.value}" }; SystemClock.sleep(5) }
    }
    private fun import(seed: Long, seconds: Int): Boolean {
        val file = File(app.cacheDir, "shared/Invented $seed.wav").apply { requireNotNull(parentFile).mkdirs() }
        file.writeBytes(wavHeader(seconds.toLong() * SAMPLE_RATE) + ByteArray(seconds * SAMPLE_RATE * 2).also(Random(seed)::nextBytes))
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.share", file)
        var began = false
        instrumentation.runOnMainSync { began = app.importAudio(uri, Review.Imported) }
        return began
    }

    @Test fun whoWaitsInTheLibraryGetsTheReview() {
        assertTrue(import(11, 5))
        wait("the review") { app.selection.value.review == Review.Imported }
        val clip = added().single()
        assertEquals(clip.id, app.selection.value.clip)
        assertEquals("Invented 11.wav", clip.name)
        wait("the end of the row") { app.audioImport.progress.value == null }
    }

    @Test fun whoOpensARecordingMeanwhileIsNotMoved() {
        val other = app.clips.import("Other.wav") { (wavHeader(SAMPLE_RATE.toLong()) + ByteArray(2 * SAMPLE_RATE) { 3 }).inputStream() }
        assertTrue(import(12, 600))
        val elsewhere = Selection(other.id)
        instrumentation.runOnMainSync { app.selection.value = elsewhere }
        assertNull("opened too late", app.audioImport.progress.value?.clip)
        wait("the recording") { app.audioImport.progress.value?.clip != null }
        wait("the end of the row") { app.audioImport.progress.value == null }
        assertEquals(elsewhere, app.selection.value)
        assertEquals(2, added().size)
    }

    @Test fun aCancelLeavesNothingInTheLibrary() {
        assertTrue(import(13, 600))
        app.audioImport.cancel()
        wait("the end") { app.audioImport.progress.value == null }
        assertTrue(added().isEmpty())
        assertEquals(Selection(), app.selection.value)
        assertNull(app.notices.value)
    }
}
