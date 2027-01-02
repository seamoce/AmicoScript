package org.amicoscript.phase0

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCrypto
import android.media.MediaExtractor
import android.media.MediaFormat
import android.view.Surface
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowSystemClock
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.time.Duration
import java.util.concurrent.CancellationException
import kotlin.random.Random

/** Drives the decoding loop with an invented decoder that keeps its own time, so waits are counted and not guessed. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34], shadows = [DiskOs::class, PacketExtractor::class, ScriptedCodec::class])
class AudioDecodingTest {
    @get:Rule val folder = TemporaryFolder()
    private val clips by lazy { Clips(folder.newFolder("clips")) }
    private var files: Byte = 0 // Each import is a different file, or it would return the clip it already has.
    private fun import(cancellation: ImportCancellation = ImportCancellation(), onProgress: (ImportPhase) -> Unit = {}) =
        clips.import("Invented.m4a", cancellation = cancellation, onProgress = onProgress) { byteArrayOf(++files).inputStream() }

    @Before fun reset() { script = Script(emptyList()) }

    @Test fun samplesDoNotDependOnHowTheDecoderHandsThemOver() {
        // The hash comes from the loop and the writer used up to 0.31. It covers a new format, a gap, an overlap and four encodings.
        for ((slots, lag) in listOf(1 to 0, 4 to 0, 8 to 3, 16 to 15)) {
            script = Script(mixedAudio(), slots, lag, costUs = 300)
            val clip = import()
            assertEquals(MIXED_FRAMES, clip.frames)
            assertEquals("slots $slots, lag $lag", MIXED_SHA, MessageDigest.getInstance("SHA-256").digest(clip.pcm.readBytes()).hex())
            assertTrue(script.released)
        }
    }

    @Test fun samplesAtTheTargetRateAreCopiedInOrder() {
        script = Script(speech(40), slots = 4, lag = 2)
        assertArrayEquals(script.outputs.flatMap { it.bytes.toList() }.toByteArray(), import().pcm.readBytes())
    }

    @Test fun outputsStillPendingAtTheEndOfTheStreamAreKept() {
        for (eosWithData in listOf(false, true)) {
            // Nothing comes out before input EOS. Output EOS can be on the last data buffer, or on its own.
            script = Script(speech(10), slots = 16, lag = 12, costUs = 20_000, eosWithData = eosWithData)
            val progress = mutableListOf<ImportPhase>()
            val clip = import(onProgress = progress::add)
            assertEquals(10L * 1024, clip.frames)
            assertArrayEquals(script.outputs.flatMap { it.bytes.toList() }.toByteArray(), clip.pcm.readBytes())
            val preparing = progress.filterIsInstance<ImportPhase.Preparing>()
            assertEquals(listOf(0L) + script.outputs.map(Output::ptsUs), preparing.map { it.positionUs })
            assertTrue(preparing.all { it.durationUs == DECLARED_DURATION_US })
            assertEquals(ImportPhase.Finishing, progress.last())
            assertTrue(script.eosReleased)
            assertTrue(script.released)
        }
    }

    @Test fun aDecoderThatStopsIsGivenUpAfterTenSeconds() {
        script = Script(speech(10), slots = 2, lag = 5) // It wants more input than it has room for.
        val stalled = assertThrows(IllegalStateException::class.java) { import() }
        assertEquals("Audio decoder stalled", stalled.message)
        assertEquals(10_000_000.0, script.nowUs.toDouble(), 100_000.0)
        assertTrue(script.released)
        assertTrue(clips.root.list()!!.isEmpty())
    }

    @Test fun aCancelIsNoticedWhileTheDecoderIsStuck() {
        val cancellation = ImportCancellation()
        script = Script(speech(10), slots = 2, lag = 5) { now -> if (now >= 2_000_000) cancellation.request() }
        assertThrows(CancellationException::class.java) { import(cancellation) }
        assertTrue(script.nowUs < 2_100_000)
        assertTrue(script.released)
        assertTrue(clips.root.list()!!.isEmpty())
    }

    @Test fun periodicAndFinalSyncIncludeAllSamplesWrittenSoFar() {
        val file = folder.newFile("mono16.pcm")
        val syncedSizes = mutableListOf<Long>()
        val block = Random(0).nextBytes(64 * 1024)
        val bytesPerSync = 16 * 1024 * 1024
        val fullBlocks = bytesPerSync / block.size
        FileOutputStream(file).use { output ->
            val pcm = PcmWriter(file, output, reserve = 0, syncOutput = {
                syncedSizes += file.length()
                output.fd.sync()
            }, checkCanceled = {})
            val format = format(SAMPLE_RATE, 1)
            val packetUs = (block.size / 2) * 1_000_000L / SAMPLE_RATE
            repeat(fullBlocks) { pcm.consume(ByteBuffer.wrap(block), format, it * packetUs) }
            // Exactly 16 MiB, but more samples are coming. Sync the full 16 MiB before writing the last sample.
            pcm.consume(ByteBuffer.wrap(block, 0, 2), format, fullBlocks * packetUs)
            assertEquals(listOf(bytesPerSync.toLong()), syncedSizes)
            pcm.finish()
            assertEquals(listOf(bytesPerSync.toLong(), bytesPerSync + 2L), syncedSizes)
            assertEquals(bytesPerSync / 2 + 1L, pcm.frames)
        }
        file.inputStream().buffered().use { input ->
            repeat(fullBlocks) { assertArrayEquals(block, input.readNBytes(block.size)) }
            assertArrayEquals(block.copyOf(2), input.readNBytes(2))
            assertEquals(-1, input.read())
        }
    }

    private fun speech(packets: Int) = format(SAMPLE_RATE, 1).let { format -> List(packets) { i ->
        Output(format, Random(i).nextBytes(2048), i * 1024L * 1_000_000 / SAMPLE_RATE)
    } }

    private fun mixedAudio(): List<Output> {
        val outputs = mutableListOf<Output>()
        var time = 0L
        fun add(count: Int, rate: Int, channels: Int, encoding: Int, width: Int) = format(rate, channels, encoding).let { format -> repeat(count) {
            val bytes = if (encoding != AudioFormat.ENCODING_PCM_FLOAT) Random(outputs.size).nextBytes(1024 * channels * width)
                else Random(outputs.size).let { random -> ByteBuffer.allocate(4096 * channels).order(ByteOrder.LITTLE_ENDIAN).apply {
                    repeat(1024 * channels) { putFloat(random.nextFloat() * 2.4f - 1.2f) }
                }.array() }
            outputs += Output(format, bytes, time)
            time += 1024L * 1_000_000 / rate
        } }
        add(120, 22_050, 1, AudioFormat.ENCODING_PCM_16BIT, 2)
        time += 1_234_567 // A gap, filled with silence.
        add(60, 44_100, 2, AudioFormat.ENCODING_PCM_16BIT, 2)
        time -= 50_000 // An overlap, written once.
        add(40, 48_000, 2, AudioFormat.ENCODING_PCM_FLOAT, 4)
        add(20, 8_000, 1, AudioFormat.ENCODING_PCM_8BIT, 1)
        add(20, 32_000, 1, AudioFormat.ENCODING_PCM_24BIT_PACKED, 3)
        return outputs
    }
}

private const val DECLARED_DURATION_US = 30_000_000L
private const val MIXED_FRAMES = 195_259L
private const val MIXED_SHA = "fa6703c6a1cfd3bfd1ac9715c73f23f4173128fa58223f3e7d261738eebbda57"

private fun format(rate: Int, channels: Int, encoding: Int = AudioFormat.ENCODING_PCM_16BIT) =
    MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_RAW, rate, channels).apply { setInteger(MediaFormat.KEY_PCM_ENCODING, encoding) }

internal class Output(val format: MediaFormat, val bytes: ByteArray, val ptsUs: Long)

/** One output for each packet. An output needs [lag] more packets, or the end of the stream, and then [costUs] of work.
 *  A packet keeps its slot until its output is given back. */
