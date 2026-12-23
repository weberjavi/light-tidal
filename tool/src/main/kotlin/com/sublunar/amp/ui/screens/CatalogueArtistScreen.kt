package com.sublunar.amp.ui.screens

import com.sublunar.amp.ui.components.rowClickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import com.sublunar.amp.App
import com.sublunar.amp.art.ArtworkNeed
import com.sublunar.amp.data.Album
import com.sublunar.amp.data.CatalogueHit
import com.sublunar.amp.data.CatalogueProfile
import com.sublunar.amp.data.CatalogueSection
import com.sublunar.amp.data.CatalogueServer
import com.sublunar.amp.data.Playlist
import com.sublunar.amp.data.Track
import com.sublunar.amp.log.Log
import com.sublunar.amp.log.logName
import com.sublunar.amp.ui.LightType
import com.sublunar.amp.ui.components.ActionList
import com.sublunar.amp.ui.components.AppHeader
import com.sublunar.amp.ui.components.AppIcons
import com.sublunar.amp.ui.components.AppText
import com.sublunar.amp.ui.components.ArtworkTile
import com.sublunar.amp.ui.components.BLEED_SPARE_PX
import com.sublunar.amp.ui.components.CenteredNote
import com.sublunar.amp.ui.components.EmptyState
import com.sublunar.amp.ui.components.HeaderAction
import com.sublunar.amp.ui.components.GLYPH_PLAY_ROW_PX
import com.sublunar.amp.ui.components.GlyphPlayRow
import com.sublunar.amp.ui.components.HEADER_BAR_PX
import com.sublunar.amp.ui.components.HeaderOverPage
import com.sublunar.amp.ui.components.ListScreen
import com.sublunar.amp.ui.components.LocalHeadedLists
import com.sublunar.amp.ui.components.ROW_SUB_LINE_PX
import com.sublunar.amp.ui.components.ROW_SUB_PX
import com.sublunar.amp.ui.components.ROW_TITLE_LINE_PX
import com.sublunar.amp.ui.components.ROW_TITLE_PX
import com.sublunar.amp.ui.components.SCROLLBAR_LANE_PX
import com.sublunar.amp.ui.components.ScrollableList
import com.sublunar.amp.ui.components.TabGlyphs
import com.sublunar.amp.ui.components.TextRole
import com.sublunar.amp.ui.components.TextRow
import com.sublunar.amp.ui.components.TrackRow
import com.sublunar.amp.ui.components.appClickable
import com.sublunar.amp.ui.components.appTextStyle
import com.sublunar.amp.ui.components.headerTakesOverPx
import com.sublunar.amp.ui.components.rememberArtwork
import com.sublunar.amp.ui.components.rememberArtworkLoad
import com.sublunar.amp.ui.components.rememberListAnchor
import com.sublunar.amp.ui.components.rowLeadPx
import com.sublunar.amp.ui.px
import com.sublunar.amp.ui.pxSp
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.LightThemeTokens
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.ceil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** An artist's page from the catalogue, by id. */
fun SimpleLightScreen<*>.openCatalogueArtist(id: String, name: String) =
    go { CatalogueArtistScreen(it, id, name) }

/**
 * An artist as the catalogue has them, as Qobuz's phone app lays them out:
 * their photo and name, the ways to follow and play them, their top tracks,
 * their latest release, then a row for each kind of release, sliding
 * sideways, each opening whole under See All, and the artists like them.
 * The library's artist page has only what of theirs was added.
 */
