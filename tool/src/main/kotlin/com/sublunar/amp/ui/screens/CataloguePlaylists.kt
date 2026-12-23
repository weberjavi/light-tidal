package com.sublunar.amp.ui.screens

import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.sublunar.amp.data.Catalogue
import com.sublunar.amp.data.shuffled
import com.thelightphone.sdk.SimpleLightScreen
import com.sublunar.amp.ui.components.GlyphPlayRow
import com.sublunar.amp.ui.components.BLEED_SPARE_PX
import com.sublunar.amp.ui.components.GLYPH_PLAY_ROW_PX
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import com.sublunar.amp.App
import com.sublunar.amp.data.CatalogueServer
import com.sublunar.amp.data.Playlist
import com.sublunar.amp.data.PlaylistDraft
import com.sublunar.amp.data.PlaylistDrafts
import com.sublunar.amp.data.PlaylistMode
import com.sublunar.amp.data.Track
import com.sublunar.amp.log.Log
import com.sublunar.amp.log.logName
import com.sublunar.amp.ui.LightType
import com.sublunar.amp.ui.components.ActionList
import com.sublunar.amp.ui.components.AppText
import com.sublunar.amp.ui.components.ListScreen
import com.sublunar.amp.ui.components.ScrollableList
import com.sublunar.amp.ui.components.TextRole
import com.sublunar.amp.ui.components.TextRow
import com.sublunar.amp.ui.px
import com.sublunar.amp.ui.pxSp
import com.thelightphone.sdk.SealedLightActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * New TIDAL playlists start private. Submit the title and description with the selected songs.
 */
class CataloguePlaylistNewScreen(
    sealed: SealedLightActivity,
    private val trackIds: List<String>,
    private val onCreated: () -> Unit,
) : AmpScreen<Unit>(sealed) {

    // On the screen, so typing and picking come back to them.
    private val title = mutableStateOf<String?>(null)
    private val description = mutableStateOf("")

    @Composable
    override fun Content() {
        val playlists by App.playlists.allPlaylists.collectAsState()
        val name = title.value ?: freshName(playlists)
        ListScreen(onBack = { goBack() }, title = "New Playlist", headingRows = true) {
            Box(Modifier.weight(1f)) {
                ScrollableList {
                    item(key = "title") {
                        TextRow(title = "Title", value = name, onClick = {
                            enterText("Title", name, TextKind.NAME) { typed -> title.value = typed.trim().ifEmpty { null } }
                        })
                    }
                    item(key = "description") {
                        TextRow(title = "Description", value = description.value.ifEmpty { "None" }, onClick = {
                            enterText("Description", description.value, TextKind.NAME) { typed -> description.value = typed.trim() }
                        })
                    }
                    item(key = "mode") { TextRow(title = "Visibility", value = "Private") }
                }
            }
            LightBottomBar(items = listOf(LightBarButton.Text(text = "CREATE", onClick = { create(name) })))
        }
    }

    private fun create(name: String) {
        PlaylistDrafts.put(name, PlaylistDraft(description.value, PlaylistMode.PRIVATE))
        // The songs are part of the create — see newPlaylist.
        App.scope.launch { App.playlists.createPlaylist(name, trackIds) }
        goBack()
        onCreated()
    }
}

/** "New Playlist", or the first "New Playlist [n]" not taken, as Qobuz's app numbers them. */
private fun freshName(playlists: List<Playlist>): String {
    val taken = playlists.mapTo(HashSet()) { it.name.trim().lowercase() }
    if (NEW_NAME.lowercase() !in taken) return NEW_NAME
    return generateSequence(2) { it + 1 }.map { "$NEW_NAME [$it]" }.first { it.lowercase() !in taken }
}

/**
 * A playlist page's +: Like (follow) another listener's playlist, or stop,
 * and Download. The account's own can't be followed, so has Download alone.
 */
class CataloguePlaylistAddScreen(
    sealed: SealedLightActivity,
    private val playlistId: String,
    private val playlistName: String,
    private val tracks: List<Track>,
) : AmpScreen<Unit>(sealed) {

    @Composable
    override fun Content() {
        val source by App.source.collectAsState()
        val playlist = App.playlists.allPlaylists.collectAsState().value.firstOrNull { it.id == playlistId }
        val own = playlist != null && !playlist.readOnly
        val followed = Catalogue.follows.collectAsState().value["pl-$playlistId"] ?: (playlist?.readOnly == true)
        ListScreen(onBack = { goBack() }, title = playlist?.name ?: playlistName, subtitle = "Playlist", headingRows = true) {
            ActionList {
                if (!own) {
                    TextRow(title = if (followed) "Unlike Playlist" else "Like Playlist") {
                        follow(!followed)
                        goBack()
                    }
                }
                if (tracks.isNotEmpty()) QueueRows(tracks)
                DownloadRows(source, tracks, "Download Playlist")
            }
        }
    }

    private fun follow(follow: Boolean) {
        Catalogue.followedHere("pl-$playlistId", follow)
        App.scope.launch {
            val catalogue = App.serverClient.value as? CatalogueServer ?: return@launch Catalogue.followedHere("pl-$playlistId", !follow)
            try {
                catalogue.followPlaylist(playlistId, follow)
                App.playlists.refreshPlaylists()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("AmpSync", "playlist follow failed: ${e.logName()}")
                Catalogue.followedHere("pl-$playlistId", !follow)
                App.tell("TIDAL didn't answer")
            }
        }
    }
}

/** The row at a catalogue playlist's head: + (Like, Download), Play, Shuffle. */
@Composable
internal fun SimpleLightScreen<*>.CataloguePlaylistButtons(
    playlistId: String,
    name: String,
    tracks: List<Track>,
    play: (List<Track>) -> Unit,
    /** Whether the page rises behind the header: a row's spare height then, as an artist's page has. */
    bleeds: Boolean = false,
) {
    val followed = Catalogue.follows.collectAsState().value["pl-$playlistId"]
        ?: App.playlists.allPlaylists.collectAsState().value.any { it.id == playlistId && it.readOnly }
    Column {
        GlyphPlayRow(
            liked = followed,
            onAdd = { go { CataloguePlaylistAddScreen(it, playlistId, name, tracks) } },
            onPlay = { play(tracks) },
            onShuffle = { play(shuffled(tracks)) },
            // The tracks straight after, with no heading to keep apart: the row's own room is the gap.
            heightPx = GLYPH_PLAY_ROW_PX + if (bleeds) BLEED_SPARE_PX else 0,
        )
    }
}

private const val NEW_NAME = "New Playlist"
