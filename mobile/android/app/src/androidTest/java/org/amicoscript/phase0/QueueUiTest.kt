package org.amicoscript.phase0

import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.amicoscript.phase0.TranscriptionStatus.Phase
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Invented recordings only: nothing is transcribed or written. */
@RunWith(AndroidJUnit4::class)
class QueueUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val clips = listOf("First lesson", "Second lesson", "Third lesson").mapIndexed { index, title ->
        Clip("clip-$index", "$title.m4a", "", 60L * SAMPLE_RATE, 0.0, 0, File("none"), File("none"), title = title)
    }
    private val waiting = clips.drop(1).map { Waiting(it.id, "base", Waiting.Kind.New) }
    private fun now(phase: Phase) = TranscriptionStatus.Current(clips[0].id, "run", .38f, phase)
    private val status = mutableStateOf(TranscriptionStatus(now(Phase.Writing), waiting))
    private val asked = mutableListOf<String>()

    @Test fun theLinePausesResumesAndLosesTheRecordingTakenOut() = show(font = 1f, dark = false) { scenario ->
        press(await(R.string.pause))
        scenario.onActivity { status.value = TranscriptionStatus(now(Phase.Pausing), waiting, paused = true) }
        await(R.string.pause) { !it.isEnabled }
        scenario.onActivity { status.value = TranscriptionStatus(now(Phase.Paused), waiting, paused = true) }
        press(await(R.string.resume))
        press(await(R.string.queue_remove))
        assertEquals(listOf("pause", "resume", waiting[0].clip), asked)
    }

    @Test fun darkListAtDoubleTextScaleKeepsResumeWhenThePausedRecordingIsGone() = show(font = 2f, dark = true) {
        it.onActivity { status.value = TranscriptionStatus(null, waiting, paused = true) }
        await(R.string.queue_next)
        press(await(R.string.resume))
        assertEquals(listOf("resume"), asked)
    }

    @Test fun aRecordingJoinsAndLeavesTheLine() {
        val offer = mutableStateOf<LineOffer>(LineOffer.Join(clips[0].id))
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { it.setContent { MaterialTheme(notebookLight, typography = notebookType) { Surface { Column {
                LineOfferPanel(offer.value, title = { id -> clips.first { clip -> clip.id == id }.title }, enabled = true, join = { asked += "join" }, leave = { asked += "leave" })
            } } } } }
            press(await(R.string.queue_add))
            scenario.onActivity { offer.value = LineOffer.Joined(0, clips[0].id, paused = false) }
            await(R.string.queue_place_first)
            press(await(R.string.queue_remove))
            assertEquals(listOf("join", "leave"), asked)
        }
    }

    private fun show(font: Float, dark: Boolean, check: (ActivityScenario<MainActivity>) -> Unit) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity -> activity.setContent {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, font)) {
                    MaterialTheme(if (dark) notebookDark else notebookLight, typography = notebookType) {
                        Surface { QueueList(status.value, clips, pause = { asked += "pause" }, resume = { asked += "resume" }, remove = { asked += it }) }
                    }
                }
            } }
            check(scenario)
        }
    }

    /** The label can be on the content of the button. */
    private fun press(node: AccessibilityNodeInfo) {
        val button = requireNotNull(generateSequence(node) { it.parent }.firstOrNull { it.isClickable })
        assertTrue(button.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        instrumentation.waitForIdleSync()
    }

    private fun await(label: Int, matches: (AccessibilityNodeInfo) -> Boolean = { true }): AccessibilityNodeInfo {
        val text = context.getString(label)
        val until = SystemClock.uptimeMillis() + 8_000
        while (SystemClock.uptimeMillis() < until) {
            find(instrumentation.uiAutomation.rootInActiveWindow) { it.isVisibleToUser && (it.text?.toString() == text || it.contentDescription?.toString() == text) && matches(it) }?.let { return it }
            SystemClock.sleep(120)
        }
        error("Not on screen: $text")
    }

    private fun find(node: AccessibilityNodeInfo?, accepts: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (node == null || accepts(node)) return node
        return (0 until node.childCount).firstNotNullOfOrNull { find(node.getChild(it), accepts) }
    }
}