class CatalogueArtistScreen(
    sealed: SealedLightActivity,
    private val id: String,
    private val name: String,
) : AmpScreen<Unit>(sealed), LinkedPage {

    override val place: String get() = cataloguePlace("artist:$id")

    // On the screen, which outlives its composition under the pages it opens.
    private val page = mutableStateOf<CatalogueProfile?>(null)
    private val failed = mutableStateOf(false)
    private val radio = RadioStarter()

    override fun onScreenDestroy() {
        radio.gone = true
    }

    @Composable
    override fun Content() {
        LaunchedEffect(id) {
            if (page.value != null) return@LaunchedEffect
            val catalogue = App.serverClient.value as? CatalogueServer
            try {
                page.value = catalogue?.catalogueArtist(id)
                failed.value = page.value == null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("AmpSync", "catalogue artist page failed: ${e.logName()}")
                failed.value = true
            }
        }
        val shown = page.value
        val title = shown?.name?.ifBlank { null } ?: name
        val listState = rememberListAnchor(place)
        var nameBottomPx by remember(id) { mutableStateOf(Int.MAX_VALUE) }
        val photo = rememberCataloguePhoto(title, shown?.imageId)
        val bleeds = photo != null
        val takesOverPx = headerTakesOverPx(nameBottomPx, bleeds)
        val nameScrolledAway by remember(takesOverPx) {
            derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset >= takesOverPx }
        }
        val followed = title in App.library.likedArtistNames.collectAsState().value
        val songLiked = rememberSongLiked()
        val coversHidden by App.hideListArtwork.collectAsState()
        val photosHidden by App.hideArtistImages.collectAsState()

        LibrarySubPage {
            HeaderOverPage(
                bleeds = bleeds,
                solid = nameScrolledAway,
                header = { AppHeader(onBack = { goBack() }, title = title, titleShown = shown == null || nameScrolledAway) },
            ) {
                when {
                    shown == null && failed.value -> EmptyState("TIDAL didn't answer")
                    shown == null -> CenteredNote("Loading…")
                    // Most Popular, the latest release and each row a list under its own heading.
                    else -> CompositionLocalProvider(LocalHeadedLists provides true) {
                      ScrollableList(state = listState, fadingBar = true, barTopPx = if (bleeds) HEADER_BAR_PX else 0) {
                        item(key = "name") {
                            Column {
                                ArtistNameCard(title, photo, inList = true) { nameBottomPx = it }
                                KindLine("Artist")
                            }
                        }
                        item(key = "play") {
                            Column {
                                GlyphPlayRow(
                                    liked = followed,
                                    onAdd = { go { CatalogueArtistAddScreen(it, title, shown.topTracks) } },
                                    onPlay = { play(shown.topTracks, title) },
                                    onRadio = { radio.start(this@CatalogueArtistScreen, title, shown.topTracks) },
                                    heightPx = GLYPH_PLAY_ROW_PX + if (bleeds) BLEED_SPARE_PX else 0,
                                )
                                Spacer(Modifier.height(px(PLAY_ROW_GAP_PX)))
                            }
                        }
                        if (shown.topTracks.isNotEmpty()) {
                            item(key = "top") {
                                ShelfHeading("Most Popular", first = true) {
                                    go { CatalogueTracksScreen(it, "Most Popular", shown.topTracks) }
                                }
                            }
                            itemsIndexed(shown.topTracks.take(TOP_SHOWN), key = { _, track -> "top-${track.id}" }) { index, track ->
                                TrackRow(
                                    title = track.title,
                                    subtitle = track.album,
                                    coverArtId = track.coverArtId,
                                    heart = songLiked(track),
                                    onClick = { playFromRow(shown.topTracks, index) },
                                    onLongClick = { go { TrackActionsScreen(it, track.id, known = track) } },
                                )
                            }
                        }
                        shown.latest?.let { latest ->
                            item(key = "latest") {
                                Column {
                                    ShelfHeading("Latest Release", first = shown.topTracks.isEmpty(), onSeeAll = null)
                                    LatestRelease(latest, shown.latestDate, coversHidden, onLongClick = { holdRelease(latest) }) {
                                        openAlbum(latest.id, Parent.Here)
                                    }
                                }
                            }
                        }
                        val shelves = listOfNotNull(shown.awarded) + shown.sections
                        shelves.forEach { section ->
                            item(key = "shelf-${section.key ?: section.title}") {
                                Column {
                                    ShelfHeading(section.title) { openSection(section) }
                                    // Critics' picks larger, one and a half across, as Qobuz's app shows them.
                                    val across = if (section === shown.awarded) AWARDED_ACROSS else SHELF_ACROSS
                                    Shelf(section.albums, key = { it.id }, across = across, artless = coversHidden) { album, cell ->
                                        ShelfTile(album.coverArtId, album.title, album.year?.toString().orEmpty(), cell, coversHidden, onLongClick = { holdRelease(album) }) {
                                            openAlbum(album.id, Parent.Here)
                                        }
                                    }
                                }
                            }
                        }
                        if (shown.playlists.isNotEmpty()) {
                            item(key = "playlists") {
                                Column {
                                    ShelfHeading("Playlists") { go { CataloguePlaylistsScreen(it, title, shown.playlists) } }
                                    Shelf(shown.playlists, key = { it.id }, artless = coversHidden) { playlist, cell ->
                                        ShelfTile(playlist.coverArtId, playlist.name, "", cell, coversHidden, onLongClick = { holdPlaylist(playlist) }) {
                                            go { PlaylistDetailScreen(it, playlist.id, playlist.name) }
                                        }
                                    }
                                }
                            }
                        }
                        if (shown.similar.isNotEmpty()) {
                            item(key = "similar") {
                                Column {
                                    ShelfHeading("Similar Artists") { go { CatalogueSimilarScreen(it, id, title) } }
                                    Shelf(shown.similar, key = { it.id }, artless = photosHidden) { artist, cell ->
                                        ShelfTile(artist.imageId, artist.name, "", cell, photosHidden, round = true, onLongClick = { holdArtist(artist) }) {
                                            openCatalogueArtist(artist.id, artist.name)
                                        }
                                    }
                                }
                            }
                        }
                        item(key = "end") { Spacer(Modifier.height(px(SHELF_GAP_ABOVE_PX))) }
                      }
                    }
                }
            }
        }
    }

    private fun openSection(section: CatalogueSection) {
        val key = section.key ?: return
        go { CatalogueReleasesScreen(it, id, title = section.title, key = key) }
    }

    private fun play(tracks: List<Track>, title: String) {
        if (tracks.isEmpty()) return App.tell("Nothing to play")
        App.playback.playQueue(tracks, 0, name = title)
        go { NowPlayingScreen(it) }
    }
}

