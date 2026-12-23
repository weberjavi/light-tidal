package com.sublunar.amp.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import com.sublunar.amp.App
import com.sublunar.amp.data.CatalogueFilter
import com.sublunar.amp.data.CatalogueHit
import com.sublunar.amp.data.CatalogueLibrary
import com.sublunar.amp.data.CatalogueServer
import com.sublunar.amp.data.Playlist
import com.sublunar.amp.data.Track
import com.sublunar.amp.log.Log
import com.sublunar.amp.log.logName
import com.sublunar.amp.ui.components.CenteredNote
import com.sublunar.amp.ui.components.EmptyState
import com.sublunar.amp.ui.components.LIST_EDGE_PX
import com.sublunar.amp.ui.components.listPadding
import com.sublunar.amp.ui.px
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightIcons
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * The search page's two searches, switched in its bar: Qobuz's, first, or the
 * library's. The library's reads the whole library, by title, or a song's or
 * release's by its artist, under the same filter as Qobuz's.
 */
internal object LibrarySearchState {
    /** Whether the search is the library's: set by the bar's switch, cleared by a new search. */
    val searching = MutableStateFlow(false)

    /** The whole library, as rows to search; null until read. */
    val entries = MutableStateFlow<List<LibrarySearchEntry>?>(null)

    /** The last read, so a search opens at once on it. */
    @Volatile var library: CatalogueLibrary? = null
}

/** One thing in the library, with the words its search reads. */
internal class LibrarySearchEntry(val hit: CatalogueHit, val title: String, val subtitle: String)

/** A row for the library's search, or a tile's name: what it is called, and by whom. */
internal fun searchEntry(hit: CatalogueHit): LibrarySearchEntry = when (hit) {
    is CatalogueHit.OfTrack -> LibrarySearchEntry(hit, hit.track.title, hit.track.artist)
    is CatalogueHit.OfRelease -> LibrarySearchEntry(hit, hit.album.title, hit.album.artist)
    is CatalogueHit.OfPlaylist -> LibrarySearchEntry(hit, hit.playlist.name, "Playlist")
    is CatalogueHit.OfArtist -> LibrarySearchEntry(hit, hit.artist.name, "Artist")
    is CatalogueHit.OfLabel -> LibrarySearchEntry(hit, hit.label.name, "Label")
}

internal fun artOf(hit: CatalogueHit): String? = when (hit) {
    is CatalogueHit.OfRelease -> hit.album.coverArtId
    is CatalogueHit.OfTrack -> hit.track.coverArtId
    is CatalogueHit.OfPlaylist -> hit.playlist.coverArtId
    is CatalogueHit.OfArtist -> hit.artist.imageId
    is CatalogueHit.OfLabel -> hit.label.imageId
}

/** A tile's tap: what a list row would do. */
internal fun SimpleLightScreen<*>.openHit(hit: CatalogueHit, tracks: List<Track>) {
    when (hit) {
        is CatalogueHit.OfRelease -> openAlbum(hit.album.id, Parent.Here)
        is CatalogueHit.OfTrack -> playFromRow(tracks, tracks.indexOf(hit.track))
        is CatalogueHit.OfPlaylist -> go { PlaylistDetailScreen(it, hit.playlist.id, hit.playlist.name) }
        is CatalogueHit.OfArtist -> go { CatalogueLibraryArtistScreen(it, hit.artist.id, hit.artist.name, hit.artist.imageId) }
        is CatalogueHit.OfLabel -> go { CatalogueLibraryArtistScreen(it, hit.label.id, hit.label.name, hit.label.imageId, label = true) }
    }
}

/** The library's search, switched to: from the last read at once, then as read again. */
internal fun prepareLibrarySearch() {
    LibrarySearchState.searching.value = true
    LibrarySearchState.library?.let { LibrarySearchState.entries.value = libraryEntries(it) }
    App.scope.launch {
        val catalogue = App.serverClient.value as? CatalogueServer ?: return@launch
        try {
            val library = catalogue.catalogueLibrary()
            LibrarySearchState.library = library
            LibrarySearchState.entries.value = libraryEntries(library)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("AmpSync", "library search failed: ${e.logName()}")
        }
    }
}