internal class Script(val outputs: List<Output>, val slots: Int = 4, val lag: Int = 0, val costUs: Long = 0,
                      val eosWithData: Boolean = false, val onWait: (Long) -> Unit = {}) {
    var nowUs = 0L
    var fed = 0
    var ended = false
    var taken = 0
    var released = false
    var eosReleased = false
    var format: MediaFormat? = null
    private var busyUntil = 0L
    private val readyAt = mutableListOf<Long>()
    private var outputPolls = 0

    fun schedule() {
        while (readyAt.size < outputs.size && (ended || fed > readyAt.size + lag)) {
            busyUntil = maxOf(busyUntil, nowUs) + costUs
            readyAt += busyUntil
        }
    }
    fun awaitOutput(timeoutUs: Long): Boolean {
        check(++outputPolls <= 20_000) { "Audio decoder spun without advancing the clock" }
        val at = if (taken == outputs.size && ended) nowUs else readyAt.getOrNull(taken)
        val ready = at != null && at <= nowUs + timeoutUs
        advance(if (ready) maxOf(at - nowUs, 0) else timeoutUs)
        return ready
    }
    fun advance(us: Long) {
        val before = nowUs / 1000
        nowUs += us
        if (nowUs / 1000 > before) ShadowSystemClock.advanceBy(Duration.ofMillis(nowUs / 1000 - before))
        if (us > 0) onWait(nowUs)
    }
}

