package org.amicoscript.phase0

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.*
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
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.exp

internal const val PLAYBACK_SPEED_KEY = "playbackSpeed"
internal val playbackSpeeds = listOf(.5f, .75f, 1f, 1.25f, 1.5f, 2f)

/** The saved speed, or normal speed when the value is missing or not one of the choices. */
internal fun readPlaybackSpeed(saved: String?): Float =
    saved?.toFloatOrNull()?.takeIf { it in playbackSpeeds } ?: 1f

/** The serial distinguishes two requests to the same position. */
internal data class SeekRequest(val position: Long, val play: Boolean, val serial: Int, val end: Long? = null,
                                /** With play false, leave the current play or pause state alone instead of pausing. */
                                val keepPlayState: Boolean = false)

internal class ReaderPlayback(
    private val audio: ReaderAudio,
    private val pcm: File,
    duration: Long,
    initialPosition: Long,
    initialSpeed: Float,
    private val onPosition: (Long) -> Unit,
    private val onSpeed: (Float) -> Unit,
    private val onEvent: (SessionEvent) -> Unit,
    private val onError: () -> Unit,
) {
    val duration = duration.coerceAtLeast(1L)
    var position by mutableLongStateOf(initialPosition.coerceAtLeast(0L))
        private set
    // Only the wave reads head and voice. The label and transcript get the slower position updates.
    var head by mutableLongStateOf(position)
        private set
    var voice by mutableFloatStateOf(0f)
        private set
    var held by mutableStateOf(false)
        private set
    var speed by mutableFloatStateOf(initialSpeed)
        private set
    // Keep the Pause button visible while a playing seek buffers.
    var playing by mutableStateOf(false)
        private set
    var advancing by mutableStateOf(false)
        private set
    private var failed by mutableStateOf(false)
    private var heard by mutableFloatStateOf(0f)
    private class EndWait { var active = true; var interrupted = false }
    private var endWait: EndWait? = null

    /** Stop waiting at the end of a sample or line; it no longer pauses the audio. */
    private fun interruptEnd() {
        endWait?.let { it.active = false; it.interrupted = true }
        endWait = null
    }

    private val listener = object : ReaderAudio.Listener {
        override fun onPlaying(playing: Boolean) {
            advancing = playing
            onEvent(if (playing) SessionEvent.PlaybackStarted else SessionEvent.PlaybackPaused)
        }
        override fun onStateChanged() {
            playing = audio.playWhenReady && audio.state != ReaderAudio.State.Ended && audio.state != ReaderAudio.State.Idle
        }
        override fun onError() { failed = true; onEvent(SessionEvent.PlaybackFailed); this@ReaderPlayback.onError() }
    }

    fun open(initialPosition: Long) = audio.open(initialPosition.coerceAtLeast(0L), listener)
    fun close() = audio.close()
    fun pause() { interruptEnd(); audio.pause() }
    fun canPlay(enabled: Boolean) = enabled && !failed

    fun toggle() {
        interruptEnd()
        if (playing) audio.pause()
        else {
            if (audio.state == ReaderAudio.State.Ended) seek(0)
            audio.play()
        }
    }

    fun changeSpeed(choice: Float) { speed = choice; onSpeed(choice) }
    fun applySpeed() = audio.speed(speed)

    fun seek(target: Long) {
        interruptEnd()
        val clamped = target.coerceIn(0L, duration)
        audio.seekTo(clamped)
        position = clamped
        head = clamped
        onPosition(clamped)
    }

    suspend fun seek(request: SeekRequest, onSampleEnd: () -> Unit) {
        endWait?.active = false // A replaced wait ends quietly; its label belongs to the new request.
        endWait = null
        val wasEnded = audio.state == ReaderAudio.State.Ended
        seek(request.position)
        when {
            request.play -> audio.play()
            !request.keepPlayState -> audio.pause()
            wasEnded && audio.playWhenReady -> audio.pause()
            else -> Unit
        }
        val end = request.end?.coerceAtMost(duration) ?: return
        val wait = EndWait()
        endWait = wait
        while (wait.active && audio.position < end && audio.playWhenReady && audio.state != ReaderAudio.State.Ended) delay(30)
        if (endWait === wait) endWait = null
        if (!wait.active) {
            if (wait.interrupted) onSampleEnd()
            return
        }
        audio.pause()
        onSampleEnd()
    }

    fun skipBy(millis: Long) = seek(position + millis)
    fun startScrub(target: Long) { interruptEnd(); held = true; scrubTo(target) }
    fun scrubTo(target: Long) {
        head = target.coerceIn(0L, duration)
        position = head
        onPosition(head)
    }
    // Audio keeps playing where it was until lift; cancel leaves it alone.
    fun finishScrub() { seek(head); held = false }
    fun cancelScrub() { interruptEnd(); held = false }

    suspend fun pollPosition() {
        while (true) {
            if (!held) { position = audio.position; if (!advancing) head = position; onPosition(position) }
            delay(200)
        }
    }

    suspend fun readLevel() = withContext(Dispatchers.IO) {
        runCatching { RandomAccessFile(pcm, "r").use { file ->
            val buffer = ByteArray(SAMPLE_RATE / 20 * 2)
            while (true) { heard = levelAt(file, head * SAMPLE_RATE / 1000, buffer); delay(50) }
        } }
        Unit
    }

    suspend fun animateWave() {
        val still = motionOff()
        var last = 0L
        while (advancing || voice > .01f) withFrameNanos { now ->
            val seconds = if (last == 0L) 0f else ((now - last) / 1e9f).coerceAtMost(.1f)
            last = now
            if (advancing && !held) head = audio.position
            voice += ((if (advancing && !still) heard else 0f) - voice) * (1 - exp(-seconds * 12))
        }
        voice = 0f
    }
}

