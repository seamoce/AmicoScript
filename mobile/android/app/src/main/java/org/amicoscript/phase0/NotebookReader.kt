package org.amicoscript.phase0

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.RandomAccessFile
import kotlin.math.abs

@Composable
internal fun TranscribingScreen(clip: Clip, run: Run?, lines: List<Line>, preparing: Boolean, pausing: Boolean,
                               backgroundControls: Boolean, palette: ReadingPalette, pause: () -> Unit) {
    val list = rememberLazyListState()
    var following by remember { mutableStateOf(true) }
    val userScroll = remember { stopFollowing { following = false } }
    LaunchedEffect(lines.size) {
        if (following && lines.isNotEmpty() && list.layoutInfo.visibleItemsInfo.none { it.index == lines.size }) {
            list.scrollToItem(lines.size)
        }
    }
    Column(Modifier.fillMaxSize().background(palette.paper).padding(horizontal = 24.dp)) {
        LazyColumn(Modifier.weight(1f).nestedScroll(userScroll), state = list,
            contentPadding = PaddingValues(top = 24.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item {
                Text(recordingTitle(clip), Modifier.semantics { heading() }, fontFamily = literata, fontWeight = FontWeight.Medium,
                    fontSize = 34.sp, lineHeight = 41.sp, color = palette.ink)
                Spacer(Modifier.height(16.dp))
                val committed = run?.completedSeconds ?: 0.0
                val fraction = (committed / clip.duration).toFloat().coerceIn(0f, 1f)
                val status = when {
                    pausing -> stringResource(R.string.pausing)
                    preparing -> stringResource(R.string.loading_model)
                    else -> stringResource(R.string.transcribing_progress, (100 * fraction).toInt(), notebookTime(committed), notebookTime(clip.duration))
                }
                Text(status, fontWeight = FontWeight.Medium, color = palette.accent)
                Spacer(Modifier.height(8.dp))
                if (preparing) LinearProgressIndicator(Modifier.fillMaxWidth(), color = palette.accent, trackColor = palette.surfaceAlt)
                else LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth(), color = palette.accent, trackColor = palette.surfaceAlt)
            }
            itemsIndexed(lines, key = { _, line -> line.id }) { _, line ->
                Text(line.text, fontFamily = literata, fontSize = 20.sp, lineHeight = 31.sp, color = palette.ink)
            }
            item {
                Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    listOf(1f, .94f, 1f, .88f, .56f).forEach { width ->
                        Box(Modifier.fillMaxWidth(width).height(14.dp).background(palette.surfaceAlt, CircleShape))
                    }
                }
            }
        }
        Text(stringResource(if (backgroundControls) R.string.transcription_background else R.string.transcription_foreground), color = palette.muted)
        Button(onClick = pause, enabled = !pausing, modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 16.dp).heightIn(min = 52.dp),
            colors = ButtonDefaults.buttonColors(containerColor = palette.surfaceAlt, contentColor = palette.ink)) {
            Text(stringResource(if (pausing) R.string.pausing else R.string.pause))
        }
    }
}

@Composable
internal fun NotebookReader(clip: Clip, lines: List<Line>, initialLine: Int?, enabled: Boolean, palette: ReadingPalette,
                            onBack: () -> Unit, onExport: (() -> Unit)?, reportError: () -> Unit,
                            menu: @Composable () -> Unit, controls: (@Composable () -> Unit)?) {
    val list = rememberLazyListState()
    var following by rememberSaveable { mutableStateOf(true) }
    val userScroll = remember { stopFollowing { following = false } }
    var request by remember { mutableStateOf<SeekRequest?>(null) }
    var serial by remember { mutableIntStateOf(0) }
    var position by rememberSaveable { mutableLongStateOf(-1L) }
    var handledSearchLine by rememberSaveable { mutableStateOf<Int?>(null) }
    val activeIndex = remember(lines, position) {
        if (position < 0L) -1 else {
            val result = lines.binarySearch { it.start.compareTo(position / 1000.0) }
            if (result >= 0) result else -result - 2
        }
    }
    val skip = if (controls != null) 1 else 0
    LaunchedEffect(initialLine, lines) {
        if (initialLine != null && initialLine != handledSearchLine) {
            val index = lines.indexOfFirst { it.id == initialLine }
            if (index >= 0) {
                list.scrollToItem(index + skip)
                request = SeekRequest((lines[index].start * 1000).toLong(), false, ++serial)
                handledSearchLine = initialLine
            }
        }
    }
    LaunchedEffect(activeIndex, following) {
        if (activeIndex >= 0 && following && list.layoutInfo.visibleItemsInfo.none { it.index == activeIndex + skip }) {
            list.scrollToItem(activeIndex + skip)
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(palette.field)) {
        val compact = maxHeight < 430.dp
        Column(Modifier.fillMaxSize()) {
            ReaderPlayer(clip, request, position, enabled, compact, palette, onPosition = { position = it }, reportError = reportError,
                onBack = onBack, onExport = onExport, menu = menu)
            Surface(Modifier.fillMaxWidth().weight(1f), color = palette.canvas, contentColor = palette.ink,
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
                Box(Modifier.fillMaxSize()) {
                    LazyColumn(Modifier.fillMaxSize().nestedScroll(userScroll), state = list,
                        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 14.dp, bottom = 60.dp)) {
                        if (controls != null) item(key = "controls") { Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) { controls() } }
                        itemsIndexed(lines, key = { _, line -> line.id }) { index, line ->
                            TranscriptRow(line, palette, index == activeIndex, if (enabled) ({
                                following = true
                                request = SeekRequest((line.start * 1000).toLong(), true, ++serial)
                            }) else null)
                        }
                    }
                    if (!following && activeIndex >= 0) FilledTonalButton(onClick = { following = true },
                        modifier = Modifier.align(Alignment.BottomCenter).padding(6.dp).heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.back_to_line))
                    }
                }
            }
        }
    }
}

