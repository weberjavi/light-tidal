package com.sublunar.amp.source.tidal

import com.sublunar.amp.data.CatalogueFilter
import com.sublunar.amp.data.CatalogueHit
import com.sublunar.amp.data.HomeCategory
import com.sublunar.amp.data.LikeTarget
import com.sublunar.amp.data.RefusedWrite
import com.sublunar.amp.data.StreamFormat
import com.sublunar.amp.source.serverJson
import io.ktor.http.HttpMethod
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

class TidalTest {
    private fun json(raw: String): JsonObject = serverJson.parseToJsonElement(raw).jsonObject
    private val artist = """{"id":99,"name":"Rain"}"""
    private val album = """{"id":52,"title":"Blue","artist":$artist,"releaseDate":"2024-02-29","cover":"abc-def","numberOfTracks":1}"""
    private val track = """{"id":27,"title":"Sea","artist":$artist,"album":$album,"duration":250,"volumeNumber":2,"trackNumber":1}"""
    private val owned = """{"uuid":"list-id","type":"USER","title":"Mine","creator":{"id":42},"numberOfTracks":2}"""

    private class Fake(private val reply: (String, Map<String, String>) -> String) : TidalApi {
        val calls = mutableListOf<String>()
        val writes = mutableListOf<Params>()
        override suspend fun call(
            path: String, params: Params, method: HttpMethod, fields: Params, etag: String?, quick: Boolean,
        ): Reply {
            calls.add(method.value + " " + path)
            if (method != HttpMethod.Get) writes.add(fields)
            return Reply(serverJson.parseToJsonElement(reply(path, params.toMap())).jsonObject, "rev")
        }
    }

    @Test
    fun rateLimitsPauseBackgroundWorkAndNeverShortenAnExistingWait() {
        var time = 0L
        val gate = TidalBackoff { time }
        gate.record(403, null, "Lyrics are unavailable")
        gate.check()
        gate.record(429, "120", "")
        gate.record(429, null, "")
        time = 119999
        assertEquals(429, assertFailsWith<TidalFailure> { gate.check() }.status)
        time++
        gate.check()
        gate.record(403, null, "Account suspended")
        time += 1799999
        assertFailsWith<TidalFailure> { gate.check() }
        time++
        gate.check()
    }

    @Test
    fun searchCollapsesTopHitAndKeepsReleaseCredits() {
        val page = json("""{"topHit":{"type":"TRACK","value":$track},"artists":{"items":[$artist]},
            "tracks":{"items":[$track]},"albums":{"items":[$album]}}""").searchPage(CatalogueFilter.TOP, 0, "42")
        assertEquals(listOf("tr-27", "ar-99", "al-52"), page.hits.map { it.key })
        val song = (page.hits.first() as CatalogueHit.OfTrack).track
        assertEquals(250000, song.durationMs)
        assertEquals(2, song.discNumber)
        assertEquals("Blue", song.album)
        assertEquals("https://resources.tidal.com/images/abc/def/320x320.jpg", imageUrl(song.coverArtId, 240))
        assertEquals(20240229, (page.hits.last() as CatalogueHit.OfRelease).album.releaseDate)
    }

    @Test
    fun filteredSearchCountsUnavailableRowsForPaging() {
        val response = json("""{"tracks":{"items":[$track,{"allowStreaming":false,"id":2,"title":"x"}],"totalNumberOfItems":6}}""")
        val page = response.searchPage(CatalogueFilter.TRACKS, 2, "42")
        assertEquals(listOf("tr-27"), page.hits.map { it.key })
        assertEquals(4, page.next)
        assertNull(response.searchPage(CatalogueFilter.TRACKS, 4, "42").next)
    }

    @Test
    fun handoffFromPythonIsAuthenticatedAndConfinedToPrivateAddresses() {
        // Generated with scripts/pair.py seal() and synthetic account data.
        val code = "ebb://192.168.3.8:54000/000000000000000000000000#17QmRk9cwOSmw3Hjh1ZAoulnL4ja1_sSeRNQS2cuekg"
        val payload = Base64.getDecoder().decode(
            "AAAAAAAAAAAAAAAASGyf4rI9oWtykxUvoBRdgACUS7mBRucebufTtg5+GkeYErQGe36PIMsS11TXGWQ5+ghr8JmC7we1kC0fDt5tQC51lYtkyl7NJOylkNxoP8uRAQNr0yfr/1fmgYABIcEd0jfqTwhZrrTIEv8Ot9q5igzISUfj2NFrrTkJkjCnsRi1d9tOQwY=",
        )
        val pairing = TidalPairing.parse(code)
        val session = pairing.open(payload)
        assertEquals("42", session.userId)
        assertEquals("ES", session.country)
        assertEquals("demo", session.access)
        assertFalse(session.toString().contains("demo"))
        for (host in listOf("127.0.0.1", "192.168.2.256", "8.8.8.8", "192.168.1.1@example.com", "10.0.0.01")) {
            assertFailsWith<IllegalArgumentException> { TidalPairing.parse(code.replace("192.168.3.8", host)) }
        }
        payload[15] = (payload[15] + 1).toByte()
        assertFailsWith<java.security.GeneralSecurityException> { pairing.open(payload) }
        Unit
    }

