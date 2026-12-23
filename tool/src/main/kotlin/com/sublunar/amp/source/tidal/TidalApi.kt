package com.sublunar.amp.source.tidal

import com.sublunar.amp.data.ServerException
import com.sublunar.amp.source.ServerHttp
import com.sublunar.amp.source.queryOf
import com.sublunar.amp.source.serverJson
import com.sublunar.amp.source.serverUrl
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

internal class TidalFailure(status: Int?, message: String = "TIDAL returned $status") : ServerException(message, status) {
    override val refusedLogin = status == 401
}

internal class Reply(val body: JsonObject, val etag: String? = null)
internal typealias Params = List<Pair<String, String>>

internal interface TidalApi {
    suspend fun call(
        path: String,
        params: Params = emptyList(),
        method: HttpMethod = HttpMethod.Get,
        fields: Params = emptyList(),
        etag: String? = null,
        quick: Boolean = false,
    ): Reply

    fun close() {}
}

internal suspend fun TidalApi.get(path: String, vararg params: Pair<String, String>): JsonObject =
    call(path, params.toList()).body

/** Segments are opaque IDs. Never treat a server-provided ID as an arbitrary URL or path. */
internal fun segment(id: String): String = id.also { require(Regex("[a-zA-Z0-9_-]+").matches(it)) }

internal suspend fun TidalApi.pages(path: String, params: Params = emptyList(), size: Int = 50): List<JsonObject> {
    val result = mutableListOf<JsonObject>()
    var offset = 0
    do {
        val page = call(path, params + listOf("limit" to "$size", "offset" to "$offset")).body
        val rows = page.rows()
        // Dropping a malformed row would shift every subsequent playlist position.
        if (rows.size != (page["items"] as? JsonArray)?.size || rows.isEmpty() && offset < (page.count() ?: 0)) {
            throw IOException("Incomplete TIDAL collection")
        }
        result += rows
        offset += rows.size
    } while (rows.isNotEmpty() && offset < (page.count() ?: offset))
    return result
}

/** Stop queue prefetch, sync and catalogue calls together when TIDAL asks us to wait. */
internal class TidalBackoff(private val now: () -> Long = System::currentTimeMillis) {
    private val resumeAt = AtomicLong()

    fun record(status: Int, retryAfter: String?, body: String) {
        val fallback = when {
            status == 429 -> 60L
            status == 403 && (body.contains("abuse", true) || body.contains("suspend", true)) -> 1800L
            else -> return
        }
        val seconds = retryAfter?.toLongOrNull()?.takeIf { it in 1..Int.MAX_VALUE.toLong() } ?: fallback
        val until = now() + seconds * 1000
        resumeAt.updateAndGet { maxOf(it, until) }
    }

    fun check() {
        if (now() < resumeAt.get()) throw TidalFailure(429, "TIDAL asked Ebb to wait. Try again later.")
    }
}

internal class TidalHttp(private val key: String) : TidalApi {
    private val http = ServerHttp()
    override fun close() = http.close()

    override suspend fun call(
        path: String, params: Params, method: HttpMethod, fields: Params, etag: String?, quick: Boolean,
    ): Reply {
        val client = if (quick) http.quick else http.bulk
        backoff.check()
        var auth = TidalSessions.get(key, http)
        repeat(2) { attempt ->
            backoff.check()
            val route = if (path.startsWith("v2/")) "/$path" else "/v1/$path"
            val url = serverUrl(API_HOST, route, params + ("countryCode" to auth.country))
            val response = client.request(url) {
                this.method = method
                header("Authorization", "Bearer " + auth.access)
                header("Accept", "application/json")
                etag?.let { header("If-None-Match", it) }
                if (fields.isNotEmpty()) {
                    contentType(ContentType.Application.FormUrlEncoded)
                    setBody(queryOf(fields))
                }
            }
            val body = response.bodyAsText()
            if (response.status.value == 401 && attempt == 0) {
                auth = TidalSessions.get(key, http, rejected = auth.access)
            } else {
                if (!response.status.isSuccess()) {
                    backoff.record(response.status.value, response.headers["Retry-After"], body)
                    throw TidalFailure(response.status.value)
                }
                val json = if (body.isBlank()) JsonObject(emptyMap()) else serverJson.parseToJsonElement(body).jsonObject
                return Reply(json, response.headers["ETag"])
            }
        }
        throw TidalFailure(401)
    }

    companion object {
        private val backoff = TidalBackoff()
        const val API_HOST = "https://api.tidal.com"
    }
}