private fun stopFollowing(stop: () -> Unit) = object : NestedScrollConnection {
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (source == NestedScrollSource.UserInput && available.y != 0f) stop()
        return Offset.Zero
    }
}

@Composable
private fun TranscriptRow(line: Line, palette: ReadingPalette, highlight: Boolean, play: (() -> Unit)?) {
    val time = notebookTime(line.start)
    val label = stringResource(R.string.play_from, time)
    val current = stringResource(R.string.current_line)
    Row(Modifier.fillMaxWidth().background(if (highlight) palette.highlight else Color.Transparent, RoundedCornerShape(14.dp))
        .then(if (highlight) Modifier.semantics { stateDescription = current } else Modifier)
        .then(if (play != null) Modifier.clickable(onClickLabel = label, onClick = play) else Modifier)
        .heightIn(min = 48.dp).padding(horizontal = 10.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(time, Modifier.widthIn(min = 40.dp).padding(top = 3.dp), color = if (highlight) palette.accent else palette.muted,
            fontSize = 14.sp, fontWeight = if (highlight) FontWeight.Medium else FontWeight.Normal)
        Text(line.text, fontFamily = literata, fontSize = 18.sp, lineHeight = 27.sp, color = palette.ink)
    }
}

private data class SeekRequest(val position: Long, val play: Boolean, val serial: Int)

@Composable
private fun ReaderPlayer(clip: Clip, request: SeekRequest?, initialPosition: Long, enabled: Boolean, compact: Boolean, palette: ReadingPalette,
                         onPosition: (Long) -> Unit, reportError: () -> Unit, onBack: () -> Unit,
                         onExport: (() -> Unit)?, menu: @Composable () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val player = remember(clip.id) { ExoPlayer.Builder(context).build() }
    val onError by rememberUpdatedState(reportError)
    val positionChanged by rememberUpdatedState(onPosition)
    var playing by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var offset by remember { mutableLongStateOf(initialPosition.coerceAtLeast(0L)) }
    var speedIndex by rememberSaveable { mutableIntStateOf(0) }
    val speeds = listOf(1f, 1.25f, 1.5f, 2f)
    val speedLabel = listOf("1×", "1.25×", "1.5×", "2×")[speedIndex]
    val duration = (clip.duration * 1000).toLong().coerceAtLeast(1L)
    val bars by produceState(emptyList<Float>(), clip.id) {
        value = withContext(Dispatchers.IO) { runCatching { audioPeaks(clip) }.getOrDefault(emptyList()) }
    }
    DisposableEffect(player, lifecycle) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
            override fun onPlayerError(error: PlaybackException) { failed = true; onError() }
        }
        val watcher = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) player.pause() }
        lifecycle.addObserver(watcher)
        player.addListener(listener)
        player.setMediaItem(MediaItem.fromUri(Uri.fromFile(clip.source)), initialPosition.coerceAtLeast(0L))
        player.prepare()
        onDispose { lifecycle.removeObserver(watcher); player.removeListener(listener); player.release() }
    }
    val canPlay = enabled && !failed
    fun seek(target: Long) {
        val clamped = target.coerceIn(0L, duration)
        player.seekTo(clamped)
        offset = clamped
        positionChanged(clamped)
    }
    LaunchedEffect(player, request) { if (request != null && canPlay) { seek(request.position); if (request.play) player.play() else player.pause() } }
    LaunchedEffect(player, enabled) { if (!enabled) player.pause() }
    LaunchedEffect(player, speedIndex) { player.setPlaybackSpeed(speeds[speedIndex]) }
    LaunchedEffect(player) { while (true) { offset = player.currentPosition; positionChanged(offset); delay(200) } }
    val positionText = stringResource(R.string.playback_position, notebookTime(offset / 1000.0), notebookTime(clip.duration))
    val progress = (offset.toFloat() / duration).coerceIn(0f, 1f)
    CompositionLocalProvider(LocalContentColor provides Color.White) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = if (compact) 2.dp else 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                NotebookIconButton(Glyph.Back, R.string.back, enabled, onBack)
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(recordingTitle(clip), Modifier.semantics { heading() }, fontFamily = literata, fontWeight = FontWeight.Medium,
                        fontSize = 17.sp, lineHeight = 24.sp, maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                    Text(positionText, color = palette.onFieldMuted, style = MaterialTheme.typography.bodyMedium)
                }
                menu()
            }
            val seekLabel = stringResource(R.string.playback_seek)
            val waveAccessibility = Modifier.semantics {
                contentDescription = seekLabel
                stateDescription = positionText
                progressBarRangeInfo = ProgressBarRangeInfo(progress, 0f..1f)
                if (canPlay) setProgress { seek((it * duration).toLong()); true } else disabled()
            }
            NotebookWave(bars, Color.White, progress, Modifier.padding(horizontal = 14.dp, vertical = if (compact) 0.dp else 10.dp)
                .fillMaxWidth().height(if (compact) 48.dp else 64.dp).then(waveAccessibility)
                .pointerInput(player, canPlay, duration) {
                    if (canPlay) detectTapGestures { seek((it.x / size.width * duration).toLong()) }
                }, 3.dp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                val speedAction = stringResource(R.string.playback_speed, speedLabel)
                PlayerTextButton(speedLabel, speedAction, canPlay) { speedIndex = (speedIndex + 1) % speeds.size }
                PlayerTextButton("−15", stringResource(R.string.skip_back), canPlay) { seek(offset - 15_000) }
                val playLabel = stringResource(if (playing) R.string.pause else R.string.play)
                Button(onClick = { if (playing) player.pause() else { if (player.playbackState == Player.STATE_ENDED) seek(0); player.play() } },
                    enabled = canPlay, modifier = Modifier.size(if (compact) 48.dp else 64.dp).semantics { contentDescription = playLabel },
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = cobalt), contentPadding = PaddingValues(0.dp)) {
                    NotebookIcon(if (playing) Glyph.Pause else Glyph.Play, Modifier.size(28.dp))
                }
                PlayerTextButton("+15", stringResource(R.string.skip_ahead), canPlay) { seek(offset + 15_000) }
                NotebookIconButton(Glyph.Export, R.string.export_transcript, onExport != null && enabled) { onExport?.invoke() }
            }
        }
    }
}

