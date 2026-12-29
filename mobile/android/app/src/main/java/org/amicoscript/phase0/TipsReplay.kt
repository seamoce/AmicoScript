package org.amicoscript.phase0

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import java.io.File
import kotlin.math.abs
import kotlin.math.sin

/** The tips again, one after another, over an example. It reads and changes nothing of the user's, not even which tips were shown. */
@Composable
internal fun TipsReplay(app: PhaseApp, palette: ReadingPalette, leave: () -> Unit) {
    var step by rememberSaveable { mutableIntStateOf(0) }
    val tip = Tip.entries[step]
    val last = step == Tip.entries.lastIndex
    val targets = remember { TipTargets() }
    val clips = exampleClips()
    fun next() { if (last) leave() else step++ }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).clearAndSetSemantics { }) {
            // No Scaffold here to set it, and the default is black in the dark theme too.
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
                Crossfade(tip == Tip.Pinch, animationSpec = tween(200), label = "example") { reader ->
                    if (reader) ExampleReader(app, clips[1], palette, targets, ::next) else ExampleLibrary(app, clips, targets)
                }
            }
        }
        Spotlight(tip, targets, if (last) R.string.done else R.string.intro_next, ::next, leave,
            closeLabel = if (last) null else R.string.close, onLit = ::next)
    }
}

@Composable
private fun exampleClips(): List<Clip> {
    val titles = stringArrayResource(R.array.example_titles)
    val now = remember { System.currentTimeMillis() }
    return remember(titles.toList()) {
        val nowhere = File("")
        val minutes = listOf(47.2, 12.5, 84.1, 2.3)
        titles.mapIndexed { i, title ->
            Clip("example-$i", title, "", (minutes[i] * 60 * SAMPLE_RATE).toLong(), 0.0, 0, nowhere, nowhere, now - i * 9 * 86_400_000L, title)
        }
    }
}

/** The real library with invented recordings. Its lit buttons lead to the next tip. */
@Composable
private fun ExampleLibrary(app: PhaseApp, clips: List<Clip>, targets: TipTargets) {
    val texts = stringArrayResource(R.array.example_texts)
    val entries = remember(clips) { clips.mapIndexed { i, clip ->
        LibraryEntry(clip, Run(clip.id, clip.id, "", "", CHECKPOINT_VERSION, clip.duration, Int.MAX_VALUE, 1, 0.0), Line(0.0, 5.0, texts[i]))
    } }
    Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 680.dp).fillMaxSize()) {
            NotebookLibrary(app, clips, clips, entries, rememberLazyListState(), rememberLazyListState(), emptyList(), null, { }, busy = false, notificationControls = true,
                search = false, query = "", onSearch = { }, onQuery = { }, onOpen = { }, onImport = { }, onModels = { }, onSettings = { }, onNotifications = { },
                resumeDraft = { }, saveDraft = { }, discardDraft = { }, organization = LibraryOrganization(), filter = LibraryFilter(), onFilter = { }, onTag = { },
                folders = false, onFolders = { }, onPlace = { }, onOrganize = { }, picked = null, onPick = { }, onRename = { }, onDelete = { }, inView = false,
                tips = targets, update = null, postponeUpdate = { }, downloadUpdate = { }, restartUpdate = { })
        }
        Box(Modifier.widthIn(max = 680.dp).fillMaxSize().padding(16.dp), contentAlignment = Alignment.BottomEnd) {
            ExtendedFloatingActionButton({ }, shape = CircleShape, containerColor = cobalt, contentColor = Color.White) {
                NotebookIcon(Glyph.Mic)
                Spacer(Modifier.width(12.dp))
                Text(stringResource(R.string.record))
            }
        }
    }
}

/** The real player over a recording that is not there, so it makes no sound. A pinch leads on, like a tap. */
@Composable
private fun ExampleReader(app: PhaseApp, clip: Clip, palette: ReadingPalette, targets: TipTargets, next: () -> Unit) {
    val words = stringArrayResource(R.array.example_words)
    val lines = remember(words.toList()) { words.mapIndexed { i, text -> Line(i * 5.0, i * 5.0 + 4, text, id = i) } }
    val waveform = remember { List(256) { (.25f + .75f * abs(sin(it * .9f) * sin(it * .23f + 1))) } }
    val wide = phoneLandscape()
    val sheet = remember { ReaderSheet(mutableStateOf(ReaderPosition.Open), mutableStateOf(ReaderPosition.Open)) }
    val playback = remember { ReaderPlayback(Silence, clip.pcm, (clip.duration * 1000).toLong(), 9_000, 1f, { }, { }, { }, { }) }
    val shown = remember { mutableFloatStateOf(1f) }
    Column(Modifier.fillMaxSize()) {
        Spacer(Modifier.fillMaxWidth().background(palette.field).windowInsetsTopHeight(WindowInsets.statusBars))
        Box(Modifier.weight(1f).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))) {
            ReaderPlayer(app, clip, waveform, closing = false, continued = true, arrived = true, request = null, initialPosition = 9_000, enabled = true, compact = false, wide = wide,
                palette, speed = 1f, onSpeed = { }, onPosition = { }, zoom = rememberWaveZoom(clip), onSeek = { }, onPinched = next, reportError = { }, onSampleEnd = { },
                onBack = { }, onExport = { }, menu = { NotebookIconButton(Glyph.More, R.string.more) { } }, tips = targets, shownPart = if (wide) PlayerPart.Whole else PlayerPart.Large,
                example = playback) { _, player ->
                ReaderSheetLayout(wide, sheet, palette, { 1f }, 32.dp, shown, player, play = { ReaderPlayButton(false, true, it, sheet, shown) { } }) {
                    if (wide) Spacer(Modifier.height(12.dp)) else DrawerHandle(sheet, palette)
                    ReaderTabs(ReaderTab.Transcript, wide, hasSummary = true) { }
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        lines.forEachIndexed { i, line ->
                            TranscriptRow(line, palette, highlight = i == 1, emptyList(), null, speaker = null, me = false, bookmark = null, hasNote = false, play = null, longPress = null)
                        }
                    }
                }
            }
        }
    }
}

private object Silence : ReaderAudio {
    override val position = 9_000L
    override val playWhenReady = false
    override val state = ReaderAudio.State.Ready
    override fun open(position: Long, listener: ReaderAudio.Listener) = Unit
    override fun seekTo(position: Long) = Unit
    override fun play() = Unit
    override fun pause() = Unit
    override fun speed(speed: Float) = Unit
    override fun close() = Unit
}
