package com.sublunar.amp.data

import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.sublunar.amp.data.HomeCategory.ALBUMS
import com.sublunar.amp.data.HomeCategory.ARTISTS
import com.sublunar.amp.data.HomeCategory.DOWNLOADED
import com.sublunar.amp.data.HomeCategory.FAVORITES
import com.sublunar.amp.data.HomeCategory.FOLLOWING
import com.sublunar.amp.data.HomeCategory.GENRES
import com.sublunar.amp.data.HomeCategory.LABELS
import com.sublunar.amp.data.HomeCategory.PLAYLISTS
import com.sublunar.amp.data.HomeCategory.PURCHASED
import com.sublunar.amp.data.HomeCategory.RECENT
import com.sublunar.amp.data.HomeCategory.SONGS
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking

/** The library home's categories as stored: which are on, and their order. */
class HomeLayoutTest {

    @Test
    fun `by default every category, TIDAL's lists in its own order`() {
        val layout = HomeLayout.DEFAULT
        assertEquals(
            listOf(RECENT, PLAYLISTS, SONGS, ALBUMS, ARTISTS, LABELS, FAVORITES, FOLLOWING, DOWNLOADED, PURCHASED, GENRES),
            layout.listed,
        )
        assertEquals(HomeCategory.entries, layout.order)
    }

    @Test
    fun `nothing stored reads as the default`() {
        assertEquals(HomeLayout.DEFAULT, HomeLayout.decode(""))
        assertEquals(HomeLayout.DEFAULT, MemoryDataStore().settings().homeLayout.value)
    }

    @Test
    fun `what is written reads back the same`() {
        val layout = HomeLayout.DEFAULT
            .toggled(PLAYLISTS)
            .moved(GENRES, 0)
            .moved(SONGS, 1)
        assertEquals(
            listOf(GENRES, SONGS, RECENT, ALBUMS, ARTISTS, LABELS, FAVORITES, FOLLOWING, DOWNLOADED, PURCHASED),
            layout.listed,
        )
        assertEquals(layout, HomeLayout.decode(layout.encode()))
    }

    @Test
    fun `a switched-off category leads those off, and one switched on ends those on`() {
        val off = HomeLayout.DEFAULT.toggled(GENRES).toggled(ARTISTS)
        assertEquals(
            listOf(RECENT, PLAYLISTS, SONGS, ALBUMS, LABELS, FAVORITES, FOLLOWING, DOWNLOADED, PURCHASED, ARTISTS, GENRES),
            off.order,
        )
        val on = off.toggled(GENRES)
        assertEquals(
            listOf(RECENT, PLAYLISTS, SONGS, ALBUMS, LABELS, FAVORITES, FOLLOWING, DOWNLOADED, PURCHASED, GENRES, ARTISTS),
            on.order,
        )
    }

    @Test
    fun `a stored layout with one off among those on reads with it at the bottom`() {
        assertEquals(
            listOf(PLAYLISTS, ALBUMS, RECENT, SONGS, ARTISTS, LABELS, FAVORITES, FOLLOWING, DOWNLOADED, PURCHASED, GENRES),
            HomeLayout.decode("PLAYLISTS,-GENRES,ALBUMS").order,
        )
    }

    @Test
    fun `a move stays on its side of those on and those off`() {
        val genresOff = HomeLayout.DEFAULT.toggled(GENRES)
        assertEquals(
            HomeCategory.entries,
            genresOff.moved(GENRES, -3).order,
        )
        assertEquals(
            listOf(RECENT, SONGS, ALBUMS, ARTISTS, LABELS, FAVORITES, FOLLOWING, DOWNLOADED, PURCHASED, PLAYLISTS, GENRES),
            genresOff.moved(PLAYLISTS, 99).order,
        )
    }

    @Test
    fun `a move on a page without Downloaded leaves Downloaded where it was`() {
        val moved = HomeLayout.DEFAULT.moved(PLAYLISTS, 4, hidden = setOf(DOWNLOADED))
        assertEquals(
            listOf(RECENT, SONGS, ALBUMS, ARTISTS, PLAYLISTS, LABELS, FAVORITES, FOLLOWING, DOWNLOADED, PURCHASED, GENRES),
            moved.order,
        )
        assertEquals(HomeLayout.DEFAULT.shown, moved.shown)
    }

    @Test
    fun `an unknown name is skipped, a repeat counts once, and a missing category joins at the end`() {
        val layout = HomeLayout.decode("SONGS,-PLAYLISTS,COMPOSERS,SONGS, GENRES ,-ALBUMS")
        assertEquals(
            listOf(SONGS, GENRES, RECENT, ARTISTS, LABELS, FAVORITES, FOLLOWING, DOWNLOADED, PURCHASED, PLAYLISTS, ALBUMS),
            layout.order,
        )
        // A missing one comes in as its default has it: each of them on.
        assertEquals(
            listOf(SONGS, GENRES, RECENT, ARTISTS, LABELS, FAVORITES, FOLLOWING, DOWNLOADED, PURCHASED),
            layout.listed,
        )
    }

    @Test
    fun `everything switched off stays off`() {
        val none = HomeCategory.entries.fold(HomeLayout.DEFAULT) { layout, c ->
            if (c in layout.shown) layout.toggled(c) else layout
        }
        assertEquals(emptyList(), HomeLayout.decode(none.encode()).listed)
    }

    @Test
    fun `the setting starts from what is stored and follows each write`() = runBlocking {
        val settings = MemoryDataStore(
            preferencesOf(stringPreferencesKey("pref.homeCategories") to "ALBUMS,-PLAYLISTS"),
        ).settings()
        val stored = listOf(ALBUMS, RECENT, SONGS, ARTISTS, LABELS, FAVORITES, FOLLOWING, DOWNLOADED, PURCHASED, GENRES)
        assertEquals(stored, settings.homeLayout.value.listed)
        settings.homeLayout.set(settings.homeLayout.value.toggled(PLAYLISTS))
        assertEquals(stored + PLAYLISTS, settings.homeLayout.value.listed)
    }

    @Test
    fun `a Genres list has each value once, whatever its case, in name order`() {
        val tracks = listOf(
            track("1", genre = "Rock; Jazz"),
            track("2", genre = "rock"),
            track("3", genre = "The Blues"),
            track("4", genre = ""),
        )
        assertEquals(listOf("Jazz", "Rock", "The Blues"), tagValuesIn(tracks) { splitTagValues(it.genre) })
    }

    private fun track(id: String, genre: String = "") = Track(
        id = id, title = id, artist = "", album = "", albumArtist = "", albumId = null, coverArtId = null,
        durationMs = 0, trackNumber = null, discNumber = null, year = null,
        playCount = 0, lastPlayedMs = 0, genre = genre,
    )
}
