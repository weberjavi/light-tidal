package com.sublunar.amp.source.tidal

import com.sublunar.amp.data.StreamFormat
import com.sublunar.amp.source.serverJson
import java.net.URI
import java.util.Base64
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/** Keep only stable track references in the queue. Signed media URLs stay in this client. */
internal class TidalStreams(private val api: TidalApi) {
    private val lock = Mutex()
    private val urls = linkedMapOf<String, Pair<Long, String>>()

    fun reference(id: String, format: StreamFormat): String =
        "tidal://" + segment(id) + if (format == StreamFormat.RAW) "/LOSSLESS" else "/HIGH"

    suspend fun resolve(reference: String, fresh: Boolean): String = lock.withLock {
        val (id, wanted) = reference.removePrefix("tidal://").split('/')
        require(id.toLongOrNull() != null && wanted in setOf("LOSSLESS", "HIGH"))
        val now = System.nanoTime()
        urls.entries.removeAll { now - it.value.first > 60_000_000_000L }
        if (!fresh) urls[reference]?.let { return it.second }
        urls.remove(reference)
        for (quality in listOf(wanted, "HIGH", "LOW").distinct()) {
            val answer = try {
                api.call(
                    "tracks/$id/playbackinfopostpaywall",
                    listOf("audioquality" to quality, "playbackmode" to "STREAM", "assetpresentation" to "FULL"),
                    quick = true,
                ).body
            } catch (e: TidalFailure) {
                if (e.status == 400 || e.status == 404) continue
                throw e
            }
            val address = playableAddress(answer, id) ?: continue
            urls[reference] = now to address
            return address
        }
        throw TidalFailure(null, "No supported full stream for this track")
    }
}

/** Only an unencrypted progressive stream fits the Light SDK's byte-range proxy. */
internal fun playableAddress(answer: JsonObject, trackId: String): String? {
    if (answer.text("trackId")?.let { it != trackId } == true) return null
    if (answer.text("assetPresentation")?.let { it != "FULL" } == true) return null
    if (answer.text("manifestMimeType")?.substringBefore(';') != "application/vnd.tidal.bts") return null
    val encoded = answer.text("manifest") ?: return null
    val payload = runCatching {
        serverJson.parseToJsonElement(Base64.getDecoder().decode(encoded).decodeToString()).jsonObject
    }.getOrNull() ?: return null
    if (payload.text("encryptionType") != "NONE" || payload.text("keyId") != null) return null
    val urls = payload["urls"] as? JsonArray ?: return null
    return urls.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.firstOrNull { url ->
        val uri = runCatching { URI(url) }.getOrNull() ?: return@firstOrNull false
        uri.scheme == "https" && uri.userInfo == null && uri.host?.let {
            it.endsWith(".tidal.com") || it.endsWith(".tidalhifi.com") || it.endsWith(".akamaized.net")
        } == true
    }
}
