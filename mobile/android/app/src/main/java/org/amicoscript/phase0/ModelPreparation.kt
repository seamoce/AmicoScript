package org.amicoscript.phase0

import android.content.Context
import android.net.ConnectivityManager
import android.net.Uri
import android.os.SystemClock
import androidx.annotation.StringRes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.net.URL
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.HttpsURLConnection

internal class InvalidWeights : IOException()
internal class ModelSpace : IOException()
private class ModelOffline : IOException()

internal fun interface ModelSource {
    fun read(url: String, active: () -> Unit, consume: (InputStream) -> Unit)
}

/** Only catalog URLs and HTTPS redirects from the model hub/CDN. No credentials, uploads or recording access. */
internal object PinnedHttps : ModelSource {
    override fun read(url: String, active: () -> Unit, consume: (InputStream) -> Unit) {
        var target = URL(url)
        repeat(8) {
            active()
            if (!allows(target)) throw IOException("Unexpected model host")
            val response = target.openConnection() as HttpsURLConnection
            try {
                response.instanceFollowRedirects = false
                response.connectTimeout = 12_000
                response.readTimeout = 12_000
                response.useCaches = false
                response.requestMethod = "GET"
                response.setRequestProperty("Accept-Encoding", "identity")
                when (response.responseCode) {
                    200 -> {
                        active()
                        response.inputStream.use(consume)
                        return
                    }
                    301, 302, 303, 307, 308 -> target = URL(target, response.getHeaderField("Location") ?: throw IOException("Missing model redirect"))
                    else -> throw IOException("Model response was not successful")
                }
            } finally { response.disconnect() }
        }
        throw IOException("Too many model redirects")
    }

    internal fun allows(url: URL): Boolean = url.protocol == "https" && url.userInfo == null && url.port in listOf(-1, 443) &&
        (url.host == "huggingface.co" || url.host.endsWith(".huggingface.co") || url.host.endsWith(".hf.co"))
}

internal sealed interface Preparation {
    val key: String
    data class Working(override val key: String, val online: Boolean, val bytes: Long = 0, val loading: Boolean = false,
                       val canceling: Boolean = false) : Preparation
    data class Ready(override val key: String) : Preparation
    data class Failed(override val key: String, val online: Boolean, @get:StringRes val reason: Int) : Preparation
}

internal fun Preparation.Working.fractionOf(model: Model) = (bytes.toDouble() / model.bytes).toFloat().coerceIn(0f, 1f)

/** One preparation at a time, coupled to the same claim as capture/transcription/model removal. */
internal class ModelPreparation(private val app: PhaseApp) {
    val state = MutableStateFlow<Preparation?>(null)
    private var canceled: AtomicBoolean? = null // ownership is on Main; the worker reads only its captured flag

    fun start(key: String, uri: Uri? = null) {
        val id = app.claim("model", app.getString(R.string.prepare_model)) ?: return
        val online = uri == null
        val flag = AtomicBoolean(false).also { canceled = it }
        state.value = Preparation.Working(key, online)
        app.io.launch {
            fun active() { if (flag.get()) throw CancellationException() }
            fun update(change: Preparation.Working.() -> Preparation.Working) = state.update { current ->
                if (current is Preparation.Working && !current.canceling) current.change() else current
            }
            val network = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            fun offline() = network.activeNetwork == null
            val result = try {
                val model = app.models.get(key)
                if (online && !app.models.ready(model) && offline()) throw ModelOffline()
                var lastUpdate = 0L
                val progress: (Long) -> Unit = {
                    val now = SystemClock.elapsedRealtime()
                    if (it == model.bytes || now - lastUpdate >= 125) { update { copy(bytes = it) }; lastUpdate = now }
                }
                val loading = { update { copy(loading = true) } }
                if (uri == null) app.models.download(model, progress, loading, ::active)
                else app.models.prepare(model, uri, progress, loading, ::active)
                Preparation.Ready(key)
            } catch (_: CancellationException) {
                null
            } catch (e: Exception) {
                if (flag.get()) null else Preparation.Failed(key, online, when {
                    e is ModelSpace -> R.string.download_space
                    e is InvalidWeights -> R.string.download_integrity
                    (state.value as? Preparation.Working)?.loading == true -> R.string.model_probe_failed
                    e is ModelOffline || online && offline() -> R.string.download_offline
                    online -> R.string.download_failed
                    else -> R.string.model_pack_failed
                })
            } catch (_: LinkageError) {
                if (flag.get()) null else Preparation.Failed(key, online, R.string.native_unavailable)
            }
            withContext(Dispatchers.Main.immediate) {
                canceled = null
                app.release(id)
                state.value = result
            }
        }
    }

    fun cancel() {
        canceled?.set(true)
        state.update { if (it is Preparation.Working) it.copy(canceling = true) else it }
    }

    fun clear() { if (state.value !is Preparation.Working) state.value = null }
}