@Composable
private fun PlayerTextButton(text: String, description: String, enabled: Boolean, click: () -> Unit) {
    TextButton(onClick = click, enabled = enabled, modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
        .clearAndSetSemantics { contentDescription = description; role = Role.Button; if (enabled) onClick { click(); true } else disabled() },
        colors = ButtonDefaults.textButtonColors(contentColor = Color.White), contentPadding = PaddingValues(horizontal = 4.dp)) {
        Text(text, fontWeight = FontWeight.Medium)
    }
}

/** Sample several positions per bin rather than reading or allocating a clip-sized waveform. */
private fun audioPeaks(clip: Clip): List<Float> = RandomAccessFile(clip.pcm, "r").use { pcm ->
    val bins = 64
    val sample = ByteArray(160 * 2)
    List(bins) { bin ->
        val first = bin * clip.frames / bins
        val end = (bin + 1) * clip.frames / bins
        var peak = 0
        repeat(6) { chunk ->
            val start = first + chunk * (end - first) / 6
            val bytes = (minOf(160L, end - start) * 2).toInt()
            pcm.seek(start * 2)
            pcm.readFully(sample, 0, bytes)
            for (i in 0 until bytes step 2) peak = maxOf(peak, abs(sample[i + 1].toInt() shl 8 or (sample[i].toInt() and 255)))
        }
        peak / 32768f
    }
}
