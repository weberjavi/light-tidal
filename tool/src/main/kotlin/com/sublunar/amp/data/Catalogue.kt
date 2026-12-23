package com.sublunar.amp.data

import com.sublunar.amp.log.Log
import com.sublunar.amp.log.logName
import com.sublunar.amp.source.serverJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File

/** What a catalogue search lists, in the filter row's order and under Qobuz's names. */
enum class CatalogueFilter(val label: String) {
    TOP("Top Results"),
    ARTISTS("Artists"),
    RELEASES("Releases"),
    TRACKS("Tracks"),
    PLAYLISTS("Playlists"),
}

/** An artist as a catalogue knows them: by id, where the library's artists are names. */
data class CatalogueArtist(val id: String, val name: String, val imageId: String?)

data class CatalogueLabel(val id: String, val name: String, val imageId: String? = null)

/** One row of catalogue results. [key] is unique within one result list. */
sealed interface CatalogueHit {
    val key: String

    data class OfArtist(val artist: CatalogueArtist) : CatalogueHit {
        override val key: String get() = "ar-${artist.id}"
    }

    data class OfRelease(val album: Album) : CatalogueHit {
        override val key: String get() = "al-${album.id}"
    }

    data class OfTrack(val track: Track) : CatalogueHit {
        override val key: String get() = "tr-${track.id}"
    }

    data class OfPlaylist(val playlist: Playlist, val owner: String) : CatalogueHit {
        override val key: String get() = "pl-${playlist.id}"
    }

    data class OfLabel(val label: CatalogueLabel) : CatalogueHit {
        override val key: String get() = "lb-${label.id}"
    }
}

/** A page of results, and where the next starts; null when this was the last. */
class CataloguePage(val hits: List<CatalogueHit>, val next: Int?)

/**
 * An artist's or a label's page: their most played tracks, then their releases
 * in the catalogue's own sections.
 */
class CatalogueProfile(
    val name: String,
    val topTracks: List<Track>,
    val sections: List<CatalogueSection>,
    /** Artists like this one, as the catalogue pairs them: an artist's page alone has them. */
    val similar: List<CatalogueArtist> = emptyList(),
    /** An artist's photo. */
    val imageId: String? = null,
    /** An artist's newest release, and the day it came out, as yyyy-MM-dd. */
    val latest: Album? = null,
    val latestDate: String? = null,
    /** The critics' picks among an artist's releases, apart from [sections]. */
    val awarded: CatalogueSection? = null,
    /** The catalogue's own playlists of an artist. */
    val playlists: List<Playlist> = emptyList(),
    /** An artist's biography, or a label's description: HTML of a few tags. */
    val bio: String? = null,
    /** A label's facts, as the catalogue's app shows them under About: Creation, Origin, Founders, Genres. */
    val facts: List<Pair<String, String>> = emptyList(),
)

/** [key] names the section to the catalogue, to read it whole: see [CatalogueServer.catalogueReleases]. */
class CatalogueSection(val title: String, val albums: List<Album>, val key: String? = null)

/**
 * The account's library as the catalogue's own apps list it, each list newest
 * first: tracks and releases added, artists (followed, and those of what was
 * added), favorites (tracks and releases together) and what is followed.
 */
class CatalogueLibrary(
    val tracks: List<Track>,
    val releases: List<Album>,
    val artists: List<CatalogueArtist>,
    val favorites: List<CatalogueHit>,
    val following: List<CatalogueHit>,
    /** The labels followed and those of what was added, newest first. */
    val labels: List<CatalogueLabel> = emptyList(),
    /** How many of the tracks and releases added are each label's, by label id: Most Present. */
    val labelCounts: Map<String, Int> = emptyMap(),
    /** When each entry was added or followed, by its [CatalogueHit.key]. */
    val addedAt: Map<String, Long> = emptyMap(),
    /** When each entry last began to play on this phone, by its key: an artist or label by their songs'. */
    val playedAt: Map<String, Long> = emptyMap(),
    /** The label each track and release added is on, by its key. */
    val labelOf: Map<String, String> = emptyMap(),
    /** The artists each track and release added is by, by its key: its own and its release's. */
    val artistsOf: Map<String, Set<String>> = emptyMap(),
    /** When each track and release added came out, by its key, in ms: a track's its release's. */
    val releasedAt: Map<String, Long> = emptyMap(),
)

/**
 * A server with a catalogue beyond the account's library: what search finds,
 * and the pages it leads to. The library stays the account's own favorites.
 */
interface CatalogueServer {
    /** A release's facts and the catalogue's words on it, read when asked: its name tapped on its page. */
    suspend fun catalogueReleaseInfo(id: String): CatalogueReleaseInfo? = null

    suspend fun searchCatalogue(query: String, filter: CatalogueFilter, offset: Int): CataloguePage

