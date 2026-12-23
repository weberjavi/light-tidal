package com.sublunar.amp.ui.screens

import com.sublunar.amp.ui.components.rememberSelection
import com.sublunar.amp.ui.components.SelectionHeader
import com.sublunar.amp.data.Track
import com.sublunar.amp.data.titleKey
import com.sublunar.amp.ui.components.indexLetterOf
import com.sublunar.amp.ui.components.PlayAllRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import com.sublunar.amp.App
import com.sublunar.amp.data.Catalogue
import com.sublunar.amp.data.CatalogueArtist
import com.sublunar.amp.data.CatalogueLabel
import com.sublunar.amp.data.CatalogueHit
import com.sublunar.amp.data.CatalogueLibrary
import com.sublunar.amp.data.CatalogueServer
import com.sublunar.amp.data.HomeCategory
import com.sublunar.amp.data.ServerException
import com.sublunar.amp.log.Log
import com.sublunar.amp.log.logName
import com.sublunar.amp.ui.components.AppHeader
import com.sublunar.amp.ui.components.CenteredNote
import com.sublunar.amp.ui.components.EmptyState
import com.thelightphone.sdk.SealedLightActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.withContext
import androidx.compose.runtime.remember
import com.sublunar.amp.ui.components.HeaderAction
import com.sublunar.amp.ui.components.AppIcons

/**
 * One of the library home's lists for a catalogue — All, Playlists, Tracks,
 * Releases, Artists, Favorites, Following or Purchased — in the order its More
 * chooses, as a list or a grid, with the A–Z strip while the order is by a
 * name. Read again each time it shows and when a favorite changes, so a like
 * undone is gone.
 */
class CatalogueLibraryScreen(sealed: SealedLightActivity, private val category: HomeCategory) : AmpScreen<Unit>(sealed) {

    // On the screen, which outlives its composition under the pages it opens;
    // from the last time the list showed, so it opens at once.
    private val hits = mutableStateOf(lastShown[category])
    private val library = mutableStateOf(lastLibrary)
    private val failure = mutableStateOf<String?>(null)