/** The library's playlists, releases, songs, artists and labels, each once. */
private fun libraryEntries(library: CatalogueLibrary, playlists: List<Playlist> = App.playlists.allPlaylists.value): List<LibrarySearchEntry> =
    buildList {
        playlists.forEach { add(searchEntry(CatalogueHit.OfPlaylist(it, owner = ""))) }
        library.releases.forEach { add(searchEntry(CatalogueHit.OfRelease(it))) }
        library.tracks.forEach { add(searchEntry(CatalogueHit.OfTrack(it))) }
        library.artists.forEach { add(searchEntry(CatalogueHit.OfArtist(it))) }
        library.labels.forEach { add(searchEntry(CatalogueHit.OfLabel(it))) }
    }.distinctBy { it.hit.key }

/**
 * The library's search results, under Qobuz's own filter row: the filter
 * chosen is kept across the switch, so switching changes only the results.
 * Nothing, filters included, until something is typed, as Qobuz's.
 */
@Composable
internal fun SimpleLightScreen<*>.LibrarySearchResults(query: String, lane: Dp) {
    val entries by LibrarySearchState.entries.collectAsState()
    val filter by CatalogueResults.filter.collectAsState()
    val wanted = query.trim().lowercase()
    if (wanted.isEmpty()) return
    val found = remember(wanted, entries, filter) {
        entries.orEmpty().filter { entry ->
            val byWho = entry.hit is CatalogueHit.OfTrack || entry.hit is CatalogueHit.OfRelease
            entry.hit.fits(filter) && (wanted in entry.title.lowercase() || (byWho && wanted in entry.subtitle.lowercase()))
        }
    }
    val tracks = found.mapNotNull { (it.hit as? CatalogueHit.OfTrack)?.track }
    Column(Modifier.fillMaxSize()) {
        FilterRow(filter) { CatalogueResults.filter.value = it }
        Box(Modifier.weight(1f)) {
            when {
                entries == null -> CenteredNote("Loading…")
                found.isEmpty() -> EmptyState("No results")
                else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding(end = px(LIST_EDGE_PX))) {
                    items(found, key = { it.hit.key }) { entry ->
                        CatalogueHitRow(
                            entry.hit,
                            kind = true,
                            modifier = Modifier.padding(end = lane),
                            onArtist = { artist -> go { CatalogueLibraryArtistScreen(it, artist.id, artist.name, artist.imageId) } },
                            onLabel = { label -> go { CatalogueLibraryArtistScreen(it, label.id, label.name, label.imageId, label = true) } },
                        ) { track ->
                            // A song found is a search finished, as in Qobuz's search.
                            LibraryNav.closeSearch()
                            playFromRow(tracks, tracks.indexOf(track))
                        }
                    }
                }
            }
        }
    }
}

/** Whether a hit is of [filter]'s kind: Top Results, all of them. */
private fun CatalogueHit.fits(filter: CatalogueFilter): Boolean = when (filter) {
    CatalogueFilter.TOP -> true
    CatalogueFilter.ARTISTS -> this is CatalogueHit.OfArtist
    CatalogueFilter.RELEASES -> this is CatalogueHit.OfRelease
    CatalogueFilter.TRACKS -> this is CatalogueHit.OfTrack
    CatalogueFilter.PLAYLISTS -> this is CatalogueHit.OfPlaylist
}

/**
 * The search's bar, the keyboard's own in SEARCH's place: its button says
 * which search this is, and the switch at the right changes it.
 */
@Composable
internal fun searchSwitchButtons(onSearch: () -> Unit): List<LightBarButton?> {
    val library by LibrarySearchState.searching.collectAsState()
    val flip = { if (library) LibrarySearchState.searching.value = false else prepareLibrarySearch() }
    return listOf(
        null,
        LightBarButton.Text(if (library) "SEARCH LIBRARY" else "SEARCH TIDAL", onClick = onSearch),
        LightBarButton.LightIcon(
            if (library) LightIcons.TOGGLE_STATE_ON else LightIcons.TOGGLE_STATE_OFF,
            onClick = flip,
            contentDescription = if (library) "Search TIDAL instead" else "Search the library instead",
            sizeUnits = SWITCH_UNITS,
        ),
    )
}

/** The switch, as Settings draws it. */
private const val SWITCH_UNITS = 2.2f
