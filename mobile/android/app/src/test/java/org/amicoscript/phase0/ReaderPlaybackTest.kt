package org.amicoscript.phase0

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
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

    @Test fun lineTapReadsTheSavedChoiceAndFallsBackToContinue() {
        assertEquals(LineTap.Continue, LineTap.read(null))
        assertEquals(LineTap.Continue, LineTap.read(""))
        assertEquals(LineTap.Continue, LineTap.read("Unknown"))
        LineTap.entries.forEach { assertEquals(it, LineTap.read(it.name)) }
    }

    @Test fun aTapBuildsTheRequestForItsChoice() {
        val line = Line(1.0, 2.5, "ciao", id = 4)
        assertEquals(SeekRequest(1_000, play = true, serial = 7), lineSeek(line, LineTap.Continue, 7))
        assertEquals(SeekRequest(1_000, play = true, serial = 7, end = 2_500), lineSeek(line, LineTap.OnlyLine, 7))
        assertEquals(SeekRequest(1_000, play = false, serial = 7, keepPlayState = true), lineSeek(line, LineTap.MoveOnly, 7))
    }

    @Test fun onlyLineFallsBackToContinueWithoutALaterEnd() {
        listOf(Line(1.0, 1.0, "a"), Line(1.0, 0.5, "b"), Line(1.0, Double.NaN, "c"), Line(1.0, Double.POSITIVE_INFINITY, "d")).forEach { line ->
            assertEquals(SeekRequest(1_000, play = true, serial = 3), lineSeek(line, LineTap.OnlyLine, 3))
        }
    }

    @Test fun aSecondTapOnTheSoloLinePausesOnlyWhileItPlays() {
        assertTrue(lineTapPauses(LineTap.OnlyLine, 4, 4, playing = true))
        assertFalse(lineTapPauses(LineTap.OnlyLine, 4, 4, playing = false))
        assertFalse(lineTapPauses(LineTap.OnlyLine, 5, 4, playing = true))
        assertFalse(lineTapPauses(LineTap.Continue, 4, 4, playing = true))
        assertFalse(lineTapPauses(LineTap.MoveOnly, 4, 4, playing = true))
    }

    @Test fun touchingLinesKeepTheTappedOneHighlightedWhenTheSingleLineStops() {
        val lines = listOf(Line(0.0, 1.0, "uno", id = 0), Line(1.0, 2.0, "due", id = 1))
        assertEquals(0, activeLine(lines, 999))
        assertEquals(1, activeLine(lines, 1_000))
        assertEquals(0, activeLine(lines, 1_000, heldLine = 0))
        assertEquals(1, activeLine(lines, 1_000, heldLine = 2))
        assertEquals(-1, activeLine(lines, -1))
    }

    @Test fun movingOnlyKeepsAPausedRecordingPaused() = runBlocking {
        audio.playWhenReady = false
        playback.seek(SeekRequest(5_000, play = false, serial = 1, keepPlayState = true)) {}
        assertEquals(listOf("seek:5000"), audio.calls)
        assertFalse(audio.playWhenReady)
    }

    @Test fun movingOnlyGoesOnFromTheNewPositionWhilePlaying() = runBlocking {
        audio.playWhenReady = true
        playback.seek(SeekRequest(5_000, play = false, serial = 1, keepPlayState = true)) {}
        assertEquals(listOf("seek:5000"), audio.calls)
        assertTrue(audio.playWhenReady)
    }

    @Test fun movingOnlyAfterTheEndStaysPaused() = runBlocking {
        audio.state = ReaderAudio.State.Ended
        audio.playWhenReady = true
        playback.seek(SeekRequest(5_000, play = false, serial = 1, keepPlayState = true)) {}
        assertEquals(listOf("seek:5000", "pause"), audio.calls)
        assertFalse(audio.playWhenReady)
    }

    @Test fun aSingleLineStopsAtItsEndAndPlayGoesOnFromThere() = runBlocking {
        var finished = 0
        val stop = launch(start = CoroutineStart.UNDISPATCHED) {
            playback.seek(SeekRequest(1_000, play = true, serial = 1, end = 3_000)) { finished++ }
        }
        assertEquals(listOf("seek:1000", "play"), audio.calls)
        audio.position = 3_000
        stop.join()
        assertEquals("pause", audio.calls.last())
        assertEquals(1, finished)
        assertFalse(audio.playWhenReady)
        playback.toggle()
        assertEquals("play", audio.calls.last())
        assertTrue(audio.playWhenReady)
        audio.position = 9_000
        delay(60)
        assertEquals("play", audio.calls.last())
        assertEquals(1, finished)
    }

    @Test fun aManualSeekCancelsTheEndWaitAndKeepsPlaying() = runBlocking {
        val stop = launch(start = CoroutineStart.UNDISPATCHED) {
            playback.seek(SeekRequest(1_000, play = true, serial = 1, end = 3_000)) {}
        }
        playback.seek(4_000)
        stop.join()
        assertEquals(listOf("seek:1000", "play", "seek:4000"), audio.calls)
        assertTrue(audio.playWhenReady)
        assertEquals(4_000L, playback.position)
    }

    @Test fun aManualSeekBeforeTheOldEndDoesNotStopThereLater() = runBlocking {
        val stop = launch(start = CoroutineStart.UNDISPATCHED) {
            playback.seek(SeekRequest(1_000, play = true, serial = 1, end = 3_000)) {}
        }
        playback.seek(2_000)
        audio.position = 3_000
        stop.join()
        delay(60)
        assertEquals(listOf("seek:1000", "play", "seek:2000"), audio.calls)
        assertTrue(audio.playWhenReady)
    }

    @Test fun skippingCancelsTheEndWait() = runBlocking {
        val stop = launch(start = CoroutineStart.UNDISPATCHED) {
            playback.seek(SeekRequest(1_000, play = true, serial = 1, end = 3_000)) {}
        }
        playback.skipBy(10_000)
        audio.position = 9_000
        stop.join()
        delay(60)
        assertEquals(listOf("seek:1000", "play", "seek:10000"), audio.calls)
        assertTrue(audio.playWhenReady)
    }

    @Test fun scrubbingCancelsTheEndWait() = runBlocking {
        val stop = launch(start = CoroutineStart.UNDISPATCHED) {
            playback.seek(SeekRequest(1_000, play = true, serial = 1, end = 3_000)) {}
        }
        playback.startScrub(2_000)
        audio.position = 3_000
        stop.join()
        delay(60)
        assertEquals(listOf("seek:1000", "play"), audio.calls)
        assertTrue(audio.playWhenReady)
        playback.finishScrub()
        assertEquals("seek:2000", audio.calls.last())
    }

    @Test fun pausingCancelsTheEndWait() = runBlocking {
        val stop = launch(start = CoroutineStart.UNDISPATCHED) {
            playback.seek(SeekRequest(1_000, play = true, serial = 1, end = 3_000)) {}
        }
        playback.pause()
        audio.position = 9_000
        stop.join()
        delay(60)
        assertEquals(listOf("seek:1000", "play", "pause"), audio.calls)
        assertFalse(audio.playWhenReady)
    }

    @Test fun pausingAndPlayingAgainCancelsTheEndWait() = runBlocking {
        playback.open(1_000)
        audio.state = ReaderAudio.State.Ready
        val stop = launch(start = CoroutineStart.UNDISPATCHED) {
            playback.seek(SeekRequest(1_000, play = true, serial = 1, end = 3_000)) {}
        }
        audio.listener?.onStateChanged()
        assertTrue(playback.playing)
        playback.toggle()
        assertEquals("pause", audio.calls.last())
        audio.listener?.onStateChanged()
        playback.toggle()
        assertEquals("play", audio.calls.last())
        audio.position = 9_000
        stop.join()
        delay(60)
        assertEquals(listOf("open:1000", "seek:1000", "play", "pause", "play"), audio.calls)
        assertTrue(audio.playWhenReady)
    }

    @Test fun playbackSpeedReadsKnownChoicesAndFallsBackToOne() {
        assertEquals(1f, readPlaybackSpeed(null), 0f)
        assertEquals(1f, readPlaybackSpeed(""), 0f)
        assertEquals(1f, readPlaybackSpeed("fast"), 0f)
        assertEquals(1f, readPlaybackSpeed("NaN"), 0f)
        assertEquals(1f, readPlaybackSpeed("3.0"), 0f)
        assertEquals(1f, readPlaybackSpeed("0"), 0f)
        for (speed in playbackSpeeds) assertEquals(speed, readPlaybackSpeed(speed.toString()), 0f)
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
