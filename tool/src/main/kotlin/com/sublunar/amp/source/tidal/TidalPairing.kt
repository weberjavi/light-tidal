package com.sublunar.amp.source.tidal

import com.sublunar.amp.data.NetworkGate
import com.sublunar.amp.source.serverJson
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonObject

/** The fragment is a one-time AES key, never sent to the LAN endpoint. */
internal class TidalPairing private constructor(private val address: String, private val key: ByteArray) {
    companion object {
        private val pattern = Regex("""ebb://([0-9.]+):([0-9]{4,5})/[0-9a-f]{24}#([A-Za-z0-9_-]{43})""")

        fun parse(code: String): TidalPairing {
            val (host, port, secret) = requireNotNull(pattern.matchEntire(code)).destructured
            val parts = host.split('.').map { it.toInt().also { n -> require(n in 0..255 && n.toString() == it) } }
            require(parts.size == 4 && port.toInt() in 1024..65535)
            require(parts[0] == 10 || parts[0] == 192 && parts[1] == 168 || parts[0] == 172 && parts[1] in 16..31)
            return TidalPairing(code.substringBefore('#'), Base64.getUrlDecoder().decode(secret))
        }
    }

    fun open(bytes: ByteArray): TidalSession {
        require(bytes.size in 29..32768)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, bytes, 0, 12))
        cipher.updateAAD(address.toByteArray())
        val text = cipher.doFinal(bytes, 12, bytes.size - 12).decodeToString()
        return serverJson.decodeFromString(TidalSession.serializer(), text)
    }

    suspend fun receive(): TidalSession = withTimeout(20_000) {
        val http = NetworkGate.httpClient { followRedirects = false }
        try {
            val response = http.get("http://" + address.removePrefix("ebb://"))
            require(response.status.value == 200 && response.headers["Content-Length"]?.toIntOrNull() in 29..32768)
            val session = open(response.body<ByteArray>())
            // A scanned code alone is never evidence of the account it describes.
            val check = http.get(TidalHttp.API_HOST + "/v1/sessions") {
                header("Authorization", "Bearer " + session.access)
            }
            if (!check.status.isSuccess()) throw TidalFailure(check.status.value)
            val account = serverJson.parseToJsonElement(check.bodyAsText()).jsonObject
            require(account.text("userId") == session.userId && account.text("countryCode") == session.country)
            session
        } finally {
            http.close()
        }
    }
}