/** Their photo from the catalogue, or null for none: artwork off, no picture, or one that won't load. */
@Composable
internal fun SimpleLightScreen<*>.rememberCataloguePhoto(name: String, imageId: String?): ArtistPhoto? {
    val hidden by App.hideArtistPhoto.collectAsState()
    val sizePx = with(LocalDensity.current) { px(ARTIST_PHOTO_PX).roundToPx() }
    val photo = rememberArtworkLoad(imageId.takeIf { !hidden }, sizePx, ArtworkNeed.FOCUSED)
    if (hidden || imageId == null || (photo.image == null && photo.settled)) return null
    return ArtistPhoto(photo.image) { go { ArtistPhotoScreen(it, name, imageId) } }
}

/**
 * A section's name, a size up from the library's headings, with See All at the
 * right, a list's second line in size, where the row has more to show: the
 * whole line opens it.
 */
@Composable
internal fun ShelfHeading(text: String, first: Boolean = false, onSeeAll: (() -> Unit)?) {
    Column {
        if (!first) Spacer(Modifier.height(px(SHELF_GAP_ABOVE_PX)))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (onSeeAll != null) Modifier.appClickable(onClick = onSeeAll) else Modifier)
                .padding(bottom = px(SHELF_HEADING_GAP_PX)),
        ) {
            AppText(
                text,
                pxSp(LightType.FINE_PX),
                lineHeight = pxSp(LightType.FINE_LINE_PX),
                role = TextRole.Fine,
                maxLines = 1,
                modifier = Modifier.weight(1f).alignByBaseline(),
            )
            if (onSeeAll != null) {
                AppText(
                    "See All",
                    pxSp(ROW_SUB_PX),
                    lineHeight = pxSp(ROW_SUB_LINE_PX),
                    role = TextRole.Detail,
                    dim = true,
                    modifier = Modifier.alignByBaseline(),
                )
            }
        }
    }
}