private var script = Script(emptyList())

@Implements(MediaExtractor::class)
internal class PacketExtractor {
    private var at = 0
    @Implementation fun setDataSource(path: String) = Unit
    @Implementation fun getTrackCount() = 1
    @Implementation fun getTrackFormat(index: Int): MediaFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, 22_050, 1)
        .apply { setLong(MediaFormat.KEY_DURATION, DECLARED_DURATION_US) }
    @Implementation fun selectTrack(index: Int) = Unit
    @Implementation fun readSampleData(buffer: ByteBuffer, offset: Int): Int = if (at == script.outputs.size) -1 else { buffer.put(at.toByte()); 1 }
    @Implementation fun getSampleTime() = script.outputs.getOrNull(at)?.ptsUs ?: -1L
    @Implementation fun advance(): Boolean = ++at < script.outputs.size
    @Implementation fun release() = Unit
}

@Implements(MediaCodec::class)
internal class ScriptedCodec {
    private val input = ByteBuffer.allocate(16)
    @Implementation fun configure(format: MediaFormat?, surface: Surface?, crypto: MediaCrypto?, flags: Int) = Unit
    @Implementation fun start() = Unit
    @Implementation fun release() { script.released = true }
    @Implementation fun dequeueInputBuffer(timeoutUs: Long): Int {
        if (script.fed - script.taken < script.slots) return script.fed % script.slots
        script.advance(timeoutUs)
        return MediaCodec.INFO_TRY_AGAIN_LATER
    }
    @Implementation fun getInputBuffer(index: Int): ByteBuffer = input
    @Implementation fun queueInputBuffer(index: Int, offset: Int, size: Int, timeUs: Long, flags: Int) {
        check(!script.ended)
        if (flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) script.ended = true
        else {
            check(size == 1 && input.get(0) == script.fed.toByte() && timeUs == script.outputs[script.fed].ptsUs)
            script.fed++
        }
        script.schedule()
    }
    @Implementation fun dequeueOutputBuffer(info: MediaCodec.BufferInfo, timeoutUs: Long): Int {
        if (!script.awaitOutput(timeoutUs)) return MediaCodec.INFO_TRY_AGAIN_LATER
        val output = script.outputs.getOrNull(script.taken)
        if (output != null && output.format != script.format) {
            script.format = output.format
            return MediaCodec.INFO_OUTPUT_FORMAT_CHANGED
        }
        val eos = output == null || (script.eosWithData && script.ended && script.taken == script.outputs.lastIndex)
        info.set(if (output == null) 0 else 4, output?.bytes?.size ?: 0, output?.ptsUs ?: 0,
            if (eos) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
        return if (eos) 1 else 0
    }
    @Implementation fun getOutputFormat(): MediaFormat = requireNotNull(script.format)
    @Implementation fun getOutputBuffer(index: Int): ByteBuffer = ByteBuffer.wrap(ByteArray(4) + script.outputs[script.taken].bytes)
    @Implementation fun releaseOutputBuffer(index: Int, render: Boolean) {
        if (script.taken < script.outputs.size) script.taken++
        if (index == 1) script.eosReleased = true
    }

    companion object {
        @JvmStatic @Implementation fun createDecoderByType(type: String): MediaCodec = Shadow.newInstanceOf(MediaCodec::class.java)
    }
}
