package com.sublunar.amp.source.tidal

import com.sublunar.amp.data.Album
import com.sublunar.amp.data.ArtistRef
import com.sublunar.amp.data.Catalogue
import com.sublunar.amp.data.CatalogueArtist
import com.sublunar.amp.data.CatalogueFilter
import com.sublunar.amp.data.CatalogueHit
import com.sublunar.amp.data.CatalogueLibrary
import com.sublunar.amp.data.CataloguePage
import com.sublunar.amp.data.CatalogueProfile
import com.sublunar.amp.data.CatalogueReleaseInfo
import com.sublunar.amp.data.CatalogueSection
import com.sublunar.amp.data.CatalogueServer
import com.sublunar.amp.data.LikeTarget
import com.sublunar.amp.data.LyricLine
import com.sublunar.amp.data.Lyrics
import com.sublunar.amp.data.LyricsRepository
import com.sublunar.amp.data.MusicFolder
import com.sublunar.amp.data.MusicServer
import com.sublunar.amp.data.RADIO_LENGTH
import com.sublunar.amp.data.RefusedWrite
import com.sublunar.amp.data.Starred
import com.sublunar.amp.data.StreamFormat
import com.sublunar.amp.data.Track
import io.ktor.http.HttpMethod
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class TidalClient(private val api: TidalApi, private val userId: String) : MusicServer, CatalogueServer {
    private val favorites = "users/" + segment(userId) + "/favorites"
    private val playlists = TidalPlaylists(api, userId)
    private val streams = TidalStreams(api)
    private val libraryLock = Mutex()
    private var collection: CatalogueLibrary? = null
    private var loadedAt = 0L

    override fun close() = api.close()
    override suspend fun ping() { api.call("sessions", quick = true) }
    override suspend fun getMusicFolders(): List<MusicFolder> = emptyList()

    override suspend fun catalogueLibrary(): CatalogueLibrary = libraryLock.withLock {
        collection?.takeIf { System.nanoTime() - loadedAt < 60_000_000_000L }?.let { return it }
        coroutineScope {
            val tracks = async { api.pages("$favorites/tracks") }
            val albums = async { api.pages("$favorites/albums") }
            val artists = async { api.pages("$favorites/artists") }
            libraryOf(tracks.await(), albums.await(), artists.await()).also {
                collection = it
                loadedAt = System.nanoTime()
            }
        }
    }

    override suspend fun catalogueRecent(): List<CatalogueHit> {
        val library = catalogueLibrary()
        val lists = playlists.all()
        return (library.favorites + library.following + lists).sortedByDescending {
            if (it is CatalogueHit.OfPlaylist) it.playlist.createdAt else library.addedAt[it.key] ?: 0L
        }
    }

    // Only sync saved albums in full. Fetching every album behind a liked song
    // would turn a library of singles into thousands of extra network requests.
    override suspend fun getAllAlbums(musicFolderId: String?) = catalogueLibrary().releases

    override suspend fun getStarred(musicFolderId: String?): Starred {
        val library = catalogueLibrary()
        return Starred(
            library.tracks.mapTo(hashSetOf()) { it.id },
            library.releases.mapTo(hashSetOf()) { it.id },
            library.following.filterIsInstance<CatalogueHit.OfArtist>().mapTo(hashSetOf()) { it.artist.name },
        )
    }

    override suspend fun getArtistIndex(musicFolderId: String?) =
        catalogueLibrary().artists.map { ArtistRef(it.id, it.name, it.imageId) }

    override suspend fun setLiked(target: LikeTarget, id: String, liked: Boolean) {
        val kind = when (target) {
            LikeTarget.SONG -> "track"
            LikeTarget.ALBUM -> "album"
            LikeTarget.ARTIST -> "artist"
        }
        val path = "$favorites/" + kind + "s"
        if (liked) {
            api.call(path, method = HttpMethod.Post, fields = listOf(kind + "Id" to segment(id)))
        } else {
            api.call(path + "/" + segment(id), method = HttpMethod.Delete)
        }
        libraryLock.withLock { collection = null }
        Catalogue.libraryChanged()
    }

    override suspend fun searchCatalogue(query: String, filter: CatalogueFilter, offset: Int): CataloguePage {
        val kinds = filter.bucket()?.uppercase() ?: "ARTISTS,ALBUMS,TRACKS,PLAYLISTS"
        return api.get(
            "search", "query" to query, "types" to kinds, "offset" to "$offset",
            "limit" to if (filter == CatalogueFilter.TOP) "5" else "40",
        ).searchPage(filter, offset, userId)
    }

    override suspend fun catalogueAlbum(id: String): Album? = Catalogue.album(id) ?:
        api.get("albums/" + segment(id)).album()?.also { Catalogue.keep(listOf(it)) }

    override suspend fun getAlbumTracks(albumId: String): List<Track> {
        val release = catalogueAlbum(albumId)
        return api.pages("albums/" + segment(albumId) + "/tracks").mapNotNull { it.item().track(release) }
    }

    override suspend fun catalogueReleaseInfo(id: String): CatalogueReleaseInfo {
        val album = api.get("albums/" + segment(id))
        return CatalogueReleaseInfo(
            listOfNotNull(
                album.text("releaseDate")?.let { "Released" to it },
                album.text("numberOfTracks")?.let { "Tracks" to it },
                album.text("upc")?.let { "UPC" to it },
                album.text("copyright")?.let { "Copyright" to it },
            ),
            about = null,
        )
    }

    override suspend fun catalogueArtistId(name: String): String? {
        libraryLock.withLock { collection?.artists?.find { it.name.equals(name, true) }?.let { return it.id } }
        return searchCatalogue(name, CatalogueFilter.ARTISTS, 0).hits.filterIsInstance<CatalogueHit.OfArtist>()
            .firstOrNull { it.artist.name.equals(name, true) }?.artist?.id
    }

    override suspend fun catalogueArtist(id: String): CatalogueProfile = coroutineScope {
        val path = "artists/" + segment(id)
        val artist = async { api.get(path).artist() ?: throw TidalFailure(404) }
        val top = async { optional { api.get("$path/toptracks", "limit" to "20").rows().mapNotNull { it.track() } } }
        val similar = async { optional { catalogueSimilarArtists(id) } }
        val albums = async { releases(id, "albums", 12) }
        val singles = async { optional { releases(id, "singles", 12) } }
        val sections = listOf(
            CatalogueSection("Albums", albums.await(), "albums"),
            CatalogueSection("EPs and Singles", singles.await(), "singles"),
        ).filter { it.albums.isNotEmpty() }
        val latest = sections.flatMap { it.albums }.maxByOrNull { it.releaseDate }
        CatalogueProfile(
            artist.await().name, top.await(), sections, similar.await().take(10),
            imageId = artist.await().imageId, latest = latest,
        )
    }

    private suspend fun releases(id: String, key: String, limit: Int? = null): List<Album> {
        val path = "artists/" + segment(id) + "/albums"
        val filter = if (key == "singles") listOf("filter" to "EPSANDSINGLES") else emptyList()
        val rows = if (limit == null) api.pages(path, filter) else api.call(path, filter + ("limit" to "$limit")).body.rows()
        return rows.mapNotNull { it.album() }.distinctBy { it.id }.also { Catalogue.keep(it) }
    }

    override suspend fun catalogueReleases(artistId: String, key: String, byPopularity: Boolean): List<Album> =
        releases(artistId, key).let { if (byPopularity) it else it.sortedByDescending(Album::releaseDate) }

    override suspend fun catalogueSimilarArtists(artistId: String): List<CatalogueArtist> =
        api.get("artists/" + segment(artistId) + "/similar").rows().mapNotNull { it.artist() }.distinctBy { it.id }

    override suspend fun catalogueLabel(id: String): CatalogueProfile = throw RefusedWrite("Labels are unavailable")

    override suspend fun getSimilarSongs(songId: String) = catalogueRadio(listOf(songId), emptyList(), RADIO_LENGTH)

    override suspend fun catalogueRadio(seeds: List<String>, exclude: Collection<String>, limit: Int): List<Track> {
        val seed = seeds.firstOrNull() ?: return emptyList()
        val heard = (exclude + seeds).toHashSet()
        return api.get("tracks/" + segment(seed) + "/radio", "limit" to "100").rows()
            .mapNotNull { it.item().track() }.filter { heard.add(it.id) }.take(limit)
    }

    override suspend fun getLyrics(songId: String): Lyrics? {
        val lyrics = try {
            api.get("tracks/" + segment(songId) + "/lyrics")
        } catch (e: TidalFailure) {
            if (e.status == 404 || e.status == 403) return null
            throw e
        }
        lyrics.text("subtitles")?.let { LyricsRepository.parseLrc(it) }?.let { return it }
        return lyrics.text("lyrics")?.let { text -> Lyrics(text.lines().map { LyricLine(null, it) }, synced = false) }
    }

    override fun coverArtUrl(coverArtId: String?) = imageUrl(coverArtId, 640)
    override fun coverArtUrl(coverArtId: String?, maxSizePx: Int) = imageUrl(coverArtId, maxSizePx)
    override fun coverIdVersioned(coverArtId: String) = true
    override val resolvesStreams = true

    override fun streamUrl(
        track: Track, format: StreamFormat, timeOffsetSeconds: Int, estimateContentLength: Boolean, sessionId: String?,
    ) = streams.reference(track.id, format)

    override suspend fun resolveStreamUrl(url: String, fresh: Boolean) = streams.resolve(url, fresh)

    override suspend fun getPlaylists() = playlists.all().map { it.playlist }
    override suspend fun getPlaylistTracks(id: String) = playlists.tracks(id)
    override suspend fun followPlaylist(id: String, follow: Boolean) = playlists.follow(id, follow)
    override suspend fun createPlaylist(name: String, songIds: List<String>) = playlists.create(name, songIds)
    override suspend fun renamePlaylist(id: String, name: String) = playlists.rename(id, name)
    override suspend fun addToPlaylist(id: String, songIds: List<String>) = playlists.add(id, songIds)
    override suspend fun deletePlaylist(id: String) = playlists.delete(id)
    override suspend fun removeFromPlaylistAt(id: String, at: Map<Int, String>) = playlists.remove(id, at)
    override suspend fun reorderPlaylist(id: String, orderedSongIds: List<String>) = playlists.reorder(id, orderedSongIds)

    /** Optional shelves should never prevent an artist page from opening. */
    private suspend fun <T> optional(read: suspend () -> List<T>): List<T> = try {
        read()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        emptyList()
    }
}