/**
 * Items side by side, [across] of them filling the screen's width, out under
 * the scroll bar's lane to its edge, the rest a slide away. [artless], each
 * is set off by hairlines either side, with no covers to do it.
 */
@Composable
internal fun <T> Shelf(
    items: List<T>,
    key: (T) -> Any,
    across: Float = SHELF_ACROSS,
    artless: Boolean,
    tile: @Composable (T, Dp) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth().underScrollLane(px(SCROLLBAR_LANE_PX))) {
        val gap = px(SHELF_GAP_PX)
        val cell = shelfCell(maxWidth, across, gap)
        val hairline = with(LocalDensity.current) { 1.toDp() }
        val half = (gap - hairline) / 2
        val line = @Composable { Box(Modifier.width(hairline).height(cell).background(LightThemeTokens.colors.contentSecondary)) }
        LazyRow {
            itemsIndexed(items, key = { _, item -> key(item) }) { index, item ->
                Row {
                    if (artless) {
                        // A hairline before the first, between each two, and after the last.
                        if (index == 0) {
                            line()
                            Spacer(Modifier.width(half))
                        }
                        Column(Modifier.width(cell)) { tile(item, cell) }
                        Spacer(Modifier.width(half))
                        line()
                        if (index < items.lastIndex) Spacer(Modifier.width(half))
                    } else {
                        if (index > 0) Spacer(Modifier.width(gap))
                        Column(Modifier.width(cell)) { tile(item, cell) }
                    }
                }
            }
        }
    }
}

/** A cell's width where [across] of them, and the [gap]s between them, fill [width]. */
internal fun shelfCell(width: Dp, across: Float, gap: Dp): Dp = (width - gap * (ceil(across) - 1)) / across

/** As wide as the list and the scroll bar's [lane] beside it: what the overlay bar is drawn over while it shows. */
internal fun Modifier.underScrollLane(lane: Dp) = layout { measurable, constraints ->
    val wide = constraints.maxWidth + lane.roundToPx()
    val placeable = measurable.measure(constraints.copy(minWidth = wide, maxWidth = wide))
    layout(constraints.maxWidth, placeable.height) { placeable.placeRelative(0, 0) }
}

/**
 * A cover filling its [cell], square, or round for an artist, its name under it
 * and a second line under that, in a list row's two sizes. With covers off
 * ([artless]), the two lines in the cover's place instead, the name wrapping.
 */
@Composable
internal fun ShelfTile(
    coverArtId: String?,
    title: String,
    subtitle: String,
    cell: Dp,
    artless: Boolean,
    round: Boolean = false,
    /** A hold: what can be done with it, as its row's. */
    onLongClick: (() -> Unit)? = null,
    /** The lines centred under the picture, as an artist's or a label's. */
    centered: Boolean = false,
    onClick: () -> Unit,
) {
    val align = if (centered) TextAlign.Center else TextAlign.Start
    val width = if (centered) Modifier.fillMaxWidth() else Modifier
    Column(Modifier.fillMaxWidth().rowClickable(onClick = onClick, onLongClick = onLongClick)) {
        if (artless) {
            ArtlessCover(title, subtitle, cell)
            return@Column
        }
        Cover(coverArtId, cell, round)
        Spacer(Modifier.height(px(SHELF_TEXT_GAP_PX)))
        AppText(
            title,
            pxSp(ROW_TITLE_PX),
            lineHeight = pxSp(ROW_TITLE_LINE_PX),
            role = TextRole.Fine,
            maxLines = 1,
            align = align,
            modifier = width,
        )
        if (subtitle.isNotEmpty()) {
            AppText(
                subtitle,
                pxSp(ROW_SUB_PX),
                lineHeight = pxSp(ROW_SUB_LINE_PX),
                role = TextRole.Detail,
                dim = true,
                maxLines = 1,
                align = align,
                modifier = width,
            )
        }
    }
}

