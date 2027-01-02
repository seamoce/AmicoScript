package org.amicoscript.phase0

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SearchBarState
import androidx.compose.material3.SearchBarValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE) // Real text sizes.
class ExpressiveControlsTest {
    private var shown: ActivityController<ComponentActivity>? = null

    /** Compose keeps one frame clock for all tests, so none may leave a frame behind. */
    @After fun leave() {
        shown?.close()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
    }

    private fun show(content: @Composable () -> Unit): () -> List<SemanticsNode> {
        // Frames follow the clock, or a wave would never let it rest.
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().also { shown = it }
        val activity = controller.get()
        activity.setContent { MaterialTheme(colorScheme = notebookLight, shapes = notebookShapes, content = content) }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
        fun root(view: View): RootForTest? = view as? RootForTest
            ?: (view as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { root(group.getChildAt(it)) } }
        val owner = root(activity.window.decorView)!!.semanticsOwner
        fun all(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::all)
        return { Snapshot.sendApplyNotifications(); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500)); all(owner.unmergedRootSemanticsNode) }
    }

    @Test fun choosingATagKeepsItsWidthAndItsName() {
        val chosen = mutableStateOf(false)
        val nodes = show { TagChoice("work", chosen.value, if (chosen.value) "Remove" else "Add") { chosen.value = !chosen.value } }
        fun chip() = nodes().single { it.config.getOrNull(SemanticsActions.OnClick) != null }
        val before = chip()
        assertEquals(false, before.config.getOrNull(SemanticsProperties.Selected))
        assertEquals(listOf("Add"), before.config.getOrNull(SemanticsProperties.ContentDescription))
        val width = before.size.width
        assertTrue(width > 0)
        before.config[SemanticsActions.OnClick].action!!()
        val after = chip()
        assertEquals(true, after.config.getOrNull(SemanticsProperties.Selected))
        assertEquals(listOf("Remove"), after.config.getOrNull(SemanticsProperties.ContentDescription))
        assertEquals(width, after.size.width)
    }

    @Test fun theSwitchDrawingIsNeverASecondTarget() {
        val on = mutableStateOf(false)
        val nodes = show { Row(Modifier.toggleable(on.value, role = Role.Switch) { on.value = it }) { NotebookSwitch(on.value) } }
        repeat(2) {
            val targets = nodes().filter { it.config.getOrNull(SemanticsProperties.Role) != null || it.config.getOrNull(SemanticsActions.OnClick) != null }
            assertEquals(1, targets.size)
            assertEquals(Role.Switch, targets.single().config[SemanticsProperties.Role])
            val before = on.value
            targets.single().config[SemanticsActions.OnClick].action!!()
            assertEquals(!before, on.value)
            assertEquals(ToggleableState(!before), nodes().single { it.config.getOrNull(SemanticsProperties.Role) != null }.config[SemanticsProperties.ToggleableState])
        }
    }

    @Test fun theTranscriptionBarTakesTheSameRoomInEveryState() {
        val bar = mutableStateOf(WorkBar(.4f, moving = true))
        val nodes = show { Box(Modifier.testTag("bar")) { TranscriptionProgress(bar.value, cobalt) } }
        for (next in listOf(WorkBar(.4f, true), WorkBar(null, true), WorkBar(.4f, false), WorkBar(null, false), WorkBar(0f, true), WorkBar(1f, true))) {
            bar.value = next
            val shown = nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == "bar" }
            assertEquals("$next", 10f, shown.size.height / shown.layoutInfo.density.density, .5f)
        }
    }

    @Test fun aBarThatStopsShowsItsMeasureAtOnce() {
        val bar = mutableStateOf(WorkBar(.2f, moving = true))
        val nodes = show { TranscriptionProgress(bar.value, cobalt) }
        fun shown() = nodes().firstNotNullOf { it.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo) }.current
        assertEquals(.2f, shown(), .001f)
        bar.value = WorkBar(.8f, moving = true)
        Snapshot.sendApplyNotifications()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100)) // The tween lasts 900 ms.
        bar.value = WorkBar(.8f, moving = false)
        assertEquals(.8f, shown(), .0001f)
        bar.value = WorkBar(.4f, moving = false)
        assertEquals(.4f, shown(), .0001f)
        bar.value = WorkBar(.9f, moving = true)
        assertTrue("moving again, it eases", shown() in .4f.. .899f)
    }

    @Test fun theSearchFollowsWhoeverOpensIt() {
        val open = mutableStateOf(false)
        lateinit var bar: SearchBarState
        lateinit var scope: CoroutineScope
        val settle = show { scope = rememberCoroutineScope(); bar = rememberLibrarySearch(open.value) { open.value = it } }
        fun settled() { repeat(4) { settle() } }
        settled()
        assertEquals(SearchBarValue.Collapsed, bar.currentValue)
        scope.launch { bar.animateToExpanded() } // A touch on the bar.
        settled()
        assertTrue(open.value)
        scope.launch { bar.animateToCollapsed() } // Back.
        settled()
        assertFalse(open.value)
        open.value = true // The icon of a folder.
        settled()
        assertEquals(SearchBarValue.Expanded, bar.targetValue)
        open.value = false // Another screen took over.
        settled()
        assertEquals(SearchBarValue.Collapsed, bar.currentValue)
        assertFalse(open.value)
    }

    @Test fun aSearchLeftOpenIsStillOpenOnTheWayBack() {
        val open = mutableStateOf(true)
        lateinit var bar: SearchBarState
        val settle = show { bar = rememberLibrarySearch(open.value) { open.value = it } }
        settle()
        assertEquals(SearchBarValue.Expanded, bar.currentValue)
        assertTrue(open.value)
    }

    @Test fun theSearchCountsAsClosedOnlyOnceTheBarIsBack() {
        assertNull(searchChange(SearchBarValue.Collapsed, SearchBarValue.Expanded, open = true))
        assertEquals(false, searchChange(SearchBarValue.Collapsed, SearchBarValue.Collapsed, open = true))
        assertEquals(true, searchChange(SearchBarValue.Expanded, SearchBarValue.Collapsed, open = false))
        assertNull(searchChange(SearchBarValue.Expanded, SearchBarValue.Expanded, open = true))
        assertNull(searchChange(SearchBarValue.Collapsed, SearchBarValue.Collapsed, open = false))
    }

    @Test fun aGroupedMenuClosesBeforeItActsAndScrollsAsOneBlock() {
        val log = mutableListOf<String>()
        val groups = listOf(listOf(MenuEntry(Glyph.List, "Queue", detail = "2") { log += "queue" }, MenuEntry(Glyph.Select, "Select") { log += "select" }),
            listOf(MenuEntry(Glyph.Trash, "Delete", destructive = true) { log += "delete" }))
        val scrolls = mutableStateOf(false)
        val nodes = show { GroupedMenuBlocks(groups, scrolls.value, close = { log += "close" }) }
        for (tall in listOf(false, true)) {
            scrolls.value = tall
            log.clear()
            val entries = nodes().filter { it.config.getOrNull(SemanticsActions.OnClick) != null }
            assertEquals(3, entries.size)
            val density = entries[0].layoutInfo.density.density
            entries.forEach { assertTrue("a full touch area", it.size.height / density >= 47.5f) }
            entries.last().config[SemanticsActions.OnClick].action!!()
            assertEquals(listOf("close", "delete"), log)
            assertEquals(tall, nodes().any { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null })
        }
    }

    @Test fun menuDetailsEndOnTheSameLineInBothDirections() {
        val direction = mutableStateOf(LayoutDirection.Ltr)
        val nodes = show { CompositionLocalProvider(LocalLayoutDirection provides direction.value) {
            GroupedMenuBlocks(listOf(listOf(MenuEntry(Glyph.List, "Queue", detail = "2") { }), listOf(MenuEntry(Glyph.Models, "Models", detail = "38%") { })), false, { })
        } }
        fun inkEnd(text: String): Float {
            val node = nodes().last { it.config.getOrNull(SemanticsProperties.Text)?.any { value -> value.text == text } == true && it.config.getOrNull(SemanticsActions.OnClick) == null }
            val lines = mutableListOf<TextLayoutResult>().also { node.config[SemanticsActions.GetTextLayoutResult].action!!(it) }.single()
            return node.positionInRoot.x + if (direction.value == LayoutDirection.Ltr) lines.getLineRight(0) else lines.getLineLeft(0)
        }
        for (way in LayoutDirection.entries) {
            direction.value = way
            val label = nodes().first { it.config.getOrNull(SemanticsProperties.Text)?.any { value -> value.text == "Queue" } == true && it.config.getOrNull(SemanticsActions.OnClick) == null }.positionInRoot.x
            assertEquals(way.name, inkEnd("2"), inkEnd("38%"), 1.5f)
            assertEquals("the detail is at the far end", way == LayoutDirection.Ltr, inkEnd("2") > label)
        }
    }

    @Test fun theAddButtonIsLowWithAFullTouchArea() {
        var taps = 0
        val nodes = show { AddTagButton("Add") { taps++ } }
        val button = nodes().single { it.config.getOrNull(SemanticsActions.OnClick) != null }
        assertEquals(Role.Button, button.config[SemanticsProperties.Role])
        val density = button.layoutInfo.density.density
        assertEquals(32f, button.size.height / density, .5f)
        assertEquals(48f, button.touchBoundsInRoot.height / density, .5f)
        button.config[SemanticsActions.OnClick].action!!()
        assertEquals(1, taps)
    }
}
