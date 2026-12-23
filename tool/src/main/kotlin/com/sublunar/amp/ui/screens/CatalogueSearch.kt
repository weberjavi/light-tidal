package com.sublunar.amp.ui.screens

import com.sublunar.amp.data.Album
import com.sublunar.amp.data.Playlist
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import com.sublunar.amp.App
import com.sublunar.amp.data.CatalogueFilter
import com.sublunar.amp.data.CatalogueArtist
import com.sublunar.amp.data.CatalogueHit
import com.sublunar.amp.data.CatalogueLabel
import com.sublunar.amp.data.CatalogueServer
import com.sublunar.amp.data.FavoriteRule
import com.sublunar.amp.data.Track
import com.sublunar.amp.log.Log
import com.sublunar.amp.log.logName
import com.sublunar.amp.ui.LightType
import com.sublunar.amp.ui.components.AppIcons
import com.sublunar.amp.ui.components.LabelSymbol
import com.sublunar.amp.ui.components.AppText
import com.sublunar.amp.ui.components.ArtistRow
import com.sublunar.amp.ui.components.ROW_TYPE
import com.sublunar.amp.ui.components.CenteredNote
import com.sublunar.amp.ui.components.EmptyState
import com.sublunar.amp.ui.components.LIST_EDGE_PX
import com.sublunar.amp.ui.components.ListScrollBar
import com.sublunar.amp.ui.components.TextRole
import com.sublunar.amp.ui.components.TrackRow
import com.sublunar.amp.ui.components.appClickable
import com.sublunar.amp.ui.components.listPadding
import com.sublunar.amp.ui.components.rememberListAnchor
import com.sublunar.amp.ui.px
import com.sublunar.amp.ui.pxSp
import com.thelightphone.sdk.SimpleLightScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The catalogue's answer to the search page's query, held here rather than in
 * the page: the SDK lets a page's composition go under the pages it opens, and
 * back from an album should find the results where they were.
 */
internal object CatalogueResults {

    data class State(
        val query: String = "",
        val filter: CatalogueFilter = CatalogueFilter.TOP,
        val hits: List<CatalogueHit> = emptyList(),
        /** Where the next page starts; null when there is none. */
        val next: Int? = null,
        val loading: Boolean = false,
        val failed: Boolean = false,
        /** Whether [hits] answer [query] and [filter], rather than the last ones while those load. */
        val current: Boolean = false,
    )

    val state = MutableStateFlow(State())
    val filter = MutableStateFlow(CatalogueFilter.TOP)
    private var job: Job? = null

    fun reset() {
        job?.cancel()
        filter.value = CatalogueFilter.TOP
        state.value = State()
        toppedFor = ""
    }

    /** Search for [query] under [filter], after [waitMs] of no further typing. */
    fun show(query: String, filter: CatalogueFilter, waitMs: Long) {
        val q = query.trim()
        val now = state.value
        if (now.query == q && now.filter == filter && !now.failed) return
        job?.cancel()
        // The results shown stay up, dimmed by nothing, until the new ones come.
        state.value = now.copy(query = q, filter = filter, loading = q.isNotEmpty(), failed = false, current = false, next = null)
        if (q.isEmpty()) return
        job = App.scope.launch {
            delay(waitMs)
            fetch(q, filter, 0)
        }
    }

    /** The next page, when the list nears its end. */
    fun more() {
        val now = state.value
        val next = now.next ?: return
        if (now.loading || now.failed || !now.current) return
        state.value = now.copy(loading = true)
        job = App.scope.launch { fetch(now.query, now.filter, next) }
    }

    private suspend fun fetch(query: String, filter: CatalogueFilter, offset: Int) {
        val server = App.serverClient.value as? CatalogueServer
        val page = try {
            server?.searchCatalogue(query, filter, offset)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("AmpSync", "catalogue search failed: ${e.logName()}")
            null
        }
        state.update { s ->
            when {
                s.query != query || s.filter != filter -> s
                page == null -> s.copy(loading = false, failed = true)
                offset == 0 -> s.copy(hits = page.hits, next = page.next, loading = false, current = true)
                else -> s.copy(hits = (s.hits + page.hits).distinctBy { it.key }, next = page.next, loading = false)
            }
        }
    }