/**
 * A release's name and second line where its cover would be, centred in a
 * box the cover's size, down and across: the name wraps, a word too long for the width broken
 * with a hyphen, and as many lines as the box holds.
 */
@Composable
internal fun ArtlessCover(title: String, subtitle: String, cell: Dp) {
    val titleStyle = appTextStyle(pxSp(ROW_TITLE_PX), pxSp(ROW_TITLE_LINE_PX), TextRole.Fine)
    val subStyle = appTextStyle(pxSp(ROW_SUB_PX), pxSp(ROW_SUB_LINE_PX), TextRole.Detail)
    val density = LocalDensity.current
    val widthPx = with(density) { cell.roundToPx() }
    val lines = with(density) {
        val room = cell.toPx() - if (subtitle.isEmpty()) 0f else subStyle.lineHeight.toPx()
        (room / titleStyle.lineHeight.toPx()).toInt().coerceAtLeast(1)
    }
    Column(
        Modifier.size(cell),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        AppText(
            rememberHyphenated(title, titleStyle, widthPx),
            pxSp(ROW_TITLE_PX),
            lineHeight = pxSp(ROW_TITLE_LINE_PX),
            role = TextRole.Fine,
            maxLines = lines,
            align = TextAlign.Center,
        )
        if (subtitle.isNotEmpty()) {
            AppText(
                subtitle,
                pxSp(ROW_SUB_PX),
                lineHeight = pxSp(ROW_SUB_LINE_PX),
                role = TextRole.Detail,
                dim = true,
                maxLines = 1,
                align = TextAlign.Center,
            )
        }
    }
}

/**
 * [text] with each word too wide for [widthPx] broken over lines, a hyphen at
 * each break, so it wraps there rather than at whatever letter the line ends on.
 */
@Composable
internal fun rememberHyphenated(text: String, style: TextStyle, widthPx: Int): String {
    val measurer = rememberTextMeasurer()
    return remember(text, style, widthPx) {
        fun fits(part: String) = measurer.measure(part, style, softWrap = false, maxLines = 1).size.width <= widthPx
        text.split(' ').joinToString(" ") { word ->
            if (fits(word)) return@joinToString word
            val parts = mutableListOf<String>()
            var rest = word
            while (!fits(rest)) {
                // The longest start that fits with its hyphen; one letter at least, so it ends.
                var take = rest.length - 1
                while (take > 1 && !fits(rest.take(take) + "-")) take--
                parts += rest.take(take) + "-"
                rest = rest.drop(take)
            }
            parts += rest
            parts.joinToString("\n")
        }
    }
}

@Composable
internal fun Cover(coverArtId: String?, size: Dp, round: Boolean = false) {
    val image = rememberArtwork(coverArtId, with(LocalDensity.current) { size.roundToPx() })
    ArtworkTile(
        image,
        size = size,
        corner = if (round) size / 2 else px(SHELF_CORNER_PX),
        fallback = if (round) TabGlyphs.Microphone else AppIcons.Album,
    )
}

/**
 * The newest release: its cover as wide as a row's, and beside it its name, who
 * it's by and the day it came out, in a list row's sizes. [artless], the lines alone.
 */
