package com.sublunar.amp.source.tidal

import com.sublunar.amp.data.CatalogueLibrary
import com.sublunar.amp.data.HomeCategory
import com.sublunar.amp.data.LikeTarget
import com.sublunar.amp.log.Log
import com.sublunar.amp.log.logName
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

internal val LikeTarget.resource: String get() = when (this) {
    LikeTarget.SONG -> "track"
    LikeTarget.ALBUM -> "album"
    LikeTarget.ARTIST -> "artist"
}

/** Keep only parsed favorites in memory. An album read never waits for the track list. */
internal class TidalFavorites(private val api: TidalApi, private val base: String) {
    private val lists = LikeTarget.entries.associateWith { FavoritesList(it) }

    suspend fun invalidate(target: LikeTarget) = lists.getValue(target).clear()

    private fun targets(category: HomeCategory?) = when (category) {
        HomeCategory.SONGS -> listOf(LikeTarget.SONG)
        HomeCategory.ALBUMS -> listOf(LikeTarget.ALBUM)
        HomeCategory.FOLLOWING -> listOf(LikeTarget.ARTIST)
        HomeCategory.FAVORITES -> listOf(LikeTarget.SONG, LikeTarget.ALBUM)
        else -> LikeTarget.entries
    }

    fun preview(category: HomeCategory): Flow<CatalogueLibrary> {
        val target = targets(category).singleOrNull() ?: return emptyFlow()
        return lists.getValue(target).firstPage.filter { it.isNotEmpty() }.map { libraryOf(it) }
    }

    suspend fun read(category: HomeCategory? = null, requireComplete: Boolean = false): CatalogueLibrary = coroutineScope {
        val results = targets(category).map { async { lists.getValue(it).read() } }.awaitAll()
        val failure = results.firstNotNullOfOrNull { it.error }
        // A partial answer is useful for browsing but must never reconcile likes or prune albums.
        if (failure != null && (requireComplete || results.all { it.rows.isEmpty() })) throw failure
        libraryOf(results.flatMap { it.rows })
    }

    private class Result(val rows: List<SavedFavorite>, val error: Exception? = null)

    private inner class FavoritesList(private val target: LikeTarget) {
        private val lock = Mutex()
        private var cached: Result? = null
        private var loadedAt = 0L

        val firstPage = MutableStateFlow<List<SavedFavorite>>(emptyList())

        suspend fun clear() = lock.withLock {
            cached = null
            firstPage.value = emptyList()
        }

        suspend fun read(): Result = lock.withLock {
            cached?.takeIf { System.nanoTime() - loadedAt < 60_000_000_000L }?.let { return it }
            val saved = mutableListOf<SavedFavorite>()
            firstPage.value = emptyList()
            var offset = 0
            var incomplete = false
            try {
                do {
                    val page = api.get("$base/${target.resource}s", "limit" to "50", "offset" to "$offset")
                    val rows = page["items"] as? JsonArray ?: throw IOException("Missing favorites")
                    val total = page.count()
                    if (rows.isEmpty() && offset < (total ?: 0)) throw IOException("Incomplete favorites")
                    // Deleted/unavailable entries still occupy positions in the service's response.
                    for (row in rows) {
                        val favorite = (row as? JsonObject)?.savedFavorite(target)
                        if (favorite != null) saved += favorite else incomplete = true
                    }
                    offset += rows.size
                    if (firstPage.value.isEmpty() && saved.isNotEmpty() && offset < (total ?: offset)) {
                        firstPage.value = saved.toList()
                    }
                } while (rows.isNotEmpty() && offset < (total ?: offset))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("AmpSync", "TIDAL ${target.resource} favorites stopped at $offset: ${e.logName()}")
                return Result(saved, e)
            }
            if (incomplete) return Result(saved, IOException("Unreadable favorite"))
            Result(saved).also {
                cached = it
                loadedAt = System.nanoTime()
            }
        }
    }
}