    /** An album's record when it isn't in the library: the album page's card. */
    suspend fun catalogueAlbum(id: String): Album?

    suspend fun catalogueArtist(id: String): CatalogueProfile

    /** All of an artist's releases in one of their page's sections, by its key: newest first, or [byPopularity] most played first. */
    suspend fun catalogueReleases(artistId: String, key: String, byPopularity: Boolean = false): List<Album> = emptyList()

    /** As many of the artists paired with [artistId]'s as the catalogue lists. */
    suspend fun catalogueSimilarArtists(artistId: String): List<CatalogueArtist> = emptyList()

    suspend fun catalogueLabel(id: String): CatalogueProfile

    /** All of a label's releases in one of its page's sections, by the section's key. */
    suspend fun catalogueLabelReleases(labelId: String, key: String): List<Album> = emptyList()

    /** A label's picture, where the catalogue has one: a release's Released by. */
    suspend fun labelPicture(id: String): String? = null

    /** All of the catalogue's playlists of a label. */
    suspend fun catalogueLabelPlaylists(labelId: String): List<Playlist> = emptyList()

    /** Follow a label, or stop following it. */
    suspend fun followLabel(id: String, follow: Boolean) {}

    /** Follow another listener's playlist, or stop following it. */
    suspend fun followPlaylist(id: String, follow: Boolean) {}

    /** The catalogue's id for an artist a song or album names; null when it has none by that name. */
    suspend fun catalogueArtistId(name: String): String?

    /** An early batch for a single list while its remaining pages load, including during a background sync. */
    fun cataloguePreview(category: HomeCategory): Flow<CatalogueLibrary>

    /** Read the lists a page uses, or the whole library for a cross-category search. */
    suspend fun catalogueLibrary(category: HomeCategory? = null): CatalogueLibrary

    /** All of the library in one list, newest first: what was added and followed, and the playlists. */
    suspend fun catalogueRecent(library: CatalogueLibrary): List<CatalogueHit>

    /** What the account bought, releases and tracks together, newest first. */
    suspend fun cataloguePurchases(): List<CatalogueHit> = emptyList()

    /**
     * Up to [limit] songs to follow [seeds], the last few heard, as the
     * catalogue's own apps go on when a queue runs out; none of [exclude].
     */
    suspend fun catalogueRadio(seeds: List<String>, exclude: Collection<String>, limit: Int): List<Track>
}

/**
 * What the catalogue has shown, for the pages that otherwise read the library:
 * albums met in results, so an album page has its card; and the queue's songs,
 * kept on the phone, so a queue of songs from outside the library comes back
 * after a restart (the saved queue is ids, restored against the library).
 */
object Catalogue {

    private val changes = MutableStateFlow(0)

    /** Counts the account's favorites changing, for the pages that list them to read them again. */
    val libraryChanges: StateFlow<Int> = changes

    fun libraryChanged() = changes.update { it + 1 }

