package org.amicoscript.phase0

import android.app.Notification
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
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

/**
 * Opt-in checks of the line through the real service, with invented noise: put the pinned files of TinyASR in the debug app's files/[tinyInput] folder.
 * What the model writes does not matter here.
 */
@RunWith(AndroidJUnit4::class)
class QueueServiceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext.applicationContext as PhaseApp
    private val queue get() = app.transcriptionQueue
    private val model get() = app.models.get("tinyasr-en-es-it-pt")
    private val made = mutableListOf<String>()
    private var opened = false

    @Before fun open() {
        val input = InstrumentationRegistry.getArguments().getString("tinyInput")
        assumeTrue("supply tinyInput", !input.isNullOrBlank())
        app.models.installLocal(model) { url -> File(File(app.filesDir, requireNotNull(input)), url.substringAfter("/resolve/${model.commit}/")) }
        if (Build.VERSION.SDK_INT >= 33) instrumentation.uiAutomation.grantRuntimePermission(app.packageName, "android.permission.POST_NOTIFICATIONS")
        // Not startActivitySync: it waits for a still screen, and the welcome never is.
        shell("am start -n ${app.packageName}/${MainActivity::class.java.name}")
        opened = true
        wait("the app on screen") { app.visible }
    }

    @After fun close() {
        if (!opened) return
        instrumentation.runOnMainSync { app.pauseTranscription() }
        wait("the end") { app.transcription.value == null }
        made.forEach { queue.drop(it); app.clips.hideForRemoval(it); app.journal.removeClip(it); app.clips.eraseRemovedFiles(it) }
        instrumentation.runOnMainSync { queue.resume() }
        shell("input keyevent KEYCODE_HOME")
        wait("the background") { !app.visible }
    }

    private fun noise(seed: Long, seconds: Int): Clip {
        val samples = ByteArray(seconds * SAMPLE_RATE * 2).also(Random(seed)::nextBytes)
        for (high in 1 until samples.size step 2) samples[high] = (samples[high] / 8).toByte() // Not at full volume.
        return app.clips.import("Invented $seed.wav") { (wavHeader(seconds.toLong() * SAMPLE_RATE) + samples).inputStream() }.also { made += it.id }
    }
    private fun wait(what: String, condition: () -> Boolean) {
        val started = SystemClock.elapsedRealtime()
        while (!condition()) { check(elapsed(started) < 60) { "$what: ${app.notices.value}, ${app.transcription.value}, ${queue.state.value}" }; SystemClock.sleep(10) }
    }
    private fun ask(clip: Clip): Boolean {
        var inLine = false
        instrumentation.runOnMainSync { inLine = app.transcribe(Waiting(clip.id, model.id, Waiting.Kind.New)) }
        return inLine
    }
    private fun run(clip: Clip) = app.journal.runsFor(clip.id).singleOrNull()
    private fun notification(): Notification? = app.notifications.activeNotifications.firstOrNull { it.id == ASR_NOTIFICATION }?.notification
    private fun shell(command: String) =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { it.readBytes() }
    private fun goHome() {
        shell("input keyevent KEYCODE_HOME")
        wait("the background") { !app.visible }
    }

    @Test fun theLineGoesOnInTheBackgroundUnderItsNotification() {
        val a = noise(1, 60)
        val b = noise(2, 60)
        assertFalse(ask(a))
        assertTrue(ask(b))
        wait("the notification") { notification() != null }
        assertEquals(1, notification()?.actions?.size)
        assertNotEquals(0, notification()!!.flags and Notification.FLAG_FOREGROUND_SERVICE)
        goHome()
        wait("the second recording") { app.transcription.value?.clip == b.id || run(b) != null }
        assertFalse(app.visible)
        wait("both transcripts") { run(a)?.done == true && run(b)?.done == true && app.transcription.value == null }
        assertEquals(QueueState(), queue.state.value)
        wait("no notification left") { notification() == null }
    }

    @Test fun pauseInTheNotificationKeepsTheVersionToResume() {
        val a = noise(3, 240)
        val b = noise(4, 30)
        ask(a); ask(b)
        wait("the first checkpoint") { (run(a)?.cursor ?: 0) >= 1 }
        notification()!!.actions.single().actionIntent.send()
        wait("the pause") { app.transcription.value == null }
        val paused = requireNotNull(run(a))
        assertFalse("Paused too late", paused.done)
        assertEquals(Waiting(a.id, model.id, Waiting.Kind.Resume, paused.id), queue.state.value.unfinished)
        assertEquals(listOf(a.id, b.id), queue.state.value.waiting.map(Waiting::clip))
        wait("no notification left") { notification() == null }
        assertNull(run(b))
        instrumentation.runOnMainSync { queue.resume() }
        wait("the rest") { run(a)?.done == true && run(b)?.done == true && app.transcription.value == null }
        assertEquals(paused.id, run(a)?.id)
    }

    @Test fun aModelIsTestedBetweenTwoRecordingsWithTheAppInTheBackground() {
        val a = noise(5, 60)
        val b = noise(6, 30)
        ask(a); ask(b)
        goHome()
        // Only the state of a test: nothing is downloaded.
        app.preparation.state.value = Preparation.Working(model.id, true, waitingForSlot = true)
        try {
            wait("the rest between the two") { run(a)?.done == true && app.transcription.value == null }
            assertNull("nothing else gets in between", app.claim(READER_SUMMARY, ""))
            val slot = requireNotNull(app.claim("model", ""))
            SystemClock.sleep(500)
            assertNull(run(b))
            assertNotNull("the service stays up", notification())
            app.release(slot)
        } finally { app.preparation.state.value = null }
        wait("the second recording") { run(b)?.done == true && app.transcription.value == null }
        assertFalse(app.visible)
    }
}