    @Test
    fun collectionFollowsServerOffsetsAndInvalidatesAfterLike() = runBlocking {
        val api = Fake { path, params ->
            when (path) {
                "users/42/favorites/tracks" -> when (params["offset"]) {
                    "0" -> """{"items":[{"item":$track,"created":"2025-11-01T04:30:00Z"}],"totalNumberOfItems":2}"""
                    "1" -> """{"items":[{"item":{"id":28,"title":"Other"}}],"totalNumberOfItems":2}"""
                    else -> "{}"
                }
                "users/42/favorites/albums" -> """{"items":[{"item":$album}]}"""
                "users/42/favorites/artists" -> """{"items":[{"item":$artist}]}"""
                else -> error(path)
            }
        }
        val client = TidalClient(api, "42")
        val library = client.catalogueLibrary()
        assertEquals(listOf("27", "28"), library.tracks.map { it.id })
        assertEquals("tr-27", library.favorites.first().key)
        assertEquals(setOf("99"), library.artistsOf["tr-27"])
        assertEquals(setOf("Rain"), client.getStarred().artistNames)
        assertEquals(4, api.calls.size)
        client.setLiked(LikeTarget.SONG, "28", true)
        assertEquals(listOf("trackId" to "28"), api.writes.single())
        client.catalogueLibrary()
        // Liking a track invalidates just tracks. Both other lists stay warm.
        assertEquals(7, api.calls.size)
        assertEquals(1, api.calls.count { it.endsWith("/albums") })
        assertEquals(1, api.calls.count { it.endsWith("/artists") })
    }

    @Test
    fun openingOneListIsIndependentOfTheOthers() = runBlocking {
        val api = Fake { path, _ ->
            when (path) {
                "users/42/favorites/tracks" -> """{"items":[{"item":$track}]}"""
                "users/42/favorites/albums" -> """{"items":[{"item":$album}]}"""
                "users/42/favorites/artists" -> throw TidalFailure(503)
                else -> error(path)
            }
        }
        val client = TidalClient(api, "42")
        assertEquals(listOf("27"), client.catalogueLibrary(HomeCategory.SONGS).tracks.map { it.id })
        assertEquals(listOf("GET users/42/favorites/tracks"), api.calls)
        assertEquals(listOf("52"), client.catalogueLibrary(HomeCategory.ALBUMS).releases.map { it.id })
        assertEquals(2, api.calls.size)
        assertEquals(503, assertFailsWith<TidalFailure> { client.catalogueLibrary(HomeCategory.FOLLOWING) }.status)
        assertEquals(setOf("al-52", "tr-27"), client.catalogueLibrary().favorites.map { it.key }.toSet())
        assertFailsWith<TidalFailure> { client.getStarred() }
        assertEquals(listOf("52"), client.getAllAlbums().map { it.id })
    }

    @Test
    fun skippedRowsOccupyOffsetsAndLaterPagesRemainBrowsable() = runBlocking {
        val api = Fake { path, params ->
            assertEquals("users/42/favorites/tracks", path)
            when (params["offset"]) {
                "0" -> """{"items":[null,{"item":null},{"item":$track}],"totalNumberOfItems":5}"""
                "3" -> """{"items":[{"item":$track},{"item":{"id":28,"title":"Other"}}],"totalNumberOfItems":5}"""
                else -> error("Wrong page offset")
            }
        }
        val library = TidalClient(api, "42").catalogueLibrary(HomeCategory.SONGS)
        assertEquals(listOf("27", "28"), library.tracks.map { it.id })
        assertEquals(2, api.calls.size)
    }

