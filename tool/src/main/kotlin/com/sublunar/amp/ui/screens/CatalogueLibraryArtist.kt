package com.sublunar.amp.ui.screens

import com.sublunar.amp.ui.components.GLYPH_PLAY_ROW_PX
import com.sublunar.amp.ui.components.BLEED_SPARE_PX
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.layout.layout
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import com.sublunar.amp.App
import com.sublunar.amp.data.Album
import com.sublunar.amp.data.Catalogue
import com.sublunar.amp.data.CatalogueLibrary
import com.sublunar.amp.data.CatalogueServer
import com.sublunar.amp.log.Log
import com.sublunar.amp.log.logName
import com.sublunar.amp.ui.LightType
import com.sublunar.amp.ui.components.AppHeader
import com.sublunar.amp.ui.components.AppText
import com.sublunar.amp.ui.components.CenteredNote
import com.sublunar.amp.ui.components.HEADER_BAR_PX
import com.sublunar.amp.ui.components.HeaderAction
import com.sublunar.amp.ui.components.HeaderOverPage
import com.sublunar.amp.ui.components.HowToRegSymbol
import com.sublunar.amp.ui.components.LIST_EDGE_PX
import com.sublunar.amp.ui.components.PersonAddSymbol
import com.sublunar.amp.ui.components.SCROLLBAR_LANE_PX
import com.sublunar.amp.ui.components.ScrollableList
import com.sublunar.amp.ui.components.TextRole
import com.sublunar.amp.ui.components.TrackRow
import com.sublunar.amp.ui.components.appClickable
import com.sublunar.amp.ui.components.headerTakesOverPx
import com.sublunar.amp.ui.components.rememberListAnchor
import com.sublunar.amp.ui.px
import com.sublunar.amp.ui.pxSp
import com.thelightphone.sdk.SealedLightActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * An artist in the library, as Qobuz's app opens one from it: their photo,
 * name and the way to their whole page; then the tracks of theirs added, and
 * the releases added, two across. Following them is the corner's: a person
 * ticked while followed, a person with a plus while not. A [label] the same,
 * with what was added on it.
 */