@Composable
private fun LatestRelease(album: Album, date: String?, artless: Boolean, onLongClick: () -> Unit, onClick: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val cell = shelfCell(maxWidth + px(SCROLLBAR_LANE_PX), SHELF_ACROSS, px(SHELF_GAP_PX))
        Row(Modifier.fillMaxWidth().rowClickable(onClick, onLongClick)) {
            if (!artless) {
                Cover(album.coverArtId, cell)
                Spacer(Modifier.width(px(LATEST_TEXT_GAP_PX)))
            } else {
                Spacer(Modifier.width(px(rowLeadPx(pictured = false))))
            }
            Column(Modifier.weight(1f)) {
                AppText(
                    album.title,
                    pxSp(ROW_TITLE_PX),
                    lineHeight = pxSp(ROW_TITLE_LINE_PX),
                    role = TextRole.Fine,
                    maxLines = 3,
                )
                if (album.artist.isNotBlank()) {
                    AppText(
                        album.artist,
                        pxSp(ROW_SUB_PX),
                        lineHeight = pxSp(ROW_SUB_LINE_PX),
                        role = TextRole.Detail,
                        dim = true,
                        maxLines = 2,
                    )
                }
                releaseDay(date)?.let { day ->
                    AppText(day, pxSp(ROW_SUB_PX), lineHeight = pxSp(ROW_SUB_LINE_PX), role = TextRole.Detail, dim = true)
                }
            }
        }
    }
}

/** "2026-12-10" as "December 10, 2026"; a year alone as itself. */
internal fun releaseDay(date: String?): String? {
    if (date.isNullOrBlank()) return null
    return runCatching { LocalDate.parse(date.take(10)).format(DateTimeFormatter.ofPattern("MMMM d, yyyy")) }
        .getOrNull() ?: date.take(4).takeIf { it.length == 4 && it.all(Char::isDigit) }
}

/** The "+" of an artist's catalogue page: following them, and their top tracks to a playlist. */
class CatalogueArtistAddScreen(
    sealed: SealedLightActivity,
    private val name: String,
    private val topTracks: List<Track>,
) : AmpScreen<Unit>(sealed) {

    @Composable
    override fun Content() {
        val followed = name in App.library.likedArtistNames.collectAsState().value
        ListScreen(onBack = { goBack() }, title = name, headingRows = true) {
            ActionList {
                FollowArtistRow(name, followed) { goBack() }
                if (topTracks.isNotEmpty()) {
                    QueueRows(topTracks)
                    AddToPlaylistRow(topTracks.map { it.id }) { goBack() }
                }
            }
        }
    }
}

/** Follow or Unfollow, where a catalogue keeps who is followed; Like or Unlike elsewhere. */
@Composable
internal fun FollowArtistRow(name: String, followed: Boolean, done: () -> Unit) {
    val catalogue = App.source.collectAsState().value.supportsCatalogue
    val title = when {
        catalogue && followed -> "Unfollow Artist"
        catalogue -> "Follow Artist"
        followed -> "Unlike Artist"
        else -> "Like Artist"
    }
    TextRow(title = title) {
        App.scope.launch { App.library.setArtistLiked(name, !followed) }
        done()
    }
}

/**
 * Starts a radio from an artist's or a record's songs — see
 * LibraryRepository.radioOf — and opens the player on it, one asking at a time.
 * A page left while it asks drops the answer: going on would act on another.
 */
internal class RadioStarter {
    @Volatile var gone = false

    @Volatile private var asking = false

    fun start(screen: SimpleLightScreen<*>, name: String, seeds: List<Track>) {
        if (asking) return
        if (seeds.isEmpty()) return App.tell("No radio for $name")
        asking = true
        App.tell("Finding songs…")
        App.scope.launch {
            val radio = try {
                App.library.radioOf(seeds)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("AmpSync", "radio failed: ${e.logName()}")
                emptyList()
            }
            withContext(Dispatchers.Main) {
                asking = false
                if (gone) return@withContext
                if (radio.isEmpty()) return@withContext App.tell("No radio for $name")
                App.playback.playQueue(radio, 0, name = "$name Radio")
                screen.go { NowPlayingScreen(it) }
            }
        }
    }
}

/**
 * All of an artist's releases of one kind: a row's See All. Newest first, or
 * most played first, either way round, as More chooses; a list, or covers in a grid
 * across. The view is every release page's, the order each kind's own; a
 * label's ([labelId]) by date alone, either way round.
 */
