package org.amicoscript.phase0

import kotlinx.coroutines.runBlocking
import java.io.File

/** Installs pinned weights already on the device through the real download path: digests, native probe and publishing. */
internal fun Models.installLocal(model: Model, weights: (String) -> File) = runBlocking {
    download(model, {}, {}, source = { url, _, _, consume ->
        weights(url).inputStream().use { consume(TransferResponse(200, null, it)) }
    }, withProbeSlot = { probe -> probe() })
}
