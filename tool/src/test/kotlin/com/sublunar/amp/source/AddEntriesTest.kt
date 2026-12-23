package com.sublunar.amp.source

import com.sublunar.amp.data.MusicSource
import com.sublunar.amp.data.SourceKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * The ways to add a source, as Add Source and the first-run screen both show
 * them. Ebb offers TIDAL alone: the other kinds stay known, so code
 * shared with Amp keeps working, but none of them can be added.
 */
class AddEntriesTest {

    @Test
    fun `with no sources, TIDAL alone, opening its sign-in`() {
        val entries = Providers.addEntries(emptyList())
        assertEquals(listOf("TIDAL"), entries.map { it.label })
        entries.forEach { assertIs<AddAction.OpenScreen>(it.action) }
    }

    @Test
    fun `one TIDAL account at a time, and nothing else to add`() {
        val tidal = MusicSource("q", SourceKind.TIDAL, "TIDAL", token = "t", userId = "1")
        val server = MusicSource("s", SourceKind.SUBSONIC, "Navidrome", baseUrl = "https://music.example")
        assertEquals(emptyList(), Providers.addEntries(listOf(tidal)).map { it.label })
        assertEquals(listOf("TIDAL"), Providers.addEntries(listOf(server)).map { it.label })
    }
}