class CatalogueReleasesScreen(
    sealed: SealedLightActivity,
    private val artistId: String,
    private val title: String,
    private val key: String,
    private val labelId: String? = null,
) : AmpScreen<Unit>(sealed) {

    // By order asked of Qobuz: popularity or not. Each read once, when first wanted.
    private val lists = mutableStateMapOf<Boolean, List<Album>>()
    private val failed = mutableStateOf(false)

    // A label's, narrowed to one genre from More, as Qobuz's app narrows them; all again on a new visit.
    private val genre = mutableStateOf<String?>(null)

    @Composable
    override fun Content() {
        val sortKey = "releases.sort.$key"
        // A label's are by date alone: Qobuz ranks them by nothing else. A kept order not offered is the first.
        val sorts = if (labelId != null) RELEASE_SORTS.filter { it.id != POPULARITY } else RELEASE_SORTS
        val sort = rememberCatalogueSort(sortKey, sorts.first()).takeIf { kept -> sorts.any { it.id == kept.id } }
            ?: CatalogueSort(sorts.first().id, reversed = false)
        val view = rememberCatalogueView(RELEASES_VIEW)
        val byPopularity = sort.id == POPULARITY
        LaunchedEffect(byPopularity) {
            if (lists[byPopularity] != null) return@LaunchedEffect
            val catalogue = App.serverClient.value as? CatalogueServer
            try {
                val read = when {
                    catalogue == null -> null
                    labelId != null -> catalogue.catalogueLabelReleases(labelId, key)
                    else -> catalogue.catalogueReleases(artistId, key, byPopularity)
                }
                lists[byPopularity] = read ?: return@LaunchedEffect run { failed.value = true }
                failed.value = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("AmpSync", "catalogue releases failed: ${e.logName()}")
                failed.value = true
            }
        }
        val anchor = "catalogue-list:releases:${labelId ?: artistId}:$key"
        val listState = rememberListAnchor(anchor)
        val coversHidden by App.hideListArtwork.collectAsState()
        val read = lists[byPopularity]
        val genres = remember(read) {
            if (labelId == null) emptyList() else read.orEmpty().map { it.genre }.filter { it.isNotBlank() }.distinct().sortedBy { it.lowercase() }
        }
        val picked = genre.value?.takeIf { it in genres }
        val shown = read?.filter { picked == null || it.genre == picked }?.let { if (sort.reversed) it.asReversed() else it }
        LibrarySubPage {
            AppHeader(
                onBack = { goBack() },
                title = title,
                rightAction = HeaderAction(AppIcons.Sort) {
                    go {
                        CatalogueMoreScreen(
                            it, title, sortKey, sorts, viewKey = RELEASES_VIEW, anchor = anchor,
                            genres = genres, genre = picked, onGenre = { chosen -> genre.value = chosen },
                        )
                    }
                },
            )
            when {
                shown == null && failed.value -> EmptyState("TIDAL didn't answer")
                shown == null -> CenteredNote("Loading…")
                shown.isEmpty() -> EmptyState(if (picked != null) "No $picked releases" else "No releases")
                view == CatalogueView.GRID -> ScrollableList(state = listState) {
                    catalogueGrid(shown, key = { it.id }) { album, cell ->
                        ShelfTile(album.coverArtId, album.title, album.year?.toString().orEmpty(), cell, coversHidden, onLongClick = { holdRelease(album) }) {
                            openAlbum(album.id, Parent.Here)
                        }
                    }
                }
                else -> ScrollableList(state = listState) {
                    items(shown, key = { it.id }) { album ->
                        CatalogueHitRow(CatalogueHit.OfRelease(album), kind = false) {}
                    }
                }
            }
        }
    }
}

/** Release Date, newest first, then Popularity, most played first: the web player's two. */
private val RELEASE_SORTS = listOf(
    CatalogueSortOption("date", "Release Date", descendingByNature = true),
    CatalogueSortOption(POPULARITY, "Popularity", descendingByNature = true),
)
private const val POPULARITY = "popular"

