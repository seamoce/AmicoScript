package org.amicoscript.phase0

import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class RetranscribeLanguageUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as PhaseApp
    private val automation get() = instrumentation.uiAutomation

    @Test fun theReaderOpensAnAutomaticChoiceAndOnlyCompatibleModelsKeepItalian() {
        val id = UUID.randomUUID().toString()
        val frames = 4L * SAMPLE_RATE
        val wav = wavHeader(frames) + ByteArray((frames * 2).toInt())
        val clip = app.clips.import("Synthetic language choice", id) { wav.inputStream() }
        val line = Line(1.0, 2.0, "Synthetic transcript.")
        val run = app.journal.create(clip.id, clip.duration, ModelGuide.Base.id, "test-revision").let {
            app.journal.commit(it, Stitched(listOf(line), emptyList()), Decoded(listOf(line)), Window.at(0, clip.duration), 1.0)
        }
        val previous = app.selection.value
        app.selection.value = Selection(id, run.id)
        val activity = instrumentation.startActivitySync(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val language = activity.getString(R.string.spoken_language)
        val auto = activity.getString(R.string.spoken_language_auto)
        val italian = spokenLanguageName("it", activity.resources.configuration.locales[0])
        try {
            click(activity.getString(R.string.more))
            click(activity.getString(R.string.transcribe_again))
            bringIntoView(ModelGuide.Base.displayName, forward = false)
            click(ModelGuide.Base.displayName)
            bringIntoView(language)
            await("Automatic is the default") { nodeContaining(language, auto) != null }
            click(language)
            await("Automatic is selected in the list") { nodeContaining(auto)?.isSelected == true }
            click(italian)
            await("Italian appears on the row") { nodeContaining(language, italian) != null }

            bringIntoView(ModelGuide.Cohere.displayName, forward = false)
            click(ModelGuide.Cohere.displayName)
            bringIntoView(language)
            await("Cohere keeps Italian") { nodeContaining(language, italian) != null }
            bringIntoView(ModelGuide.Parakeet.displayName, forward = false)
            click(ModelGuide.Parakeet.displayName)
            bringIntoView(activity.getString(R.string.spoken_language_automatic_only))
            await("Parakeet returns to Automatic and cannot open the list") {
                nodeContaining(language, auto)?.isClickable == false
            }
            bringIntoView(activity.getString(R.string.spoken_language_mixed))
            bringIntoView(ModelGuide.Base.displayName, forward = false)
            click(ModelGuide.Base.displayName)
            bringIntoView(language)
            await("Returning to Whisper does not restore a discarded choice") { nodeContaining(language, auto) != null }
            assertEquals(listOf(run.id), app.journal.runsFor(id).map(Run::id))
            assertNull(app.operation.value)
        } finally {
            instrumentation.runOnMainSync { activity.finish(); app.selection.value = previous }
            app.journal.removeClip(id)
            app.clips.hideForRemoval(id)
            app.clips.eraseRemovedFiles(id)
            app.changed()
        }
    }

    private fun bringIntoView(label: String, forward: Boolean = true) = await("scroll to $label") {
        if (nodeContaining(label) != null) true
        else {
            val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            find { node -> node.actionList.any { it.id == action } }?.performAction(action)
            false
        }
    }

    private fun click(label: String) = await("click $label") {
        generateSequence(nodeContaining(label)) { it.parent }.firstOrNull { it.isClickable }
            ?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }

    private fun nodeContaining(vararg labels: String) = find { node ->
        val text = "${node.text ?: ""}\n${node.contentDescription ?: ""}"
        labels.all { it in text }
    }

    private fun find(matches: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        fun walk(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.isVisibleToUser && matches(node)) return node
            for (i in 0 until node.childCount) walk(node.getChild(i))?.let { return it }
            return null
        }
        return walk(automation.rootInActiveWindow)
    }

    private fun await(description: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 8_000
        while (!condition()) {
            if (SystemClock.elapsedRealtime() >= deadline) fail(description)
            SystemClock.sleep(120)
        }
    }
}
