package com.sublunar.amp.source.tidal

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.sublunar.amp.source.ServerHttp
import com.sublunar.amp.source.queryOf
import com.sublunar.amp.source.serverJson
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import java.io.File
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.jsonObject

@Serializable
internal class TidalSession(
    val userId: String,
    val country: String,
    val clientId: String,
    val access: String,
    val refresh: String,
    val expires: Long,
) {
    init {
        require(userId.toLongOrNull() != null && country.matches(Regex("[A-Z]{2}")))
        require(clientId.isNotBlank() && access.isNotBlank() && refresh.isNotBlank())
    }

    suspend fun renew(http: ServerHttp): TidalSession {
        val response = http.quick.post("https://auth.tidal.com/v1/oauth2/token") {
            header("Accept", "application/json")
            contentType(ContentType.Application.FormUrlEncoded)
            setBody(queryOf(listOf("grant_type" to "refresh_token", "refresh_token" to refresh, "client_id" to clientId)))
        }
        val text = response.bodyAsText()
        if (!response.status.isSuccess()) {
            if (response.status.value in 400..403) throw TidalFailure(401, "Pair again in Settings → Account")
            throw TidalFailure(response.status.value)
        }
        val json = serverJson.parseToJsonElement(text).jsonObject
        return TidalSession(
            userId, country, clientId, json.text("access_token") ?: throw TidalFailure(401),
            json.text("refresh_token") ?: refresh,
            System.currentTimeMillis() / 1000 + (json.text("expires_in")?.toLongOrNull() ?: 3600),
        )
    }
}

/**
 * MusicSource.token is a random lookup key, never a bearer token. Serialize renewals
 * across playback, sync and the UI because refresh tokens can rotate on use.
 */
internal object TidalSessions {
    private const val STORE = "AndroidKeyStore"
    private const val ALIAS = "ebb-session"
    private const val TRANSFORM = "AES/GCM/NoPadding"
    private val lock = Mutex()
    private lateinit var directory: File
    private var current: Pair<String, TidalSession>? = null

    fun attach(dir: File) { directory = dir }

    private fun file(id: String) = File(directory, "ebb-" + UUID.fromString(id) + ".bin")

    private fun key(): SecretKey {
        val store = KeyStore.getInstance(STORE).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance("AES", STORE)
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build(),
        )
        return generator.generateKey()
    }

    private fun save(id: String, session: TidalSession) {
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(id.toByteArray())
        val bytes = cipher.iv + cipher.doFinal(serverJson.encodeToString(TidalSession.serializer(), session).toByteArray())
        val temp = File(directory, "ebb-session.tmp")
        temp.writeBytes(bytes)
        check(temp.renameTo(file(id)))
        current = id to session
    }

    private fun read(id: String): TidalSession {
        current?.takeIf { it.first == id }?.let { return it.second }
        try {
            val bytes = file(id).readBytes()
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
            cipher.updateAAD(id.toByteArray())
            val text = cipher.doFinal(bytes, 12, bytes.size - 12).decodeToString()
            return serverJson.decodeFromString(TidalSession.serializer(), text).also { current = id to it }
        } catch (_: Exception) {
            throw TidalFailure(401, "Pair again in Settings → Account")
        }
    }

    suspend fun store(session: TidalSession): String = withContext(Dispatchers.IO) {
        lock.withLock { UUID.randomUUID().toString().also { save(it, session) } }
    }

    suspend fun get(id: String, http: ServerHttp, rejected: String? = null) = withContext(Dispatchers.IO) {
        lock.withLock {
            val session = read(id)
            if (session.access != rejected && session.expires > System.currentTimeMillis() / 1000 + 30) session
            else session.renew(http).also { save(id, it) }
        }
    }

    suspend fun forget(id: String) = withContext(Dispatchers.IO) {
        lock.withLock {
            if (current?.first == id) current = null
            file(id).delete()
        }
    }
}
