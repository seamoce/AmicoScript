package org.amicoscript.phase0

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import java.io.File
import java.time.Duration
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

/** What sits above the recordings: Import in the search bar, and a filter that is always in reach. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = android.app.Application::class, sdk = [34], qualifiers = "w360dp-h700dp-mdpi")
class LibraryHeaderTest {
    private val clip = Clip("clip-0", "Invented.wav", "", SAMPLE_RATE.toLong(), 0.0, 0, File(""), File(""))
    private var clips by mutableStateOf(listOf(clip))
    private var filter by mutableStateOf(LibraryFilter())
    private var picked by mutableStateOf<List<String>?>(null)
    private var text by mutableStateOf(1f)
    private var width by mutableStateOf(360.dp)
    private val taps = mutableListOf<String>()
    private val controller by lazy { Robolectric.buildActivity(ComponentActivity::class.java).setup() }

    @Before fun show() {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        controller.get().setContent { MaterialTheme(colorScheme = notebookLight, shapes = notebookShapes, typography = notebookType) {
            CompositionLocalProvider(LocalDensity provides Density(1f, text)) { Box(Modifier.size(width, 700.dp)) { Column {
                NotebookLibrary(null, listOf(clip), clips, clips.map { LibraryEntry(it, null, null) }, rememberLazyListState(), rememberLazyListState(), emptyList(), null, { }, busy = false, notificationControls = true,
                    search = false, query = remember { TextFieldState() }, onSearch = { }, onOpen = { }, onImport = { taps += "import" }, onModels = { }, onSettings = { }, onNotifications = { },
                    resumeDraft = { }, saveDraft = { }, discardDraft = { }, organization = LibraryOrganization(), filter = filter, onFilter = { taps += "filter" }, onTag = { },
                    folders = false, onFolders = { }, onPlace = { }, onOrganize = { }, picked = picked, onPick = { }, onRename = { }, onDelete = { }, inView = false,
                    tips = null, update = null, postponeUpdate = { }, downloadUpdate = { }, restartUpdate = { })
            } } }
        } }
    }

    @After fun close() { controller.close(); settle() }

    private fun settle() = repeat(30) { Snapshot.sendApplyNotifications(); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)) }

    private fun nodes(): List<SemanticsNode> {
        settle()
        fun root(view: View): RootForTest? = view as? RootForTest
            ?: (view as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { root(group.getChildAt(it)) } }
        fun all(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::all)
        return all(root(controller.get().window.decorView)!!.semanticsOwner.rootSemanticsNode)
    }

    private fun button(label: Int) = nodes().filter { it.config.getOrNull(SemanticsActions.OnClick) != null &&
        it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(controller.get().getString(label)) == true }.also { assertTrue("once at most", it.size < 2) }.singleOrNull()
    private fun SemanticsNode.tap() = config[SemanticsActions.OnClick].action!!()
    private fun SemanticsNode.off() = SemanticsProperties.Disabled in config

    @Test fun importIsInTheBarAndTheFilterIsBesideTheViewSwitch() {
        val import = requireNotNull(button(R.string.import_audio))
        val filter = requireNotNull(button(R.string.filter_tags))
        val folders = requireNotNull(button(R.string.view_folders))
        for (it in listOf(import, filter)) assertTrue("a full touch area", it.touchBoundsInRoot.width >= 48f && it.touchBoundsInRoot.height >= 48f)
        assertTrue("the bar is above", import.boundsInRoot.bottom <= filter.boundsInRoot.top)
        assertEquals("one line", folders.boundsInRoot.center.y, filter.boundsInRoot.center.y, 1f)
        assertEquals("nothing in between", 120f, filter.boundsInRoot.bottom, 1f)
        import.tap()
        filter.tap()
        assertEquals(listOf("import", "filter"), taps)
    }

    @Test fun aChosenTagKeepsTheFilterInReachEvenWithNothingFound() {
        filter = LibraryFilter(tags = listOf("lavoro"))
        requireNotNull(button(R.string.filter_tags)).tap()
        clips = emptyList()
        requireNotNull(button(R.string.filter_tags)).tap()
        assertEquals(listOf("filter", "filter"), taps)
    }

    @Test fun anOpenFolderHasOneFilterToo() {
        filter = LibraryFilter(LibraryPlace(null))
        assertNotNull(button(R.string.filter_tags))
        filter = LibraryFilter(LibraryPlace(null), listOf("lavoro"))
        assertNotNull(button(R.string.filter_tags))
    }

    @Test fun selectingTurnsTheFilterOff() {
        assertFalse(requireNotNull(button(R.string.filter_tags)).off())
        picked = emptyList()
        assertTrue(requireNotNull(button(R.string.filter_tags)).off())
    }

    @Test fun theHintStaysOnOneLine() {
        fun hint() = nodes().mapNotNull { it.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text }.first { it.startsWith("Search") }
        assertEquals("Search recordings", hint())
        width = 320.dp
        assertEquals("Search", hint())
        width = 360.dp
        text = 2f
        assertEquals("Search", hint())
    }

    @Test @Config(qualifiers = "it-w360dp-h700dp-mdpi") fun theItalianHintFitsToo() {
        assertTrue(nodes().any { it.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text == "Cerca registrazioni" })
    }
}
