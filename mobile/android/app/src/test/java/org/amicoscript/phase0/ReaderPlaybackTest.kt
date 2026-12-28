package org.amicoscript.phase0

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class ReaderPlaybackTest {
    private val audio = FakeAudio()
    private val positions = mutableListOf<Long>()
    private val speeds = mutableListOf<Float>()
    private val events = mutableListOf<SessionEvent>()
    private var errors = 0
    private val playback = ReaderPlayback(audio, File("unused.pcm"), duration = 10_000L, initialPosition = 3_000L,
        initialSpeed = 1.25f, onPosition = { positions.add(it) }, onSpeed = { speeds.add(it) },
        onEvent = { events.add(it) }, onError = { errors++ })

    @Test fun openingAndClosingRestoreThePositionAndSpeedWithoutAutoplay() {
        playback.open(3_000)
        playback.applySpeed()
        assertEquals(3_000L, playback.position)
        assertEquals(listOf("open:3000", "speed:1.25"), audio.calls)
        playback.changeSpeed(.75f)
        playback.applySpeed()
        assertEquals(listOf(.75f), speeds)
        assertEquals(.75f, playback.speed, 0f)
        assertEquals("speed:0.75", audio.calls.last())
        playback.close()
        assertEquals("close", audio.calls.last())
    }

    @Test fun aLineSeekPlaysButASearchJumpPausesAndBothPublishTheirClampedPosition() = runBlocking {
        playback.seek(SeekRequest(-100, play = true, serial = 1)) {}
        playback.seek(SeekRequest(20_000, play = false, serial = 2)) {}
        assertEquals(listOf("seek:0", "play", "seek:10000", "pause"), audio.calls)
        assertEquals(listOf(0L, 10_000L), positions)
        assertEquals(10_000L, playback.head)
    }

    @Test fun skippingClampsToTheRecordingWithoutChangingPlayIntent() {
        playback.skipBy(-15_000)
        playback.skipBy(15_000)
        assertEquals(listOf("seek:0", "seek:10000"), audio.calls)
    }

    @Test fun aVoiceSampleStopsAtItsEndAndClearsTheSampleOnce() = runBlocking {
        var finished = 0
        val sample = launch(start = CoroutineStart.UNDISPATCHED) {
            playback.seek(SeekRequest(5_000, play = true, serial = 1, end = 7_000)) { finished++ }
        }
        assertEquals(listOf("seek:5000", "play"), audio.calls)
        assertEquals(0, finished)
        audio.position = 7_000
        sample.join()
        assertEquals("pause", audio.calls.last())
        assertEquals(1, finished)
    }

    @Test fun aVoiceSampleEndsAtTheClipLimitOrWhenPlaybackStops() = runBlocking {
        var finished = 0
        playback.seek(SeekRequest(10_000, play = true, serial = 1, end = 30_000)) { finished++ }
        val sample = launch(start = CoroutineStart.UNDISPATCHED) {
            playback.seek(SeekRequest(4_000, play = true, serial = 2, end = 8_000)) { finished++ }
        }
        assertEquals(1, finished)
        audio.playWhenReady = false
        sample.join()
        assertEquals("pause", audio.calls.last())
        assertEquals(2, finished)
    }

    @Test fun cancelingAReplacedSampleDoesNotPauseTheNextRequestOrClearItsLabel() = runBlocking {
        var ended = false
        val sample = launch(start = CoroutineStart.UNDISPATCHED) {
            playback.seek(SeekRequest(4_000, play = true, serial = 1, end = 6_000)) { ended = true }
        }
        sample.cancelAndJoin()
        playback.seek(SeekRequest(4_000, play = true, serial = 2)) {}
        assertEquals(listOf("seek:4000", "play", "seek:4000", "play"), audio.calls)
        assertFalse(ended)
    }

    @Test fun playAfterTheEndStartsAtZeroButBufferingStillOffersPause() {
        playback.open(3_000)
        audio.state = ReaderAudio.State.Ended
        audio.playWhenReady = true
        audio.listener?.onStateChanged()
        assertFalse(playback.playing)
        playback.toggle()
        assertEquals(listOf("open:3000", "seek:0", "play"), audio.calls)
        audio.state = ReaderAudio.State.Buffering
        audio.listener?.onStateChanged()
        assertTrue(playback.playing)
        playback.toggle()
        assertEquals("pause", audio.calls.last())
    }

    @Test fun heldWavePublishesTheFingerPositionWithoutSeekingUntilRelease() = runBlocking {
        playback.startScrub(4_000)
        audio.position = 6_000
        launch(start = CoroutineStart.UNDISPATCHED) { playback.pollPosition() }.cancelAndJoin()
        assertTrue(playback.held)
        assertEquals(4_000L, playback.head)
        assertEquals(4_000L, playback.position)
        assertEquals(listOf(4_000L), positions)
        playback.scrubTo(20_000)
        assertTrue(audio.calls.isEmpty())
        playback.finishScrub()
        assertFalse(playback.held)
        assertEquals(listOf("seek:10000"), audio.calls)
    }

    @Test fun cancelingTheHoldLetsTheNextPollRestoreTheAudioPositionWithoutSeeking() = runBlocking {
        playback.startScrub(2_000)
        playback.cancelScrub()
        audio.position = 5_000
        launch(start = CoroutineStart.UNDISPATCHED) { playback.pollPosition() }.cancelAndJoin()
        assertEquals(5_000L, playback.position)
        assertEquals(5_000L, playback.head)
        assertEquals(listOf(2_000L, 5_000L), positions)
        assertTrue(audio.calls.isEmpty())
    }

    @Test fun reportingAPlaybackFailureDisablesControlsAndKeepsDiagnostics() {
        playback.open(3_000)
        assertTrue(playback.canPlay(enabled = true))
        assertFalse(playback.canPlay(enabled = false))
        audio.listener?.onPlaying(true)
        audio.listener?.onPlaying(false)
        audio.listener?.onError()
        assertFalse(playback.canPlay(enabled = true))
        assertEquals(1, errors)
        assertEquals(listOf(SessionEvent.PlaybackStarted, SessionEvent.PlaybackPaused, SessionEvent.PlaybackFailed), events)
    }

    private class FakeAudio : ReaderAudio {
        var listener: ReaderAudio.Listener? = null
        override var position = 0L
        override var playWhenReady = false
        override var state = ReaderAudio.State.Idle
        val calls = mutableListOf<String>()

        override fun open(position: Long, listener: ReaderAudio.Listener) { this.listener = listener; calls += "open:$position" }
        override fun seekTo(position: Long) { this.position = position; calls += "seek:$position" }
        override fun play() { playWhenReady = true; calls += "play" }
        override fun pause() { playWhenReady = false; calls += "pause" }
        override fun speed(speed: Float) { calls += "speed:$speed" }
        override fun close() { calls += "close"; listener = null }
    }
}
