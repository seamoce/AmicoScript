package org.amicoscript.phase0

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.os.RemoteException
import kotlinx.coroutines.CompletableDeferred
import java.io.IOException
import java.util.concurrent.CancellationException
import kotlin.concurrent.thread

private const val SEGMENTATION = "segmentation"
private const val EMBEDDING = "embedding"
private const val PCM = "pcm"
private const val FRAMES = "frames"
private const val COUNT = "count"
private const val TURNS = "turns"

/**
 * Tells voices apart in a process of its own. Sherpa's native call cannot be stopped, so stopping means ending the process.
 * It must not touch the stores of [PhaseApp]: opening them here would clean up files the app is still using.
 */
internal class SpeakerService : Service() {
    private val inbox = Messenger(Handler(Looper.getMainLooper()) { message ->
        val request = message.data
        val reply = message.replyTo
        thread(name = "voices") {
            val turns = try {
                SpeakerNative.process(requireNotNull(request.getString(SEGMENTATION)), requireNotNull(request.getString(EMBEDDING)),
                    request.getString(PCM), request.getLong(FRAMES), request.getInt(COUNT))
            } catch (_: Exception) { null } catch (_: LinkageError) { null }
            try { reply.send(Message.obtain().apply { data = Bundle().apply { putFloatArray(TURNS, turns) } }) }
            catch (_: RemoteException) { } // The app is gone, and Android unbinds this service.
        }
        true
    })

    override fun onBind(intent: Intent?): IBinder = inbox.binder

    /** Called as soon as the app lets go, whether the work is finished or canceled. */
    override fun onDestroy() = Process.killProcess(Process.myPid())
}

/** One pass of [SpeakerService]. [cancel] works at any time, also before [run]. */
internal class SpeakerPass(private val context: Context) {
    private val result = CompletableDeferred<FloatArray>()

    fun cancel() { result.completeExceptionally(CancellationException()) }

    suspend fun run(segmentation: String, embedding: String, pcm: String, frames: Long, count: Int): FloatArray {
        val replies = Messenger(Handler(Looper.getMainLooper()) { message ->
            val turns = message.data.getFloatArray(TURNS)
            if (turns != null) result.complete(turns) else fail()
            true
        })
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                if (result.isCompleted) return
                val request = Message.obtain().apply {
                    replyTo = replies
                    data = Bundle().apply {
                        putString(SEGMENTATION, segmentation); putString(EMBEDDING, embedding); putString(PCM, pcm)
                        putLong(FRAMES, frames); putInt(COUNT, count)
                    }
                }
                try { Messenger(service).send(request) } catch (_: RemoteException) { fail() }
            }
            /** Android or a native crash closed the process. Do not let the system start it again and again. */
            override fun onServiceDisconnected(name: ComponentName) { fail() }
        }
        try {
            if (!context.bindService(Intent(context, SpeakerService::class.java), connection, Context.BIND_AUTO_CREATE)) fail()
            return result.await()
        } finally { context.unbindService(connection) }
    }

    private fun fail() { result.completeExceptionally(IOException("Local diarization failed")) }
}