    @Test
    fun laterPageFailureLeavesMusicBrowsableButCannotPruneSavedAlbums() = runBlocking {
        var recovered = false
        val api = Fake { path, params ->
            assertEquals("users/42/favorites/albums", path)
            when (params["offset"]) {
                "0" -> """{"items":[{"item":$album}],"totalNumberOfItems":2}"""
                "1" -> if (recovered) """{"items":[{"item":{"id":77,"title":"Other"}}],"totalNumberOfItems":2}"""
                    else """{"items":[],"totalNumberOfItems":2}"""
                else -> error("Wrong page offset")
            }
        }
        val client = TidalClient(api, "42")
        assertEquals(listOf("52"), client.catalogueLibrary(HomeCategory.ALBUMS).releases.map { it.id })
        assertFailsWith<java.io.IOException> { client.getAllAlbums() }
        recovered = true
        assertEquals(listOf("52", "77"), client.getAllAlbums().map { it.id })
        assertEquals(6, api.calls.size)
    }

    @Test
    fun outageAndCancellationNeverBecomeAnEmptyLibrary() = runBlocking {
        val api = Fake { _, _ -> throw TidalFailure(429) }
        val client = TidalClient(api, "42")
        assertEquals(429, assertFailsWith<TidalFailure> { client.catalogueLibrary() }.status)
        val cancelled = Fake { _, _ -> throw kotlinx.coroutines.CancellationException() }
        assertFailsWith<kotlinx.coroutines.CancellationException> { TidalClient(cancelled, "42").catalogueLibrary() }
        Unit
    }

    @Test
    fun firstPageIsAvailableWhileBackgroundSyncWaitsForPageTwo() = runBlocking {
        val pageTwo = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val api = object : TidalApi {
            override suspend fun call(
                path: String, params: Params, method: HttpMethod, fields: Params, etag: String?, quick: Boolean,
            ): Reply {
                if (!path.endsWith("/tracks")) return Reply(json("""{"items":[]}"""))
                if (params.toMap()["offset"] == "0") {
                    return Reply(json("""{"items":[{"item":$track}],"totalNumberOfItems":2}"""))
                }
                pageTwo.complete(Unit)
                resume.await()
                return Reply(json("""{"items":[{"item":{"id":28,"title":"Other"}}],"totalNumberOfItems":2}"""))
            }
        }
        val client = TidalClient(api, "42")
        withTimeout(3000) {
            val sync = async { client.getStarred() }
            pageTwo.await()
            val preview = client.cataloguePreview(HomeCategory.SONGS).first()
            assertEquals(listOf("27"), preview.tracks.map { it.id })
            assertFalse(sync.isCompleted)
            val albums = client.catalogueLibrary(HomeCategory.ALBUMS)
            assertTrue(albums.releases.isEmpty())
            resume.complete(Unit)
            assertEquals(setOf("27", "28"), sync.await().songIds)
            assertEquals(listOf("27", "28"), client.catalogueLibrary(HomeCategory.SONGS).tracks.map { it.id })
        }
    }

    @Test
    fun malformedAlbumCannotWipeTheLocalAlbumIndex() = runBlocking {
        val client = TidalClient(Fake { _, _ ->
            """{"items":[{"item":$album},{"item":null}],"totalNumberOfItems":2}"""
        }, "42")
        assertEquals(listOf("52"), client.catalogueLibrary(HomeCategory.ALBUMS).releases.map { it.id })
        assertFailsWith<java.io.IOException> { client.getAllAlbums() }
        Unit
    }

    @Test
    fun catalogueSearchToAlbumToFullStreamAndNextSong() = runBlocking {
        val second = track.replace("\"id\":27", "\"id\":28")
        val api = Fake { path, _ ->
            when (path) {
                "search" -> """{"albums":{"items":[$album]}}"""
                "albums/52/tracks" -> """{"items":[$track,$second]}"""
                "tracks/27/playbackinfopostpaywall" -> response("27")
                "tracks/28/playbackinfopostpaywall" -> response("28")
                else -> error(path)
            }
        }
        val client = TidalClient(api, "42")
        val release = client.searchCatalogue("Blue", CatalogueFilter.RELEASES, 0).hits.single() as CatalogueHit.OfRelease
        val queue = client.getAlbumTracks(release.album.id)
        assertEquals(listOf("27", "28"), queue.map { it.id })
        val refs = queue.map { client.streamUrl(it, StreamFormat.RAW) }
        assertEquals(2, api.calls.size)
        assertEquals(listOf("https://audio.tidal.com/27", "https://audio.tidal.com/28"), refs.map { client.resolveStreamUrl(it, false) })
        assertEquals(4, api.calls.size)
    }