class CatalogueLibraryArtistScreen(
    sealed: SealedLightActivity,
    private val id: String,
    private val name: String,
    private val imageId: String?,
    private val label: Boolean = false,
) : AmpScreen<Unit>(sealed) {

    private val library = mutableStateOf<CatalogueLibrary?>(null)
    private val failed = mutableStateOf(false)

    @Composable
    override fun Content() {
        val changes by Catalogue.libraryChanges.collectAsState()
        LaunchedEffect(changes) {
            val catalogue = App.serverClient.value as? CatalogueServer ?: return@LaunchedEffect
            try {
                library.value = catalogue.catalogueLibrary()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("AmpSync", "library artist failed: ${e.logName()}")
                failed.value = true
            }
        }
        val shown = library.value
        fun CatalogueLibrary.ours(key: String) = if (label) labelOf[key] == id else id in artistsOf[key].orEmpty()
        val tracks = remember(shown) { shown?.tracks?.filter { shown.ours("tr-${it.id}") }.orEmpty() }
        val releases = remember(shown) { shown?.releases?.filter { shown.ours("al-${it.id}") }.orEmpty() }
        val key = if (label) "lb-$id" else "ar-$id"
        val followed = Catalogue.follows.collectAsState().value[key] ?: (shown?.following?.any { it.key == key } == true)
        val listState = rememberListAnchor("library-artist:$id")
        var nameBottomPx by remember(id) { mutableStateOf(Int.MAX_VALUE) }
        val photo = rememberCataloguePhoto(name, imageId)
        val bleeds = photo != null
        val takesOverPx = headerTakesOverPx(nameBottomPx, bleeds)
        val nameScrolledAway by remember(takesOverPx) {
            derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset >= takesOverPx }
        }
        val coversHidden by App.hideListArtwork.collectAsState()

        LibrarySubPage {
            HeaderOverPage(
                bleeds = bleeds,
                solid = nameScrolledAway,
                header = {
                    AppHeader(
                        onBack = { goBack() },
                        title = name,
                        titleShown = nameScrolledAway,
                        rightAction = shown?.let {
                            HeaderAction(if (followed) HowToRegSymbol else PersonAddSymbol) { follow(!followed) }
                        },
                    )
                },
            ) {
                ScrollableList(state = listState, fadingBar = true, barTopPx = if (bleeds) HEADER_BAR_PX else 0) {
                    item(key = "name") {
                        Column {
                            ArtistNameCard(name, photo, inList = true) { nameBottomPx = it }
                            KindLine(if (label) "Label" else "Artist")
                            // Where the whole page's row of buttons is, as tall, so the lists start level with its.
                            val rowPx = GLYPH_PLAY_ROW_PX + if (bleeds) BLEED_SPARE_PX else 0
                            if (label) {
                                ArtistPageLink("Go to label page", heightPx = rowPx) { openCatalogueLabel(id, name) }
                            } else {
                                ArtistPageLink(heightPx = rowPx) { openCatalogueArtist(id, name) }
                            }
                            Spacer(Modifier.height(px(PLAY_ROW_GAP_PX)))
                        }
                    }
                    when {
                        shown == null && failed.value -> item(key = "note") { CenteredNote("TIDAL didn't answer") }
                        shown == null -> item(key = "note") { CenteredNote("Loading…") }
                    }
                    if (tracks.isNotEmpty()) item(key = "tracks") { ShelfHeading("Added Tracks", first = true, onSeeAll = null) }
                    items(tracks, key = { "tr-${it.id}" }) { track ->
                        TrackRow(
                            title = track.title,
                            subtitle = track.album,
                            coverArtId = track.coverArtId,
                            onClick = { playFromRow(tracks, tracks.indexOf(track)) },
                            onLongClick = { go { TrackActionsScreen(it, track.id, known = track) } },
                        )
                    }
                    if (releases.isNotEmpty()) {
                        item(key = "releases") { ShelfHeading("Added Releases", first = tracks.isEmpty(), onSeeAll = null) }
                        catalogueGrid(releases, key = { it.id }) { album: Album, cell ->
                            ShelfTile(album.coverArtId, album.title, album.year?.toString().orEmpty(), cell, coversHidden, onLongClick = { holdRelease(album) }) {
                                openAlbum(album.id, Parent.Here)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun follow(follow: Boolean) {
        val key = if (label) "lb-$id" else "ar-$id"
        Catalogue.followedHere(key, follow)
        App.scope.launch {
            if (label) {
                val catalogue = App.serverClient.value as? CatalogueServer ?: return@launch Catalogue.followedHere(key, !follow)
                try {
                    catalogue.followLabel(id, follow)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("AmpSync", "label follow failed: ${e.logName()}")
                    Catalogue.followedHere(key, !follow)
                    App.tell("TIDAL didn't answer")
                }
            } else {
                App.library.setArtistLiked(name, follow)
            }
        }
    }
}

/** A line centred on the screen under an artist's name: a list keeps the scroll bar's lane on the right. */
@Composable
internal fun CenteredLine(text: String, dim: Boolean, size: Int, line: Int, role: TextRole, modifier: Modifier = Modifier) {
    AppText(
        text,
        pxSp(size),
        lineHeight = pxSp(line),
        role = role,
        dim = dim,
        align = TextAlign.Center,
        maxLines = 1,
        modifier = modifier.fillMaxWidth().padding(start = px(SCROLLBAR_LANE_PX - LIST_EDGE_PX)),
    )
}

/** "Artist" or "Label", close under the name; what comes after keeps its distance. */
@Composable
internal fun KindLine(text: String) {
    CenteredLine(
        text,
        dim = true,
        size = LightType.DETAIL_PX,
        line = LightType.DETAIL_LINE_PX,
        role = TextRole.Detail,
        modifier = Modifier.pulledUp(px(KIND_LINE_PULL_PX)),
    )
    Spacer(Modifier.height(px(KIND_LINE_PULL_PX)))
}

/** Drawn [by] higher and laid out that much shorter. */
internal fun Modifier.pulledUp(by: Dp) = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val pull = by.roundToPx().coerceAtMost(placeable.height)
    layout(placeable.width, placeable.height - pull) { placeable.place(0, -pull) }
}

/** How much nearer the name "Artist" or "Label" sits than a line would. */
internal const val KIND_LINE_PULL_PX = 22

/** "Go to artist page", as Qobuz's app words it: centred, a link and not a heading. */
@Composable
internal fun ArtistPageLink(text: String = "Go to artist page", heightPx: Int = PAGE_LINK_PX, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(px(heightPx))
            .appClickable(onClick = onClick)
            .padding(start = px(SCROLLBAR_LANE_PX - LIST_EDGE_PX)),
        contentAlignment = Alignment.Center,
    ) {
        AppText(text, pxSp(LightType.FINE_PX), lineHeight = pxSp(LightType.FINE_LINE_PX), role = TextRole.Fine)
    }
}

/** The link's line: a row's height, to tap. */
private const val PAGE_LINK_PX = 110
