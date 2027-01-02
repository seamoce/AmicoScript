package org.amicoscript.phase0

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import java.time.Duration

/** The queue's button beside the record one: when it is there, what it says, and what stays still. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = android.app.Application::class, sdk = [34])
class QueueShortcutTest {
    private val now = TranscriptionStatus.Current("clip-0", "run", .38f, TranscriptionStatus.Phase.Writing)
    private val line = listOf(Waiting("clip-1", "base", Waiting.Kind.New))
    private var status by mutableStateOf(TranscriptionStatus())
    private var shown by mutableStateOf(true)
    private var room by mutableStateOf(true)
    private var record by mutableStateOf(142.dp) // As wide as Registra at the normal text size.
    private var direction by mutableStateOf(LayoutDirection.Ltr)
    private var opened = 0
    private val controller by lazy { Robolectric.buildActivity(ComponentActivity::class.java).setup() }

    @Before fun show() {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        controller.get().setContent { MaterialTheme(colorScheme = notebookLight, shapes = notebookShapes) {
            CompositionLocalProvider(LocalDensity provides Density(1f), LocalLayoutDirection provides direction) { Box(Modifier.width(328.dp)) {
                RecordControls(shown, status, room, { room = it }, { opened++ }) { if (shown) Box(Modifier.size(record, 56.dp).testTag("record")) }
            } }
        } }
    }

    @After fun close() { controller.close(); settle() }

    /** Half a second, one frame at a time: here nobody tells Compose about a change made during a frame, as a phone does. */
    private fun settle() = repeat(30) { Snapshot.sendApplyNotifications(); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)) }

    private fun nodes(): List<SemanticsNode> {
        settle()
        fun root(view: View): RootForTest? = view as? RootForTest
            ?: (view as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { root(group.getChildAt(it)) } }
        fun all(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::all)
        return all(root(controller.get().window.decorView)!!.semanticsOwner.rootSemanticsNode)
    }

    private fun shortcut() = nodes().filter { it.config.getOrNull(SemanticsActions.OnClick) != null }.also { assertTrue("one button at most", it.size < 2) }.singleOrNull()
    private fun recordPlace() = nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == "record" }.boundsInRoot
    private fun SemanticsNode.state() = config.getOrNull(SemanticsProperties.StateDescription)

    @Test fun itIsThereOnlyWhileTheQueueHasSomethingAndRecordStaysStill() {
        assertNull(shortcut())
        val still = recordPlace()
        val states = listOf(TranscriptionStatus(now), TranscriptionStatus(null, line), TranscriptionStatus(now, line), TranscriptionStatus(null, line, paused = true))
        val said = states.map { status = it; assertEquals(still, recordPlace()); requireNotNull(shortcut()).state() }
        assertEquals("the count and the pause are said", 3, said.toSet().size)
        assertEquals("one is one, at work or waiting", said[0], said[1])
        status = TranscriptionStatus()
        assertNull(shortcut())
        assertEquals(still, recordPlace())
    }

    @Test fun oneTapOpensTheQueueOnce() {
        status = TranscriptionStatus(now, line)
        val button = requireNotNull(shortcut())
        assertTrue("a full touch area", button.touchBoundsInRoot.width >= 48f && button.touchBoundsInRoot.height >= 48f)
        assertEquals("8 dp between the touch areas", 8f, recordPlace().left - button.touchBoundsInRoot.right, 1f)
        button.config[SemanticsActions.OnClick].action!!()
        assertEquals(1, opened)
    }

    @Test fun rightToLeftPutsItOnTheOtherSide() {
        direction = LayoutDirection.Rtl
        status = TranscriptionStatus(now)
        assertEquals(8f, requireNotNull(shortcut()).touchBoundsInRoot.left - recordPlace().right, 1f)
    }

    @Test fun withLargeTextTheQueueGoesBackToTheMenu() {
        status = TranscriptionStatus(now, line)
        assertNotNull(shortcut())
        record = 208.dp
        assertNull(shortcut())
        assertFalse("the menu takes it back", room)
        record = 142.dp
        assertNotNull(shortcut())
        assertTrue(room)
    }

    @Test fun itLeavesWithTheRecordButton() {
        status = TranscriptionStatus(now, line)
        assertNotNull(shortcut())
        shown = false
        assertNull(shortcut())
    }
}
