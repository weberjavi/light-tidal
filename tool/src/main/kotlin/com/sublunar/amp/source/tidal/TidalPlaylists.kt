package com.sublunar.amp.source.tidal

import com.sublunar.amp.data.Catalogue
import com.sublunar.amp.data.CatalogueHit
import com.sublunar.amp.data.PlaylistDrafts
import com.sublunar.amp.data.RefusedWrite
import com.sublunar.amp.data.Track
import com.sublunar.amp.data.isReorderOf
import io.ktor.http.HttpMethod
import kotlinx.serialization.json.JsonObject

internal class TidalPlaylists(private val api: TidalApi, private val userId: String) {
    private val folders = "v2/my-collection/playlists/folders"

    suspend fun all(): List<CatalogueHit.OfPlaylist> =
        api.pages("users/$userId/playlistsAndFavoritePlaylists").mapNotNull { row ->
            val hit = row.item().playlist(userId) ?: return@mapNotNull null
            val added = row.time("created").takeIf { it > 0 } ?: hit.playlist.createdAt
            hit.copy(playlist = hit.playlist.copy(createdAt = added))
        }.distinctBy { it.key }

    private fun path(id: String) = "playlists/" + segment(id)

    private suspend fun entries(id: String) = api.pages(path(id) + "/items", size = 100)

    private fun song(row: JsonObject): Track? =
        if (row.text("type") == "VIDEO") null else row.item().track()

    suspend fun tracks(id: String): List<Track> {
        val added = mutableMapOf<String, Long>()
        val tracks = entries(id).mapNotNull { row ->
            song(row)?.also { added[it.id] = row.time("created") }
        }
        Catalogue.keepPlaylistFacts(id, Catalogue.PlaylistFacts(added))
        return tracks
    }

    suspend fun follow(id: String, follow: Boolean) {
        val action = if (follow) "add-favorites" else "remove"
        val params = if (follow) listOf("folderId" to "root", "uuids" to segment(id))
        else listOf("trns" to "trn:playlist:" + segment(id))
        api.call("$folders/$action", params, HttpMethod.Put)
        Catalogue.libraryChanged()
    }

    suspend fun create(name: String, songIds: List<String>): String {
        val description = PlaylistDrafts.take(name)?.description.orEmpty()
        val params = listOf("name" to name, "description" to description, "folderId" to "root")
        val response = api.call("$folders/create-playlist", params, HttpMethod.Put)
        val id = response.body.obj("data")?.text("uuid") ?: throw RefusedWrite("Check your playlists before trying again")
        if (songIds.isNotEmpty()) {
            try {
                add(id, songIds)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // Don't retry the create and leave duplicates when only the append failed.
                throw RefusedWrite("Playlist created. Check its tracks before adding more.")
            }
        }
        return id
    }

    private suspend fun owned(id: String): Reply {
        val reply = api.call(path(id))
        if (reply.body.playlist(userId)?.playlist?.readOnly != false) throw RefusedWrite("This playlist is read-only")
        return reply
    }

    suspend fun rename(id: String, name: String) {
        val before = owned(id)
        api.call(path(id), method = HttpMethod.Post, fields = listOf(
            "title" to name, "description" to before.body.text("description").orEmpty(),
        ), etag = before.etag)
    }

    suspend fun delete(id: String) {
        val before = owned(id)
        api.call(path(id), method = HttpMethod.Delete, etag = before.etag)
    }

    suspend fun add(id: String, songIds: List<String>) {
        if (songIds.isEmpty()) return
        val before = owned(id)
        val count = before.body.text("numberOfTracks")?.toIntOrNull() ?: throw RefusedWrite()
        val videos = before.body.text("numberOfVideos")?.toIntOrNull() ?: 0
        api.call(path(id) + "/items", method = HttpMethod.Post, fields = listOf(
            "trackIds" to songIds.joinToString(",") { segment(it) },
            "toIndex" to (count + videos).toString(), "onDupes" to "ADD", "onArtifactNotFound" to "FAIL",
        ), etag = before.etag)
    }

    /** Map the visible song positions back to positions including videos and unavailable tracks. */
    suspend fun remove(id: String, at: Map<Int, String>): Boolean {
        if (at.isEmpty()) return true
        val etag = owned(id).etag ?: return false
        val visible = entries(id).mapIndexedNotNull { index, row -> song(row)?.let { index to it.id } }
        val positions = at.map { (slot, expected) ->
            val (index, actual) = visible.getOrNull(slot) ?: return false
            if (actual != expected) return false
            index
        }
        api.call(path(id) + "/items/" + positions.sortedDescending().joinToString(","), method = HttpMethod.Delete, etag = etag)
        return true
    }

    /** Move each occurrence into place from the left. Never overwrite an unseen item or concurrent edit. */
    suspend fun reorder(id: String, wanted: List<String>): Boolean {
        var etag = owned(id).etag ?: return false
        val actual = entries(id).map { song(it)?.id ?: return false }.toMutableList()
        if (!isReorderOf(wanted, actual)) return false
        for ((target, track) in wanted.withIndex()) {
            if (actual[target] == track) continue
            val from = (target + 1 until actual.size).first { actual[it] == track }
            val response = api.call(path(id) + "/items/$from", method = HttpMethod.Post,
                fields = listOf("toIndex" to "$target"), etag = etag)
            actual.add(target, actual.removeAt(from))
            if (response.etag != null) {
                etag = response.etag
            } else {
                // Some successful writes carry no new version. Check the entire
                // list before using a fresh version for the next move.
                etag = owned(id).etag ?: return false
                if (entries(id).map { song(it)?.id } != actual) return false
            }
        }
        return true
    }
}
