package com.sublunar.amp.source.tidal

import com.sublunar.amp.data.Album
import com.sublunar.amp.data.Catalogue
import com.sublunar.amp.data.CatalogueArtist
import com.sublunar.amp.data.CatalogueFilter
import com.sublunar.amp.data.CatalogueHit
import com.sublunar.amp.data.CatalogueLibrary
import com.sublunar.amp.data.CataloguePage
import com.sublunar.amp.data.LikeTarget
import com.sublunar.amp.data.Playlist
import com.sublunar.amp.data.ReleaseType
import com.sublunar.amp.data.Track
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal fun JsonObject.text(name: String): String? =
    (this[name] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

internal fun JsonObject.obj(name: String) = this[name] as? JsonObject
internal fun JsonObject.rows(name: String = "items") = (this[name] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
internal fun JsonObject.item() = obj("item") ?: obj("playlist") ?: this
internal fun JsonObject.count() = text("totalNumberOfItems")?.toIntOrNull()
internal fun JsonObject.time(name: String): Long =
    text(name)?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0L

private fun JsonObject.number(name: String) = text(name)?.toIntOrNull()
private fun JsonObject.date() = text("releaseDate")?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() }
private fun JsonObject.playable() = text("allowStreaming") != "false" && text("streamReady") != "false"
private fun JsonObject.title(): String? {
    val title = text("title") ?: return null
    val version = text("version") ?: return title
    return if (title.endsWith("($version)")) title else "$title ($version)"
}

internal fun JsonObject.artist(): CatalogueArtist? =
    text("id")?.let { id -> text("name")?.let { name -> CatalogueArtist(id, name, text("picture")) } }

private fun JsonObject.credits(): List<CatalogueArtist> =
    (listOfNotNull(obj("artist")?.artist()) + rows("artists").mapNotNull { it.artist() }).distinctBy { it.id }

internal fun JsonObject.album(liked: Boolean = false): Album? {
    val date = date()
    return Album(
        id = text("id") ?: return null,
        title = title() ?: return null,
        artist = credits().firstOrNull()?.name.orEmpty(),
        coverArtId = text("cover"),
        durationMs = (number("duration") ?: 0) * 1000L,
        songCount = number("numberOfTracks") ?: 0,
        year = date?.year,
        releaseDate = date?.let { it.year * 10000L + it.monthValue * 100 + it.dayOfMonth } ?: 0,
        releaseType = ReleaseType.of(listOfNotNull(text("type"))),
        liked = liked,
    )
}

internal fun JsonObject.track(onAlbum: Album? = null, liked: Boolean = false): Track? {
    if (!playable() || text("type") == "VIDEO") return null
    val release = obj("album")
    val artists = credits()
    val main = artists.firstOrNull()?.name ?: onAlbum?.artist.orEmpty()
    return Track(
        id = text("id") ?: return null,
        title = title() ?: return null,
        artist = main,
        artists = artists.joinToString("; ") { it.name },
        album = onAlbum?.title ?: release?.text("title").orEmpty(),
        albumArtist = onAlbum?.artist ?: release?.obj("artist")?.text("name") ?: main,
        albumId = onAlbum?.id ?: release?.text("id"),
        coverArtId = onAlbum?.coverArtId ?: release?.text("cover"),
        durationMs = (number("duration") ?: 0) * 1000L,
        trackNumber = number("trackNumber"),
        discNumber = number("volumeNumber"),
        year = onAlbum?.year ?: release?.date()?.year,
        playCount = 0,
        lastPlayedMs = 0,
        liked = liked,
    )
}

internal fun JsonObject.playlist(userId: String): CatalogueHit.OfPlaylist? {
    val id = text("uuid") ?: return null
    val creator = obj("creator")
    val owner = creator?.text("name") ?: creator?.text("nickname") ?: if (text("type") == "EDITORIAL") "TIDAL" else ""
    val cover = text("squareImage") ?: text("image")
    val playlist = Playlist(
        id = id, name = text("title") ?: return null, coverArtId = cover,
        createdAt = time("created"), updatedAt = time("lastUpdated"), trackIds = emptyList(),
        readOnly = creator?.text("id") != userId || text("type") != "USER",
    )
    Catalogue.keepPlaylist(id, owner, cover)
    return CatalogueHit.OfPlaylist(playlist, owner)
}

internal fun CatalogueFilter.bucket() = when (this) {
    CatalogueFilter.ARTISTS -> "artists"
    CatalogueFilter.RELEASES -> "albums"
    CatalogueFilter.TRACKS -> "tracks"
    CatalogueFilter.PLAYLISTS -> "playlists"
    CatalogueFilter.TOP -> null
}

private fun JsonObject.hit(kind: String, userId: String): CatalogueHit? = when (kind.lowercase().removeSuffix("s")) {
    "artist" -> artist()?.let { CatalogueHit.OfArtist(it) }
    "album" -> album()?.let { CatalogueHit.OfRelease(it) }
    "track" -> track()?.let { CatalogueHit.OfTrack(it) }
    "playlist" -> playlist(userId)
    else -> null
}

internal fun JsonObject.searchPage(filter: CatalogueFilter, offset: Int, userId: String): CataloguePage {
    val bucket = filter.bucket()
    val page = bucket?.let { obj(it) }
    val hits = if (bucket == null) {
        buildList {
            val top = obj("topHit")
            top?.obj("value")?.hit(top.text("type").orEmpty(), userId)?.let { add(it) }
            for (key in listOf("artists", "tracks", "albums", "playlists")) {
                addAll(obj(key)?.rows().orEmpty().take(5).mapNotNull { it.hit(key, userId) })
            }
        }
    } else {
        page?.rows().orEmpty().mapNotNull { it.hit(bucket, userId) }
    }.distinctBy { it.key }
    Catalogue.keep(hits.filterIsInstance<CatalogueHit.OfRelease>().map { it.album })
    // Offsets refer to response rows including unplayable tracks.
    val next = page?.rows()?.size?.takeIf { it > 0 }?.plus(offset)?.takeIf { it < (page.count() ?: 0) }
    return CataloguePage(hits, next)
}

internal class SavedFavorite(
    val hit: CatalogueHit,
    val added: Long,
    val released: Long?,
    val artists: List<CatalogueArtist>,
)

internal fun JsonObject.savedFavorite(target: LikeTarget): SavedFavorite? {
    val resource = item()
    val hit = when (target) {
        LikeTarget.SONG -> CatalogueHit.OfTrack(resource.track(liked = true) ?: return null)
        LikeTarget.ALBUM -> CatalogueHit.OfRelease(resource.album(liked = true) ?: return null)
        LikeTarget.ARTIST -> CatalogueHit.OfArtist(resource.artist() ?: return null)
    }
    val date = (resource.obj("album") ?: resource).date()?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli()
    val artists = if (hit is CatalogueHit.OfArtist) listOf(hit.artist) else resource.credits()
    return SavedFavorite(hit, time("created"), date, artists)
}

internal fun libraryOf(saved: List<SavedFavorite>): CatalogueLibrary {
    val added = mutableMapOf<String, Long>()
    val released = mutableMapOf<String, Long>()
    val credits = mutableMapOf<String, Set<String>>()
    val people = mutableMapOf<String, CatalogueArtist>()
    val hits = saved.sortedByDescending { it.added }.distinctBy { it.hit.key }.map { row ->
        val key = row.hit.key
        added[key] = maxOf(added[key] ?: 0L, row.added)
        row.released?.let { released[key] = it }
        credits[key] = row.artists.mapTo(mutableSetOf()) { it.id }
        for (person in row.artists) {
            val artistKey = "ar-" + person.id
            added[artistKey] = maxOf(added[artistKey] ?: 0L, row.added)
            if (people[person.id]?.imageId == null) people[person.id] = person
        }
        row.hit
    }
    val following = hits.filterIsInstance<CatalogueHit.OfArtist>()
    val favorites = hits.filterNot { it is CatalogueHit.OfArtist }
    val releases = favorites.filterIsInstance<CatalogueHit.OfRelease>().map { it.album }
    Catalogue.keep(releases)
    return CatalogueLibrary(
        tracks = favorites.filterIsInstance<CatalogueHit.OfTrack>().map { it.track },
        releases = releases, artists = people.values.sortedByDescending { added["ar-" + it.id] },
        favorites = favorites, following = following,
        addedAt = added, artistsOf = credits, releasedAt = released,
    )
}

internal fun imageUrl(id: String?, size: Int): String? {
    if (id == null || !Regex("[A-Za-z0-9-]+").matches(id)) return null
    val edge = when {
        size <= 160 -> 160
        size <= 320 -> 320
        else -> 640
    }
    val path = id.replace('-', '/')
    return "https://resources.tidal.com/images/$path/" + edge + "x$edge.jpg"
}
