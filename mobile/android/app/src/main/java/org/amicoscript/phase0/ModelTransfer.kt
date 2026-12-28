package org.amicoscript.phase0

import android.net.Network
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

internal class InvalidWeights : IOException()
internal class ModelSpace : IOException()

// The reader's separate, non-resumable download uses this interface.
internal fun interface ModelSource {
    fun read(url: String, active: () -> Unit, consume: (InputStream) -> Unit)
}

internal fun interface RangeSource {
    fun read(url: String, offset: Long, active: () -> Unit, consume: (TransferResponse) -> Unit)
}

internal data class TransferResponse(val status: Int, val range: String?, val body: InputStream)

/** Only catalog URLs and manual HTTPS redirects from the model hub/CDN. No credentials or uploads. */
internal object PinnedHttps : ModelSource {
    override fun read(url: String, active: () -> Unit, consume: (InputStream) -> Unit) {
        open(null).read(url, 0, active) {
            if (it.status != 200) throw IOException("Expected a full response")
            consume(it.body)
        }
    }

    fun open(network: Network?) = RangeSource { url, offset, active, consume ->
        var target = URL(url)
        repeat(8) {
            active()
            if (!allows(target)) throw IOException("Unexpected model host")
            val response = (network?.openConnection(target) ?: target.openConnection()) as HttpsURLConnection
            try {
                response.instanceFollowRedirects = false
                response.connectTimeout = 12_000
                response.readTimeout = 12_000
                response.useCaches = false
                response.requestMethod = "GET"
                response.setRequestProperty("Accept-Encoding", "identity")
                if (offset > 0) response.setRequestProperty("Range", "bytes=$offset-")
                when (val status = response.responseCode) {
                    200, 206 -> {
                        active()
                        response.inputStream.use { consume(TransferResponse(status, response.getHeaderField("Content-Range"), it)) }
                        return@RangeSource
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

internal fun partialName(id: String, revision: String) = ".stage-$id-${revision.replace(':', '-')}"

internal fun cleanModelStages(root: File, current: Set<String>): Boolean = root.listFiles().orEmpty()
    .filter { it.name.startsWith(".stage-") && (it.name !in current || !it.isDirectory) }
    .map(File::deleteRecursively).all { it }

internal fun partialBytes(target: File, artifact: Artifact) =
    if (target.isFile) target.length().takeIf { it <= artifact.size } ?: 0L else 0L

internal fun receiveArtifact(target: File, artifact: Artifact, url: String, source: RangeSource, active: () -> Unit,
                             room: () -> Unit, progress: (Long) -> Unit) {
    val buffer = ByteArray(256 * 1024)
    if (target.length() > artifact.size) check(target.delete())
    val offset = partialBytes(target, artifact)
    progress(offset)
    if (!target.isFile || offset < artifact.size) {
        check(target.parentFile!!.isDirectory || target.parentFile!!.mkdirs())
        source.read(url, offset, active) { (status, range, body) ->
            active()
            val append = status == 206 && offset > 0 && range == "bytes $offset-${artifact.size - 1}/${artifact.size}"
            if (!append && status != 200) throw IOException("Unexpected model Content-Range")
            var size = if (append) offset else 0L
            FileOutputStream(target, append).use { output ->
                try {
                    progress(size)
                    while (true) {
                        active()
                        val count = body.read(buffer)
                        if (count < 0) break
                        active()
                        size += count
                        if (size > artifact.size) break
                        room()
                        output.write(buffer, 0, count)
                        progress(size)
                    }
                } finally { output.fd.sync() }
            }
            if (size > artifact.size) { check(target.delete()); throw InvalidWeights() }
            if (size != artifact.size) throw EOFException("Incomplete model file")
        }
    }
    val hash = MessageDigest.getInstance("SHA-256")
    target.inputStream().use { input ->
        while (true) {
            active()
            val count = input.read(buffer)
            if (count < 0) break
            hash.update(buffer, 0, count)
        }
    }
    if (target.length() != artifact.size || hash.digest().hex() != artifact.sha) {
        check(target.delete())
        throw InvalidWeights()
    }
}

internal fun discardPartial(stage: File): Boolean = stage.deleteRecursively()