    private fun response(id: String, encryption: String = "NONE", host: String = "audio.tidal.com"): String {
        val raw = """{"encryptionType":"$encryption","urls":["https://$host/$id"]}"""
        val data = Base64.getEncoder().encodeToString(raw.toByteArray())
        return """{"manifestMimeType":"application/vnd.tidal.bts","assetPresentation":"FULL","trackId":$id,"manifest":"$data"}"""
    }

    @Test
    fun rejectsPreviewsEncryptedContentMismatchedTracksAndForeignHosts() {
        assertNull(playableAddress(json(response("27").replace("FULL", "PREVIEW")), "27"))
        assertNull(playableAddress(json(response("27", "ENCRYPTED")), "27"))
        assertNull(playableAddress(json(response("27")), "28"))
        assertNull(playableAddress(json(response("27", host = "audio.tidal.com.example.org")), "27"))
    }

    @Test
    fun retriesAtLowerQualityAndDiscardsAnExpiredAddress() = runBlocking {
        val qualities = mutableListOf<String>()
        val streams = TidalStreams(Fake { _, params ->
            qualities += params.getValue("audioquality")
            if (qualities.last() == "LOSSLESS") """{"manifestMimeType":"application/dash+xml"}""" else response("27")
        })
        val ref = streams.reference("27", StreamFormat.RAW)
        assertEquals("https://audio.tidal.com/27", streams.resolve(ref, false))
        streams.resolve(ref, false)
        streams.resolve(ref, true)
        assertEquals(listOf("LOSSLESS", "HIGH", "LOSSLESS", "HIGH"), qualities)
    }

    @Test
    fun editsUseActualPositionsAndRefuseStaleSelections() = runBlocking {
        val api = Fake { path, _ ->
            when (path) {
                "playlists/list-id" -> owned
                "playlists/list-id/items" -> """{"items":[{"type":"VIDEO"},{"item":$track},{"item":$track}]}"""
                "playlists/list-id/items/2" -> "{}"
                else -> error(path)
            }
        }
        val client = TidalClient(api, "42")
        assertFalse(client.removeFromPlaylistAt("list-id", mapOf(1 to "999")))
        assertTrue(api.writes.isEmpty())
        assertTrue(client.removeFromPlaylistAt("list-id", mapOf(1 to "27")))
        assertEquals("DELETE playlists/list-id/items/2", api.calls.last())
    }

    @Test
    fun malformedCollectionCannotShiftTheTargetOfAnEdit() = runBlocking {
        val api = Fake { path, _ ->
            if (path == "playlists/list-id") owned else """{"items":[null,{"item":$track}]}"""
        }
        assertFailsWith<java.io.IOException> { TidalPlaylists(api, "42").remove("list-id", mapOf(0 to "27")) }
        assertTrue(api.writes.isEmpty())
    }

    @Test
    fun playlistMovesWithoutAnEtagRecheckTheListBetweenWrites() = runBlocking {
        val ids = mutableListOf("27", "28", "29")
        val api = object : TidalApi {
            override suspend fun call(
                path: String, params: Params, method: HttpMethod, fields: Params, etag: String?, quick: Boolean,
            ): Reply {
                if (path == "playlists/list-id") return Reply(json(owned), ids.joinToString())
                if (method == HttpMethod.Get) {
                    val songs = ids.joinToString { """{"id":$it,"title":"Song"}""" }
                    return Reply(json("""{"items":[$songs]}"""))
                }
                assertEquals(ids.joinToString(), etag)
                val from = path.substringAfterLast('/').toInt()
                ids.add(fields.toMap().getValue("toIndex").toInt(), ids.removeAt(from))
                return Reply(json("{}"))
            }
        }
        val wanted = ids.reversed()
        assertTrue(TidalPlaylists(api, "42").reorder("list-id", wanted))
        assertEquals(wanted, ids)
    }

    @Test
    fun playlistOwnedBySomeoneElseCannotBeDeleted() = runBlocking {
        val api = Fake { _, _ -> owned.replace("42", "65") }
        val client = TidalClient(api, "42")
        assertFailsWith<RefusedWrite> { client.deletePlaylist("list-id") }
        assertTrue(api.writes.isEmpty())
    }

    @Test
    fun requestedRadioOmitsSeedsDuplicatesAndPreviousSongs() = runBlocking {
        val api = Fake { _, _ -> """{"items":[$track,$track,{"id":28,"title":"old"},{"id":29,"title":"seed"}]}""" }
        val client = TidalClient(api, "42")
        assertEquals(listOf("27"), client.catalogueRadio(listOf("29"), listOf("28"), 4).map { it.id })
    }
}