    @Composable
    override fun Content() {
        val changes by Catalogue.libraryChanges.collectAsState()
        val playlists by App.playlists.allPlaylists.collectAsState()
        val client by App.serverClient.collectAsState()
        LaunchedEffect(changes, client) {
            val catalogue = client as? CatalogueServer ?: return@LaunchedEffect
            if (category == HomeCategory.PLAYLISTS) {
                App.playlists.refreshPlaylists()
                return@LaunchedEffect
            }
            try {
                val (read, rows) = withContext(Dispatchers.Default) {
                    val read = catalogue.catalogueLibrary(category)
                    read to catalogue.read(read)
                }
                library.value = read.also { lastLibrary = it }
                hits.value = rows.also { lastShown[category] = it }
                failure.value = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("AmpSync", "catalogue library failed: ${e.logName()}")
                failure.value = when (val status = (e as? ServerException)?.status) {
                    401 -> "Sign in again in Settings → Account"
                    429 -> "TIDAL asked Ebb to wait. Try again later."
                    null -> "Couldn’t load ${category.title}. Reopen to retry."
                    else -> "Couldn’t load ${category.title} (HTTP $status)"
                }
            }
        }
        val anchor = "catalogue-library:${category.name}"
        val sorts = sortsOf(category)
        val sortKey = if (category == HomeCategory.RECENT) ALL_SORT else "library.${category.name.lowercase()}.sort"
        val viewKey = "library.${category.name.lowercase()}.view"
        val sort = rememberCatalogueSort(sortKey, sorts.default)
        val view = rememberCatalogueView(viewKey)
        val sourceId = App.source.collectAsState().value.id
        val playlistPlays = App.settings.playlistPlays.state.collectAsState().value[sourceId].orEmpty()
        val coversHidden by App.hideArtwork.collectAsState()
        val photosHidden by App.hideArtistImages.collectAsState()
        // Sync may already own the request. Show its first page without starting a second fetch.
        val preview by remember(client, category) {
            (client as? CatalogueServer)?.cataloguePreview(category) ?: emptyFlow()
        }.collectAsState(initial = null)
        val read = if (category == HomeCategory.PLAYLISTS) {
            remember(playlists) { playlists.map { CatalogueHit.OfPlaylist(it, owner = "") } }
        } else {
            hits.value ?: remember(preview) { preview?.let { hitsOf(it) } }
        }
        val lib = if (hits.value == null) preview else library.value
        val shown = remember(read, sort, lib, playlistPlays) { read?.let { sortedHits(it, sort, lib, playlistPlays) } }
        val named = sort.id in NAME_ORDERS
        // Songs, held, offer Select, as a release's do: then ticked, and acted on together from the bar.
        val selection = rememberSelection("library:${category.name}")
        val shownTracks = shown.orEmpty().filterIsInstance<CatalogueHit.OfTrack>().map { it.track }
        val selectionBar = @Composable {
            SelectionBar(selection) { openSelectionActions(selection.pick(shownTracks) { it.id }, selection) }
        }
        LibrarySubPage(bar = selectionBar.takeIf { selection.active }) {
            if (selection.active) {
                SelectionHeader(selection)
            } else {
                AppHeader(
                    onBack = { goBack() },
                    title = category.title,
                    rightAction = HeaderAction(AppIcons.Sort) {
                        go { CatalogueMoreScreen(it, category.title, sortKey, sorts.options, viewKey = viewKey, anchor = anchor, default = sorts.default) }
                    },
                )
            }
            when {
                shown.isNullOrEmpty() && failure.value != null -> EmptyState(failure.value.orEmpty())
                shown == null -> CenteredNote("Loading…")
                shown.isEmpty() && category != HomeCategory.PLAYLISTS -> EmptyState(emptyNote())
                else -> {
                    val tracks = shown.filterIsInstance<CatalogueHit.OfTrack>().map { it.track }
                    // Ticks need rows: a grid is a list while selecting.
                    val grid = view == CatalogueView.GRID && !selection.active
                    val rows = if (grid) shown.chunked(GRID_ACROSS) else shown.map { listOf(it) }
                    val letters = if (!named) emptyList() else rows.map { indexLetterOf(nameKey(it.first(), sort.id, lib)) }
                    val newRow = category == HomeCategory.PLAYLISTS
                    IndexedList(anchor = anchor, letters = letters, headerCount = if (newRow && !selection.active) 1 else 0, reversed = sort.reversed) {
                        if (newRow && !selection.active) {
                            item(key = "new") {
                                PlayAllRow(AppIcons.Add, "New Playlist", headsList = true, oneLineList = true) { newPlaylist() }
                            }
                        }
                        if (grid) {
                            catalogueGrid(shown, key = { it.key }) { hit, cell ->
                                val person = hit is CatalogueHit.OfArtist || hit is CatalogueHit.OfLabel
                                ShelfTile(
                                    artOf(hit),
                                    searchEntry(hit).title,
                                    tileLine(hit),
                                    cell,
                                    if (hit is CatalogueHit.OfArtist) photosHidden else coversHidden,
                                    round = person,
                                    onLongClick = holdOf(hit),
                                    centered = person,
                                ) { openTile(hit, tracks) }
                            }
                        } else {
                            items(shown, key = { it.key }) { hit ->
                                // In the mixed lists, each row says what it is.
                                CatalogueHitRow(
                                    hit,
                                    kind = category in MIXED,
                                    onArtist = ::openLibraryArtist,
                                    onLabel = ::openLibraryLabel,
                                    selected = { track -> if (selection.active) track.id in selection.selected else null },
                                    onHoldTrack = { track ->
                                        if (!selection.active) go { TrackActionsScreen(it, track.id, known = track, onSelect = { selection.begin(track.id) }) }
                                    },
                                ) { track ->
                                    if (selection.active) selection.toggle(track.id) else playFromRow(tracks, tracks.indexOf(track))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    /** A tile's tap: an artist or label opens on what of theirs was added, as their rows do. */
    private fun openTile(hit: CatalogueHit, tracks: List<Track>) {
        when (hit) {
            is CatalogueHit.OfArtist -> openLibraryArtist(hit.artist)
            is CatalogueHit.OfLabel -> openLibraryLabel(hit.label)
            else -> openHit(hit, tracks)
        }
    }

    /** A tile's hold, where its row has one. */
    private fun holdOf(hit: CatalogueHit): (() -> Unit)? = when (hit) {
        is CatalogueHit.OfTrack -> ({ go { TrackActionsScreen(it, hit.track.id, known = hit.track) } })
        is CatalogueHit.OfRelease -> ({ holdRelease(hit.album) })
        is CatalogueHit.OfPlaylist -> ({ holdPlaylist(hit.playlist) })
        is CatalogueHit.OfArtist -> ({ holdArtist(hit.artist) })
        else -> null
    }

    /** An artist from the library: what of theirs was added, with the way to their whole page. */
    private fun openLibraryArtist(artist: CatalogueArtist) {
        go { CatalogueLibraryArtistScreen(it, artist.id, artist.name, artist.imageId) }
    }

    /** A label from the library: what of it was added, with the way to its whole page. */
    private fun openLibraryLabel(label: CatalogueLabel) {
        go { CatalogueLibraryArtistScreen(it, label.id, label.name, label.imageId, label = true) }
    }

    private suspend fun CatalogueServer.read(library: CatalogueLibrary): List<CatalogueHit> = when (category) {
        HomeCategory.RECENT -> catalogueRecent(library)
        HomeCategory.PURCHASED -> cataloguePurchases()
        else -> hitsOf(library)
    }

    private fun hitsOf(library: CatalogueLibrary): List<CatalogueHit> = when (category) {
        HomeCategory.SONGS -> library.tracks.map { CatalogueHit.OfTrack(it) }
        HomeCategory.ALBUMS -> library.releases.map { CatalogueHit.OfRelease(it) }
        HomeCategory.ARTISTS -> library.artists.map { CatalogueHit.OfArtist(it) }
        HomeCategory.FAVORITES -> library.favorites
        HomeCategory.FOLLOWING -> library.following
        else -> emptyList()
    }

    private fun emptyNote(): String = when (category) {
        HomeCategory.SONGS -> "No liked tracks on TIDAL"
        HomeCategory.ALBUMS -> "No saved albums on TIDAL"
        HomeCategory.ARTISTS -> "No artists in your library"
        HomeCategory.FOLLOWING -> "You don't follow anyone yet"
        HomeCategory.RECENT -> "Your library is empty"
        HomeCategory.PURCHASED -> "Nothing purchased yet"
        else -> "No favorites yet"
    }
}

/** A tile's second line: who made it, or what it is. */
private fun tileLine(hit: CatalogueHit): String = when (hit) {
    is CatalogueHit.OfTrack -> hit.track.artist
    is CatalogueHit.OfRelease -> hit.album.artist
    is CatalogueHit.OfArtist -> "Artist"
    is CatalogueHit.OfLabel -> "Label"
    else -> ""
}

/** A page's orders, and the one it opens in. */
private class PageSorts(val options: List<CatalogueSortOption>, val default: CatalogueSortOption)

private val ADDED = CatalogueSortOption("added", "Recently Added", descendingByNature = true)
private val PLAYED = CatalogueSortOption("played", "Recently Played", descendingByNature = true)
private val NAME = CatalogueSortOption("name", "Alphabetical", descendingByNature = false)
private val DATE = CatalogueSortOption("date", "Release Date", descendingByNature = true)
private val RELEASE = CatalogueSortOption("release", "Release", descendingByNature = false)
private val ARTIST = CatalogueSortOption("artist", "Artist", descendingByNature = false)
private val LABEL = CatalogueSortOption("label", "Label", descendingByNature = false)
private val UPDATED = CatalogueSortOption("updated", "Recently Updated", descendingByNature = true)
private val CUSTOM = CatalogueSortOption("custom", "Custom Order", descendingByNature = false)

/** The orders by a name, which have the A–Z strip. */
private val NAME_ORDERS = setOf(NAME.id, RELEASE.id, ARTIST.id, LABEL.id)

private fun sortsOf(category: HomeCategory): PageSorts = when (category) {
    HomeCategory.PLAYLISTS -> PageSorts(listOf(ADDED, UPDATED, PLAYED, CUSTOM, NAME), ADDED)
    HomeCategory.SONGS -> PageSorts(listOf(ADDED, NAME, RELEASE, ARTIST), ADDED)
    HomeCategory.ALBUMS -> PageSorts(listOf(ADDED, DATE, NAME, ARTIST), ADDED)
    HomeCategory.ARTISTS -> PageSorts(listOf(ADDED, NAME), NAME)
    HomeCategory.FAVORITES -> PageSorts(listOf(ADDED, NAME), ADDED)
    else -> PageSorts(listOf(ADDED, NAME), ADDED)
}

/**
 * [hits] in [sort]'s order. As added is the order read (newest first), a
 * playlist's when it was made or followed; Custom Order is Qobuz's own order
 * of the playlists; ties fall back to as added.
 */
private fun sortedHits(
    hits: List<CatalogueHit>,
    sort: CatalogueSort,
    library: CatalogueLibrary?,
    playlistPlays: Map<String, Long>,
): List<CatalogueHit> {
    val rank = hits.withIndex().associate { it.value.key to it.index }
    val asRead = compareBy<CatalogueHit> { rank[it.key] ?: 0 }
    fun playedAt(hit: CatalogueHit) =
        if (hit is CatalogueHit.OfPlaylist) playlistPlays[hit.playlist.id] ?: 0L else library?.playedAt?.get(hit.key) ?: 0L
    fun releasedAt(hit: CatalogueHit) = when (hit) {
        is CatalogueHit.OfRelease -> hit.album.releaseDate
        else -> library?.releasedAt?.get(hit.key) ?: 0L
    }
    val natural = when (sort.id) {
        ADDED.id -> compareByDescending<CatalogueHit> { (it as? CatalogueHit.OfPlaylist)?.playlist?.createdAt ?: library?.addedAt?.get(it.key) ?: 0L }.then(asRead)
        PLAYED.id -> compareByDescending<CatalogueHit> { playedAt(it) }.then(asRead)
        DATE.id -> compareByDescending<CatalogueHit> { releasedAt(it) }.then(asRead)
        UPDATED.id -> compareByDescending<CatalogueHit> { (it as? CatalogueHit.OfPlaylist)?.playlist?.updatedAt ?: 0L }.then(asRead)
        in NAME_ORDERS -> compareBy<CatalogueHit> { nameKey(it, sort.id, library).ifEmpty { "\uFFFF" } }.then(asRead)
        else -> asRead
    }
    return hits.sortedWith(if (sort.reversed) natural.reversed() else natural)
}

/** What a name order goes by: the title, or the release, artist or label it names. */
private fun nameKey(hit: CatalogueHit, order: String, library: CatalogueLibrary?): String {
    val name = when (order) {
        RELEASE.id -> (hit as? CatalogueHit.OfTrack)?.track?.album
        ARTIST.id -> when (hit) {
            is CatalogueHit.OfTrack -> hit.track.artist
            is CatalogueHit.OfRelease -> hit.album.artist
            else -> null
        }
        LABEL.id -> library?.labelOf?.get(hit.key)?.let { id -> library.labels.firstOrNull { it.id == id }?.name }
        else -> null
    } ?: if (order == NAME.id || order == RELEASE.id) searchEntry(hit).title else ""
    return titleKey(name)
}

internal fun forgetCataloguePages() {
    lastShown.clear()
    lastLibrary = null
    LibrarySearchState.library = null
    LibrarySearchState.entries.value = null
    LibrarySearchState.searching.value = false
    CatalogueResults.reset()
}

private const val ALL_SORT = "all.sort"

/** Each list as it last showed, for it to open on while it is read again. */
private val lastShown = java.util.concurrent.ConcurrentHashMap<HomeCategory, List<CatalogueHit>>()

@Volatile
private var lastLibrary: CatalogueLibrary? = null

/** The lists that mix kinds, where each row says what it is. */
private val MIXED = setOf(HomeCategory.FAVORITES, HomeCategory.RECENT, HomeCategory.PURCHASED)
