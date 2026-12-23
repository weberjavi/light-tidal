package com.sublunar.amp.source.tidal

import com.sublunar.amp.data.MusicServer
import com.sublunar.amp.data.MusicSource
import com.sublunar.amp.data.ServerFeatures
import com.sublunar.amp.data.SourceKind
import com.sublunar.amp.data.StreamFormat
import com.sublunar.amp.source.AddAction
import com.sublunar.amp.source.AddEntry
import com.sublunar.amp.source.ConnectionRow
import com.sublunar.amp.source.SourceCapabilities
import com.sublunar.amp.source.SourceProvider
import com.sublunar.amp.source.SourceUi
import java.io.File

object TidalProvider : SourceProvider {
    override val kind = SourceKind.TIDAL
    override val ui: SourceUi get() = TidalUi
    override val streamFormats = listOf(StreamFormat.RAW, StreamFormat.AAC)
    override fun qualityLabel(source: MusicSource, format: StreamFormat) =
        if (format == StreamFormat.RAW) "Prefer lossless" else "High (AAC)"

    override fun capabilities(features: ServerFeatures?) = SourceCapabilities(
        likes = true, ratings = false, radio = true, downloads = false, originalDownload = false,
        serverScan = false, libraries = false, releaseTypes = true, popularSongs = false, catalogue = true,
    )

    override fun attach(filesDir: File) = TidalSessions.attach(filesDir)

    override suspend fun signOut(source: MusicSource) {
        if (source.token.isNotBlank()) TidalSessions.forget(source.token)
    }

    override fun createClient(source: MusicSource): MusicServer? =
        if (source.token.isBlank() || source.userId.isBlank()) null else TidalClient(TidalHttp(source.token), source.userId)

    override fun isSameServer(existing: MusicSource, incoming: MusicSource) =
        existing.userId.isNotBlank() && existing.userId == incoming.userId
}

private object TidalUi : SourceUi {
    override val addEntries = listOf(
        AddEntry("TIDAL", AddAction.OpenScreen { TidalLinkScreen(it) }, singleton = true, selfHosted = false),
    )

    override fun connection(source: MusicSource) = ConnectionRow("Sign in again") { TidalLinkScreen(it, source) }
}