    private val albums = object : LinkedHashMap<String, Album>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Album>?) = size > ALBUMS_KEPT
    }

    fun album(id: String): Album? = synchronized(albums) { albums[id] }

    /** Who made a playlist and its picture, as Qobuz last described it: for its page's card. */
    data class PlaylistCard(val owner: String?, val coverArtId: String?)

    private val playlistCards = MutableStateFlow<Map<String, PlaylistCard>>(emptyMap())

    val playlists: StateFlow<Map<String, PlaylistCard>> get() = playlistCards

    private val albumLabels = MutableStateFlow<Map<String, CatalogueLabel>>(emptyMap())

    /** Which label put out a release, as its page read it: Released by, at its end. */
    val releaseLabels: StateFlow<Map<String, CatalogueLabel>> get() = albumLabels

    fun keepAlbumLabel(albumId: String, label: CatalogueLabel) {
        if (label.name.isBlank()) return
        albumLabels.update { if (it[albumId] == label) it else it + (albumId to label) }
    }

    private val followsHere = MutableStateFlow<Map<String, Boolean>>(emptyMap())

    /**
     * Follows made here since the app started, by kind and id ("lb-1", "ar-2",
     * "pl-3"): shown at once, before Qobuz's lists, read again, catch up.
     */
    val follows: StateFlow<Map<String, Boolean>> get() = followsHere

    fun followedHere(key: String, follow: Boolean) {
        followsHere.update { it + (key to follow) }
    }

    /** What a playlist's Recently Added and Label sorts go by, by song id: when each was added, and its record's label. */
    data class PlaylistFacts(val added: Map<String, Long> = emptyMap(), val labels: Map<String, String> = emptyMap())

    private val playlistFacts = MutableStateFlow<Map<String, PlaylistFacts>>(emptyMap())

    fun factsOf(playlistId: String): PlaylistFacts = playlistFacts.value[playlistId] ?: PlaylistFacts()

    fun keepPlaylistFacts(id: String, facts: PlaylistFacts) {
        playlistFacts.update { it + (id to facts) }
    }

    fun keepPlaylist(id: String, owner: String?, coverArtId: String?) {
        playlistCards.update { held ->
            val was = held[id]
            val now = PlaylistCard(owner?.takeIf { it.isNotBlank() } ?: was?.owner, coverArtId ?: was?.coverArtId)
            if (now == was) held else held + (id to now)
        }
    }

    fun keep(found: Collection<Album>) {
        if (found.isEmpty()) return
        synchronized(albums) { found.forEach { albums[it.id] = it } }
    }

    private var file: File? = null
    @Volatile private var queue: List<Track>? = null
    private var queueIds: List<String> = emptyList()

    fun attach(filesDir: File) {
        file = File(filesDir, "catalogue-queue.json")
        CataloguePrefs.attach(filesDir)
    }

    /** The queue's songs as last kept — read once, off the main thread. */
    suspend fun queueTracks(): List<Track> = queue ?: withContext(Dispatchers.IO) {
        val read = runCatching {
            file?.takeIf { it.exists() }?.readText()?.let { serverJson.decodeFromString(ListSerializer(KeptTrack.serializer()), it) }
        }.onFailure { Log.w("AmpLife", "catalogue queue unread: ${it.logName()}") }
            .getOrNull().orEmpty().map { it.toTrack() }
        queueIds = read.map { it.id }
        queue = read
        read
    }

    /** Drop account-specific metadata and the saved queue on sign-out. */
    suspend fun forgetAccount() {
        synchronized(albums) { albums.clear() }
        playlistCards.value = emptyMap()
        albumLabels.value = emptyMap()
        followsHere.value = emptyMap()
        playlistFacts.value = emptyMap()
        queueIds = emptyList()
        queue = emptyList()
        withContext(Dispatchers.IO) { file?.delete() }
    }

    /** Keep [tracks], the saved slice of the queue, when they differ from what is kept. */
    suspend fun keepQueue(tracks: List<Track>) {
        val ids = tracks.map { it.id }
        if (ids == queueIds) return
        queueIds = ids
        queue = tracks
        withContext(Dispatchers.IO) {
            runCatching {
                file?.writeText(serverJson.encodeToString(ListSerializer(KeptTrack.serializer()), tracks.map(::KeptTrack)))
            }.onFailure { Log.w("AmpLife", "catalogue queue not kept: ${it.logName()}") }
        }
    }

    private const val ALBUMS_KEPT = 500
}

/** A queued song as kept on the phone: what playing it and showing it need. */
@Serializable
private data class KeptTrack(
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val albumArtist: String,
    val albumId: String? = null,
    val coverArtId: String? = null,
    val durationMs: Long = 0,
    val trackNumber: Int? = null,
    val discNumber: Int? = null,
    val year: Int? = null,
    val genre: String = "",
    val composer: String = "",
    val codec: String = "",
) {
    constructor(t: Track) : this(
        t.id, t.title, t.artist, t.album, t.albumArtist, t.albumId, t.coverArtId, t.durationMs,
        t.trackNumber, t.discNumber, t.year, t.genre, t.composer, t.codec,
    )

    fun toTrack() = Track(
        id = id,
        title = title,
        artist = artist,
        album = album,
        albumArtist = albumArtist,
        albumId = albumId,
        coverArtId = coverArtId,
        durationMs = durationMs,
        trackNumber = trackNumber,
        discNumber = discNumber,
        year = year,
        playCount = 0,
        lastPlayedMs = 0,
        genre = genre,
        composer = composer,
        codec = codec,
    )
}

/** Who can see a new playlist, and who can add to it. */
enum class PlaylistMode(val label: String) { PRIVATE("Private"), PUBLIC("Public"), COLLABORATIVE("Collaborative") }

/** What a playlist about to be made says of itself, past its name. */
data class PlaylistDraft(val description: String, val mode: PlaylistMode)

/**
 * A new playlist's description and mode, by its name, from the screen that
 * asks for them to the catalogue that makes it: the library's own create
 * carries a name and songs only.
 */
object PlaylistDrafts {
    private val drafts = java.util.concurrent.ConcurrentHashMap<String, PlaylistDraft>()

    fun put(name: String, draft: PlaylistDraft) {
        drafts[name.trim()] = draft
    }

    fun take(name: String): PlaylistDraft? = drafts.remove(name.trim())
}

/** A release's facts, as its info page lists them, and the catalogue's own words on it (HTML of a few tags). */
class CatalogueReleaseInfo(val facts: List<Pair<String, String>>, val about: String?)