    /** The query and filter the list was last put back to the top for: see CatalogueResultsView. */
    var toppedFor = ""
}

/** How long typing has to pause before the catalogue is asked: a request per keystroke would be wasted. */
private const val TYPING_PAUSE_MS = 250L

/** How near the end of the results the next page is asked for. */
private const val PAGE_AHEAD = 8

/**
 * The search page's results from a catalogue: the filter row, then what the
 * catalogue found for the query under it, paging on as the list is scrolled.
 */
@Composable
internal fun SimpleLightScreen<*>.CatalogueResultsView(query: String, typing: Boolean, lane: Dp) {
    val filter by CatalogueResults.filter.collectAsState()
    LaunchedEffect(query, filter, typing) {
        CatalogueResults.show(query, filter, if (typing) TYPING_PAUSE_MS else 0)
    }
    val state by CatalogueResults.state.collectAsState()
    val listState = rememberListAnchor("catalogue-search")
    // Each new answer from the top; the same one, come back to from a page it opened, keeps its place.
    LaunchedEffect(state.query, state.filter, state.current) {
        val answered = "${state.filter}:${state.query}"
        if (state.current && answered != CatalogueResults.toppedFor) {
            CatalogueResults.toppedFor = answered
            listState.scrollToItem(0)
        }
    }
    // Scrolling the results puts the keyboard away, so the whole list shows.
    LaunchedEffect(listState, typing) {
        if (!typing) return@LaunchedEffect
        listState.interactionSource.interactions.collect {
            if (it is DragInteraction.Start) LibraryNav.typing.value = false
        }
    }
    LaunchedEffect(listState) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .collect { last -> if (last >= CatalogueResults.state.value.hits.size - PAGE_AHEAD) CatalogueResults.more() }
    }

    Column(Modifier.fillMaxSize()) {
        // A tap on the filter already chosen asks again, after a failure.
        FilterRow(filter) {
            CatalogueResults.filter.value = it
            CatalogueResults.show(query, it, 0)
        }
        Box(Modifier.weight(1f)) {
            val hits = state.hits
            when {
                hits.isEmpty() && state.failed -> EmptyState("TIDAL didn't answer. Pick a filter to try again.")
                hits.isEmpty() && state.loading -> CenteredNote("Searching…")
                hits.isEmpty() && state.query.isNotEmpty() && state.current -> EmptyState("No results")
                else -> {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = listPadding(end = px(LIST_EDGE_PX)),
                    ) {
                        items(hits, key = { it.key }) { hit ->
                            // In the mixed top results, each row says what it is.
                            CatalogueHitRow(hit, kind = state.filter == CatalogueFilter.TOP, modifier = Modifier.padding(end = lane)) {
                                // A song found is a search finished, as in the library's search.
                                LibraryNav.closeSearch()
                                playFromRow(listOf(it), 0)
                            }
                        }
                    }
                    ListScrollBar(listState)
                }
            }
        }
    }
}

/**
 * One catalogue row, opening what it is: an artist's or a label's page, an
 * album, a playlist; a track plays through [onTrack]. With [kind], the second
 * line says what it is, for lists that mix them.
 */
