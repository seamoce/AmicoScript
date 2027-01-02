package org.amicoscript.phase0

import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
class SwipeActionsUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as PhaseApp
    private val automation get() = instrumentation.uiAutomation
    private val title = "Synthetic swipe recording"
    private val secondTitle = "Second synthetic recording"

    @Test fun librarySwipesRevealActionsWithoutEditingOrDeleting() = withRecording { clip ->
        val other = recording(secondTitle)
        app.changed()
        try {
            await("both library recordings") { node(title) != null && node(secondTitle) != null }
            val firstRow = rowBounds(title)
            val secondRow = rowBounds(secondTitle)
            swipe(title, towardsEnd = false)
            await("Move and Delete are revealed") { action(R.string.move_to_folder) != null && action(R.string.delete_recording) != null }
            assertColumn(firstRow, R.string.move_to_folder, leading = false, fromOuter = 1)
            assertColumn(firstRow, R.string.delete_recording, leading = false)
            assertNotNull(app.clips.get(clip.id))
            assertNull(node(R.string.delete_title))

            // Opening a different row closes the first rail.
            swipe(secondTitle, towardsEnd = true)
            await("only the second rail is open") { action(R.string.rename) != null && action(R.string.delete_recording) == null }
            assertColumn(secondRow, R.string.rename, leading = true)
            tap(action(R.string.rename)!!)
            await("existing rename editor") { findNode { it.isEditable }?.text?.toString() == secondTitle }
            tap(R.string.close)

            swipe(title, towardsEnd = false)
            await("Delete is revealed again") { action(R.string.delete_recording) != null }
            // Still tappable outside the circle, close to the corner of the column.
            tap(action(R.string.move_to_folder)!!, corner = true)
            await("existing Move to folder sheet") { node(R.string.no_folder) != null }
            back()
            await("library after canceling Move") { node(title) != null && node(R.string.no_folder) == null }

            swipe(title, towardsEnd = false)
            await("Delete is revealed after canceling Move") { action(R.string.delete_recording) != null }
            tap(action(R.string.delete_recording)!!)
            await("delete confirmation") { node(R.string.delete_title) != null && node(app.getString(R.string.delete_detail, title)) != null }
            tap(R.string.cancel)
            await("cancel keeps the recording") { node(title) != null }
            assertNotNull(app.clips.get(clip.id))

            // The accessibility action works with the rail closed; long press still enters selection.
            val row = requireNotNull(clickable(node(title)))
            val rename = row.actionList.single { it.label == app.getString(R.string.rename) }
            assertTrue(row.performAction(rename.id))
            await("rename without swiping") { findNode { it.isEditable }?.text?.toString() == title }
            tap(R.string.close)
            val bounds = rowBounds(title)
            val x = bounds.centerX()
            val y = bounds.centerY()
            shell("input swipe $x $y $x $y 700")
            await("selection mode without row shortcuts") {
                node(R.string.clear_selection) != null &&
                    clickable(node(title))?.actionList?.none { it.label == app.getString(R.string.delete_recording) } == true
            }
            swipe(title, towardsEnd = false)
            assertNull(action(R.string.delete_recording))
            assertNotNull(node(R.string.clear_selection))
        } finally {
            remove(other)
        }
    }

    @Test fun momentSwipeCanEditTheNoteOrRemoveJustTheBookmark() = withRecording { clip ->
        val bookmark = "Synthetic swipe bookmark"
        val note = "Keep this synthetic note"
        val line = Line(1.0, 2.0, "Synthetic transcript for swipe actions.", id = 0)
        val run = app.journal.create(clip.id, clip.duration, "test-model", "test-revision")
            .let { app.journal.commit(it, Stitched(listOf(line), emptyList()), Decoded(listOf(line)), Window.at(0, clip.duration), 1.0) }
        app.journal.saveMoment(Moment(clip = clip.id, at = line.start, bookmarked = true, name = bookmark, note = note))
        app.changed()
        app.selection.value = Selection(clip.id, run.id)
        tap(R.string.moments_title)
        await("bookmarked moment") { node(bookmark) != null }

        swipe(bookmark, towardsEnd = false)
        await("Remove bookmark is revealed") { action(R.string.bookmark_remove) != null }
        automation.waitForIdle(350, 4_000)
        back()
        await("Back closes the rail without leaving Moments") { node(bookmark) != null && action(R.string.bookmark_remove) == null }
        assertTrue(app.journal.moments(clip.id).single().bookmarked)

        swipe(bookmark, towardsEnd = true)
        await("Rename bookmark and Edit note are revealed") { action(R.string.bookmark_rename) != null && action(R.string.note_edit) != null }
        tap(action(R.string.note_edit)!!)
        await("existing note editor") { findNode { it.isEditable }?.text?.toString() == note }
        tap(R.string.save)
        await("Moments after saving the note") { node(bookmark) != null && findNode { it.isEditable } == null }

        swipe(bookmark, towardsEnd = false)
        await("Remove bookmark is revealed again") { action(R.string.bookmark_remove) != null }
        tap(action(R.string.bookmark_remove)!!)
        await("just the note remains") {
            app.journal.moments(clip.id).singleOrNull()?.let { !it.bookmarked && it.note == note } == true && node(note) != null
        }
    }

    @Test fun lineSwipeOffersItsActionsAndAddsABookmark() = withRecording { clip ->
        val text = "A short line."
        val line = Line(1.0, 2.0, text, id = 0)
        val run = app.journal.create(clip.id, clip.duration, "test-model", "test-revision")
            .let { app.journal.commit(it, Stitched(listOf(line), emptyList()), Decoded(listOf(line)), Window.at(0, clip.duration), 1.0) }
        app.changed()
        app.selection.value = Selection(clip.id, run.id)
        val row = rowBounds(text)

        swipe(text, towardsEnd = true)
        await("Note and Correct are revealed") { action(R.string.note_write) != null && action(R.string.correct_line) != null }
        assertColumn(row, R.string.note_write, leading = true)
        assertColumn(row, R.string.correct_line, leading = true, fromOuter = 1)
        automation.waitForIdle(350, 4_000)
        back()
        await("Back closes the line without leaving the reader") { node(text) != null && action(R.string.note_write) == null }

        swipe(text, towardsEnd = false)
        await("Bookmark is revealed, without Voice") { action(R.string.bookmark_add) != null && action(R.string.speaker_choose_voice) == null }
        assertColumn(row, R.string.bookmark_add, leading = false)
        tap(action(R.string.bookmark_add)!!, corner = true)
        await("the line is bookmarked") { app.journal.moments(clip.id).singleOrNull()?.bookmarked == true }
    }

    private fun withRecording(test: (Clip) -> Unit) {
        val clip = recording(title)
        val previous = app.selection.value
        app.selection.value = Selection()
        app.changed()
        val activity = instrumentation.startActivitySync(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            test(clip)
        } finally {
            instrumentation.runOnMainSync { activity.finish(); app.selection.value = previous }
            remove(clip)
        }
    }

    private fun recording(name: String): Clip {
        val frames = 4L * SAMPLE_RATE
        return app.clips.import("$name.wav", UUID.randomUUID().toString()) { (wavHeader(frames) + ByteArray((frames * 2).toInt())).inputStream() }
    }

    private fun remove(clip: Clip) {
        app.journal.removeClip(clip.id)
        app.clips.hideForRemoval(clip.id)
        app.clips.eraseRemovedFiles(clip.id)
        app.changed()
    }

    private fun rowBounds(label: String): Rect {
        await("row for $label") { clickable(node(label))?.isEnabled == true }
        automation.waitForIdle(350, 4_000)
        // The library and the reader may both show it, or neither, while one leaves for the other.
        var row: AccessibilityNodeInfo? = null
        await("row for $label at rest") { clickable(node(label)).also { row = it } != null }
        return Rect().also(row!!::getBoundsInScreen)
    }

    private val rtl get() = app.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL

    private fun dp(value: Int) = (value * app.resources.displayMetrics.density).roundToInt()

    private fun assertColumn(row: Rect, label: Int, leading: Boolean, fromOuter: Int = 0) {
        val bounds = Rect().also(requireNotNull(action(label))::getBoundsInScreen)
        assertEquals(dp(72), bounds.width())
        assertEquals(row.top, bounds.top)
        assertEquals(row.bottom, bounds.bottom)
        assertTrue(bounds.height() >= dp(48))
        val edgeGap = if (leading != rtl) bounds.left - row.left else row.right - bounds.right
        assertEquals(dp(8) + fromOuter * dp(72), edgeGap)
    }

    private fun swipe(label: String, towardsEnd: Boolean) {
        val bounds = rowBounds(label)
        val left = bounds.left + bounds.width() / 12
        val right = bounds.right - bounds.width() / 12
        val toRight = towardsEnd != rtl
        val (from, to) = if (toRight) left to right else right to left
        shell("input swipe $from ${bounds.centerY()} $to ${bounds.centerY()} 320")
    }

    private fun tap(label: Int) = await("click ${app.getString(label)}") {
        clickable(node(label))?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }

    private fun tap(node: AccessibilityNodeInfo, corner: Boolean = false) {
        val bounds = Rect().also(node::getBoundsInScreen)
        val x = if (corner) bounds.left + dp(5) else bounds.centerX()
        val y = if (corner) bounds.top + dp(10) else bounds.centerY()
        shell("input tap $x $y")
    }

    private fun back() = shell("input keyevent KEYCODE_BACK")

    private fun shell(command: String) {
        ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).use { it.readBytes() }
    }

    private fun clickable(node: AccessibilityNodeInfo?) = generateSequence(node) { it.parent }.firstOrNull { it.isClickable }

    private fun action(label: Int) = clickable(findNode { it.contentDescription == app.getString(label) })?.takeIf { it.isEnabled }
    private fun node(label: Int) = node(app.getString(label))
    private fun node(label: String) = findNode { it.text?.lines()?.contains(label) == true || it.contentDescription == label }

    private val clears = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE

    private fun findNode(predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        fun find(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            // Before Android 14 the cache can't be cleared: read each node again.
            if (node == null || !clears && !node.refresh()) return null
            if (node.isVisibleToUser && predicate(node)) return node
            for (i in 0 until node.childCount) find(node.getChild(i))?.let { return it }
            return null
        }
        // Rail animations move and remove virtual nodes; don't assert against stale cached bounds or actions.
        if (clears) automation.clearCache()
        return find(automation.rootInActiveWindow)
    }

    private fun await(description: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 8_000
        while (!condition()) {
            if (SystemClock.elapsedRealtime() >= deadline) {
                val visible = mutableListOf<String>()
                findNode { node ->
                    node.contentDescription?.let { visible += "$it (enabled=${clickable(node)?.isEnabled})" }
                    false
                }
                fail("$description. Visible controls: ${visible.joinToString()}")
            }
            SystemClock.sleep(70)
        }
    }
}