/** List or grid: one answer for every release page. */
private const val RELEASES_VIEW = "releases.view"

/** All of an artist's top tracks, to play from. */
class CatalogueTracksScreen(
    sealed: SealedLightActivity,
    title: String,
    tracks: List<Track>,
) : CatalogueListScreen(sealed, "tracks:${tracks.firstOrNull()?.id}", title, emptyNote = "No tracks", hearts = true, load = {
    tracks.map { CatalogueHit.OfTrack(it) }
})

/** The catalogue's playlists of an artist. */
class CataloguePlaylistsScreen(
    sealed: SealedLightActivity,
    name: String,
    playlists: List<Playlist>,
) : CatalogueListScreen(sealed, "playlists:$name", "Playlists", emptyNote = "No playlists", load = {
    playlists.map { CatalogueHit.OfPlaylist(it, owner = "") }
})

/** As many artists like this one as the catalogue lists. */
class CatalogueSimilarScreen(
    sealed: SealedLightActivity,
    artistId: String,
    name: String,
) : CatalogueListScreen(sealed, "similar:$artistId", "Similar Artists", emptyNote = "No similar artists", load = {
    catalogueSimilarArtists(artistId).map { CatalogueHit.OfArtist(it) }
})

/** A list of the catalogue's, read once when it first shows: the pages See All opens. */
open class CatalogueListScreen(
    sealed: SealedLightActivity,
    private val key: String,
    private val title: String,
    private val emptyNote: String,
    /** Liked songs marked, as Qobuz's app marks them in an artist's Most Popular. */
    private val hearts: Boolean = false,
    private val load: suspend CatalogueServer.() -> List<CatalogueHit>,
) : AmpScreen<Unit>(sealed) {

    private val hits = mutableStateOf<List<CatalogueHit>?>(null)
    private val failed = mutableStateOf(false)

    @Composable
    override fun Content() {
        LaunchedEffect(key) {
            if (hits.value != null) return@LaunchedEffect
            val catalogue = App.serverClient.value as? CatalogueServer
            if (catalogue == null) {
                failed.value = true
                return@LaunchedEffect
            }
            try {
                hits.value = catalogue.load()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("AmpSync", "catalogue list failed: ${e.logName()}")
                failed.value = true
            }
        }
        val listState = rememberListAnchor("catalogue-list:$key")
        val shown = hits.value
        LibrarySubPage {
            AppHeader(onBack = { goBack() }, title = title)
            when {
                shown == null && failed.value -> EmptyState("TIDAL didn't answer")
                shown == null -> CenteredNote("Loading…")
                shown.isEmpty() -> EmptyState(emptyNote)
                else -> {
                    val tracks = shown.filterIsInstance<CatalogueHit.OfTrack>().map { it.track }
                    val songLiked = rememberSongLiked()
                    ScrollableList(state = listState) {
                        items(shown, key = { it.key }) { hit ->
                            CatalogueHitRow(hit, kind = false, heart = { hearts && songLiked(it) }) { track ->
                                playFromRow(tracks, tracks.indexOf(track))
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Most Popular shows this many; See All has them all. */
private const val TOP_SHOWN = 5

/** Between one section and the next heading. */
internal const val SHELF_GAP_ABOVE_PX = 72

/** Between a heading and the row or list under it. */
internal const val SHELF_HEADING_GAP_PX = 30

/** Two and a half covers across, so the row says it slides. */
internal const val SHELF_ACROSS = 2.5f

/** Critics' picks: one and a half across, the covers larger. */
internal const val AWARDED_ACROSS = 1.5f
internal const val SHELF_GAP_PX = 30
internal const val SHELF_CORNER_PX = 6
internal const val SHELF_TEXT_GAP_PX = 14
private const val LATEST_TEXT_GAP_PX = 36