@Composable
internal fun SimpleLightScreen<*>.CatalogueHitRow(
    hit: CatalogueHit,
    kind: Boolean,
    modifier: Modifier = Modifier,
    /** Where an artist opens, when not their catalogue page. */
    onArtist: ((CatalogueArtist) -> Unit)? = null,
    /** Where a label opens, when not its catalogue page. */
    onLabel: ((CatalogueLabel) -> Unit)? = null,
    /** Which songs have a heart on their row: liked ones, in the lists Qobuz's app marks them in. */
    heart: (Track) -> Boolean = { false },
    /** A song's tick while its list is selecting; null when it isn't. */
    selected: (Track) -> Boolean? = { null },
    /** A song held, where its list does more than the song's own sheet: Select. */
    onHoldTrack: ((Track) -> Unit)? = null,
    onTrack: (Track) -> Unit,
) {
    when (hit) {
        is CatalogueHit.OfArtist -> ArtistRow(
            name = hit.artist.name,
            imageId = hit.artist.imageId,
            // Among releases and songs, a name alone takes their two lines' room.
            oneLinePx = ROW_TYPE.rowPx.takeIf { kind },
            modifier = modifier,
            onClick = { onArtist?.invoke(hit.artist) ?: openCatalogueArtist(hit.artist.id, hit.artist.name) },
            onLongClick = { holdArtist(hit.artist) },
        )
        is CatalogueHit.OfLabel -> TrackRow(
            title = hit.label.name,
            subtitle = "Label",
            coverArtId = hit.label.imageId,
            fallback = LabelSymbol,
            modifier = modifier,
            onClick = { onLabel?.invoke(hit.label) ?: openCatalogueLabel(hit.label.id, hit.label.name) },
        )
        is CatalogueHit.OfRelease -> TrackRow(
            title = hit.album.title,
            subtitle = listOfNotNull(
                "Release".takeIf { kind },
                hit.album.artist.ifBlank { null },
                hit.album.year?.toString().takeIf { !kind },
            ).joinToString(" · "),
            coverArtId = hit.album.coverArtId,
            fallback = AppIcons.Album,
            modifier = modifier,
            onClick = { openAlbum(hit.album.id, Parent.artist(hit.album.artist)) },
            onLongClick = { holdRelease(hit.album) },
        )
        is CatalogueHit.OfTrack -> TrackRow(
            title = hit.track.title,
            subtitle = listOfNotNull("Track".takeIf { kind }, hit.track.artist).joinToString(" · "),
            coverArtId = hit.track.coverArtId,
            modifier = modifier,
            heart = heart(hit.track),
            selected = selected(hit.track),
            onClick = { onTrack(hit.track) },
            onLongClick = { onHoldTrack?.invoke(hit.track) ?: go { TrackActionsScreen(it, hit.track.id, known = hit.track) } },
        )
        is CatalogueHit.OfPlaylist -> TrackRow(
            title = hit.playlist.name,
            subtitle = listOfNotNull("Playlist".takeIf { kind }, hit.owner.ifBlank { null }).joinToString(" · "),
            coverArtId = hit.playlist.coverArtId,
            fallback = AppIcons.QueueMusic,
            modifier = modifier,
            onClick = { go { PlaylistDetailScreen(it, hit.playlist.id, hit.playlist.name) } },
            onLongClick = { holdPlaylist(hit.playlist) },
        )
    }
}

/** A release held: what can be done with it — play, queue, add, download. */
internal fun SimpleLightScreen<*>.holdRelease(album: Album) {
    go { AlbumActionsScreen(it, album.id, known = album) }
}

/** An artist held: Follow or Unfollow, as their page's +. */
internal fun SimpleLightScreen<*>.holdArtist(artist: CatalogueArtist) {
    go { CatalogueArtistAddScreen(it, artist.name, topTracks = emptyList()) }
}

/** A playlist held: its menu. */
internal fun SimpleLightScreen<*>.holdPlaylist(playlist: Playlist) {
    go { PlaylistActionsScreen(it, playlist.id, playlist.name) }
}

/**
 * Top Results, Artists, Releases, Tracks, Playlists: the chosen one white, the
 * rest grey, sliding sideways where the screen is too narrow for all five.
 */
@Composable
internal fun FilterRow(selected: CatalogueFilter, onPick: (CatalogueFilter) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = px(LIST_EDGE_PX)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CatalogueFilter.entries.forEachIndexed { at, filter ->
            // The first word on the rows' edge; the space between words is the next one's to tap.
            Box(
                Modifier
                    .appClickable { onPick(filter) }
                    .padding(start = px(if (at == 0) 0 else FILTER_GAP_PX), top = px(FILTER_PAD_PX), bottom = px(FILTER_PAD_PX)),
            ) {
                AppText(
                    filter.label,
                    pxSp(LightType.DETAIL_PX),
                    lineHeight = pxSp(LightType.DETAIL_LINE_PX),
                    role = TextRole.Detail,
                    dim = filter != selected,
                    maxLines = 1,
                )
            }
        }
    }
}

/** Above and below each filter's word, a finger's worth to tap. */
private const val FILTER_PAD_PX = 24

/** Between the filters' words. */
private const val FILTER_GAP_PX = 48