/** Transport only; the reader's playback rules do not depend on Media3 or on the screen. */
internal interface ReaderAudio {
    enum class State { Idle, Buffering, Ready, Ended }
    interface Listener {
        fun onPlaying(playing: Boolean)
        fun onStateChanged()
        fun onError()
    }

    val position: Long
    val playWhenReady: Boolean
    val state: State
    fun open(position: Long, listener: Listener)
    fun seekTo(position: Long)
    fun play()
    fun pause()
    fun speed(speed: Float)
    fun close()
}

private class Media3ReaderAudio(context: Context, private val source: File) : ReaderAudio {
    private val player = ExoPlayer.Builder(context).build()
    private var listener: Player.Listener? = null
    override val position get() = player.currentPosition
    override val playWhenReady get() = player.playWhenReady
    override val state get() = when (player.playbackState) {
        Player.STATE_ENDED -> ReaderAudio.State.Ended
        Player.STATE_IDLE -> ReaderAudio.State.Idle
        Player.STATE_BUFFERING -> ReaderAudio.State.Buffering
        else -> ReaderAudio.State.Ready
    }

    override fun open(position: Long, listener: ReaderAudio.Listener) {
        val events = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) = listener.onPlaying(isPlaying)
            override fun onEvents(player: Player, events: Player.Events) = listener.onStateChanged()
            override fun onPlayerError(error: PlaybackException) = listener.onError()
        }
        this.listener = events
        player.addListener(events)
        player.setMediaItem(MediaItem.fromUri(Uri.fromFile(source)), position)
        player.prepare()
    }

    override fun seekTo(position: Long) = player.seekTo(position)
    override fun play() = player.play()
    override fun pause() = player.pause()
    override fun speed(speed: Float) = player.setPlaybackSpeed(speed)
    override fun close() { listener?.let(player::removeListener); player.release() }
}

/** Remember and bind above the sheet's three presentations, so they share a single player. */
@Composable
internal fun rememberReaderPlayback(app: PhaseApp, clip: Clip, initialPosition: Long, initialSpeed: Float,
                                    request: SeekRequest?, enabled: Boolean, closing: Boolean, onPosition: (Long) -> Unit,
                                    onSpeed: (Float) -> Unit, onError: () -> Unit, onSampleEnd: () -> Unit): ReaderPlayback {
    val context = androidx.compose.ui.platform.LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val positionChanged by rememberUpdatedState(onPosition)
    val speedChanged by rememberUpdatedState(onSpeed)
    val reportError by rememberUpdatedState(onError)
    val playback = remember(clip.id) {
        ReaderPlayback(Media3ReaderAudio(context, clip.source), clip.pcm, (clip.duration * 1000).toLong(), initialPosition,
            initialSpeed, { positionChanged(it) }, { speedChanged(it) }, app.session::note,
            { app.failed(AppError.Playback, ErrorCause.Other); reportError() })
    }
    DisposableEffect(playback, lifecycle) {
        val watcher = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) playback.pause() }
        lifecycle.addObserver(watcher)
        playback.open(initialPosition)
        onDispose { lifecycle.removeObserver(watcher); playback.close() }
    }
    val canPlay = playback.canPlay(enabled)
    LaunchedEffect(playback, request) { if (request != null && canPlay) playback.seek(request, onSampleEnd) }
    LaunchedEffect(playback, enabled, closing) { if (!enabled || closing) playback.pause() }
    LaunchedEffect(playback, playback.speed) { playback.applySpeed() }
    LaunchedEffect(playback) { playback.pollPosition() }
    LaunchedEffect(playback, playback.advancing) { if (playback.advancing) playback.readLevel() }
    LaunchedEffect(playback, playback.advancing) { playback.animateWave() }
    return playback
}
