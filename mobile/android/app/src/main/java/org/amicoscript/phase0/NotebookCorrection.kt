package org.amicoscript.phase0

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Replaces the reader while one line is edited. Its player stays inside that line's audio. */
@Composable
internal fun CorrectionPane(app: PhaseApp, clip: Clip, run: String, line: Line, palette: ReadingPalette, reportError: () -> Unit, close: () -> Unit) {
    var text by rememberSaveable(line.id, stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(line.text, TextRange(line.text.length))) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val landscape = phoneLandscape()
    LaunchedEffect(landscape) { withFrameNanos { }; runCatching { focus.requestFocus() } }
    BackHandler(onBack = close)
    fun save(value: String?) {
        if (saving) return
        saving = true
        app.main.launch { if (app.correct(run, line.id, value)) close() else { saving = false; failed = true } }
    }
    // Turning the phone moves the player without restarting it.
    val player = remember(clip.id, line.id) { movableContentOf { LinePlayer(clip, line, reportError) } }
    val top: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.correct_line), Modifier.weight(1f).semantics { heading() },
                style = if (landscape) MaterialTheme.typography.titleMedium else MaterialTheme.typography.headlineSmall)
            NotebookIconButton(Glyph.Clear, R.string.close, onClick = close)
        }
        player()
    }
    val timeRow: @Composable (Color) -> Unit = { color ->
        FlowRow(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = if (landscape) 12.dp else 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
            Text(notebookTime(line.start), color = color, fontFamily = plexMono, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            if (line.edited) TextButton(onClick = { save(null) }, enabled = !saving, modifier = Modifier.heightIn(min = 48.dp),
                colors = ButtonDefaults.textButtonColors(contentColor = color)) { Text(stringResource(R.string.restore_original)) }
        }
    }
    val field: @Composable (Modifier) -> Unit = { modifier ->
        val label = stringResource(R.string.line_text)
        NotebookTextField(text, { text = it }, null, modifier.focusRequester(focus).semantics { contentDescription = label }, multiline = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = 20.sp, lineHeight = 29.sp),
            colors = OutlinedTextFieldDefaults.colors(focusedTextColor = palette.ink, unfocusedTextColor = palette.ink, cursorColor = palette.accent,
                focusedBorderColor = palette.accent, unfocusedBorderColor = palette.muted))
    }
    val error: @Composable () -> Unit = {
        if (failed) Text(stringResource(R.string.correct_failed), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
    }
    val button: @Composable (Modifier) -> Unit = { modifier ->
        Button(onClick = { save(text.text) }, enabled = text.text.isNotBlank() && !saving, colors = cobaltButton(),
            modifier = modifier.heightIn(min = 52.dp)) { Text(stringResource(R.string.save)) }
    }
    if (landscape) Row(Modifier.fillMaxSize().background(palette.field)) {
        CompositionLocalProvider(LocalContentColor provides Color.White) {
            Column(Modifier.width(272.dp).fillMaxHeight().drawBehind {
                // Reaches behind the camera and the system bars, like the reader.
                val reach = fieldReach.toPx()
                drawRect(palette.field, Offset(-reach, 0f), Size(size.width + reach, size.height + reach))
            }.verticalScroll(rememberScrollState()).padding(vertical = 4.dp)) {
                top()
                timeRow(Color.White)
            }
        }
        Surface(Modifier.weight(1f).fillMaxHeight(), color = palette.canvas, contentColor = palette.ink, shape = RoundedCornerShape(topStart = 28.dp)) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Bottom) {
                    field(Modifier.weight(1f).fillMaxHeight())
                    button(Modifier)
                }
                error()
            }
        }
    } else Column(Modifier.fillMaxSize().background(palette.field)) {
        CompositionLocalProvider(LocalContentColor provides Color.White) {
            Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp)) { top() }
        }
        Surface(Modifier.fillMaxWidth().weight(1f), color = palette.canvas, contentColor = palette.ink, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                timeRow(palette.accent)
                field(Modifier.fillMaxWidth().weight(1f))
                error()
                button(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun LinePlayer(clip: Clip, line: Line, reportError: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val total = (clip.duration * 1000).toLong()
    val start = (line.start * 1000).toLong().coerceIn(0L, total)
    val end = (line.end * 1000).toLong().coerceIn(start, total)
    val player = remember(clip.id) { ExoPlayer.Builder(context).build() }
    val onError by rememberUpdatedState(reportError)
    var playing by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(start) }
    val bars by produceState(emptyList<Float>(), clip.id, line.id) {
        value = withContext(Dispatchers.IO) {
            runCatching { audioPeaks(clip, start * SAMPLE_RATE / 1000, (end * SAMPLE_RATE / 1000).coerceAtMost(clip.frames)) }.getOrDefault(emptyList())
        }
    }
    DisposableEffect(player, lifecycle) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
            override fun onPlayerError(error: PlaybackException) { failed = true; onError() }
        }
        val watcher = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) player.pause() }
        lifecycle.addObserver(watcher)
        player.addListener(listener)
        player.setMediaItem(MediaItem.fromUri(Uri.fromFile(clip.source)), start)
        player.prepare()
        onDispose { lifecycle.removeObserver(watcher); player.removeListener(listener); player.release() }
    }
    LaunchedEffect(playing) {
        while (playing) {
            position = player.currentPosition.coerceIn(start, end)
            if (player.currentPosition >= end) player.pause()
            delay(30)
        }
    }
    fun seek(target: Long) { position = target.coerceIn(start, end); player.seekTo(position) }
    val canPlay = !failed && end > start
    val progress = if (end > start) (position - start).toFloat() / (end - start) else 0f
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        PlayButton(playing, canPlay, 48.dp) {
            if (playing) player.pause() else { if (position >= end - 50) seek(start); player.play() }
        }
        val label = stringResource(R.string.playback_seek)
        val state = stringResource(R.string.playback_position, notebookTime(position / 1000.0), notebookTime(end / 1000.0))
        PlaybackWave(bars, Color.White, { progress }, Modifier.weight(1f).height(48.dp).semantics {
            contentDescription = label
            stateDescription = state
            progressBarRangeInfo = ProgressBarRangeInfo(progress, 0f..1f)
            if (canPlay) setProgress { seek(start + (it * (end - start)).toLong()); true } else disabled()
        }.pointerInput(player, canPlay, start, end) {
            if (canPlay) detectTapGestures { seek(start + (it.x / size.width * (end - start)).toLong()) }
        })
    }
}
