package org.amicoscript.phase0

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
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
    LaunchedEffect(Unit) { focus.requestFocus() }
    BackHandler(onBack = close)
    fun save(value: String?) {
        if (saving) return
        saving = true
        app.main.launch { if (app.correct(run, line.id, value)) close() else { saving = false; failed = true } }
    }
    Column(Modifier.fillMaxSize().background(palette.field)) {
        CompositionLocalProvider(LocalContentColor provides Color.White) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val white = ButtonDefaults.textButtonColors(contentColor = Color.White, disabledContentColor = Color.White.copy(alpha = .5f))
                    TextButton(onClick = close, modifier = Modifier.heightIn(min = 48.dp), colors = white) { Text(stringResource(R.string.cancel)) }
                    Text(stringResource(R.string.correct_line), Modifier.weight(1f).semantics { heading() }, textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = { save(text.text) }, enabled = text.text.isNotBlank() && !saving, modifier = Modifier.heightIn(min = 48.dp), colors = white) {
                        Text(stringResource(R.string.save))
                    }
                }
                LinePlayer(clip, line, reportError)
            }
        }
        Surface(Modifier.fillMaxWidth().weight(1f), color = palette.canvas, contentColor = palette.ink, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(notebookTime(line.start), color = palette.accent, fontFamily = plexMono, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                val label = stringResource(R.string.line_text)
                BasicTextField(text, { text = it }, Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = label },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = palette.ink, fontSize = 20.sp, lineHeight = 29.sp),
                    cursorBrush = SolidColor(palette.accent), keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences))
                if (failed) Text(stringResource(R.string.correct_failed), color = MaterialTheme.colorScheme.error)
                if (line.edited) TextButton(onClick = { save(null) }, enabled = !saving, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.restore_original))
                }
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
        NotebookWave(bars, Color.White, progress, Modifier.weight(1f).height(48.dp).semantics {
            contentDescription = label
            stateDescription = state
            progressBarRangeInfo = ProgressBarRangeInfo(progress, 0f..1f)
            if (canPlay) setProgress { seek(start + (it * (end - start)).toLong()); true } else disabled()
        }.pointerInput(player, canPlay, start, end) {
            if (canPlay) detectTapGestures { seek(start + (it.x / size.width * (end - start)).toLong()) }
        }, 3.dp)
    }
}
