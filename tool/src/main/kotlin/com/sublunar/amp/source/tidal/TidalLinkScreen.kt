package com.sublunar.amp.source.tidal

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.sublunar.amp.App
import com.sublunar.amp.data.MusicSource
import com.sublunar.amp.data.SourceKind
import com.sublunar.amp.data.newSourceId
import com.sublunar.amp.ui.PlayerTheme
import com.sublunar.amp.ui.components.ListScreen
import com.sublunar.amp.ui.components.ScrollableList
import com.sublunar.amp.ui.components.SectionLabel
import com.sublunar.amp.ui.components.TextRow
import com.sublunar.amp.ui.screens.AmpScreen
import com.sublunar.amp.ui.screens.finishAddingSource
import com.thelightphone.sdk.LightQrCodeScanner
import com.thelightphone.sdk.SealedLightActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext

internal class TidalLinkScreen(
    sealed: SealedLightActivity,
    private val again: MusicSource? = null,
) : AmpScreen<Unit>(sealed) {
    private var code by mutableStateOf<String?>(null)
    private var error by mutableStateOf<String?>(null)

    @Composable
    override fun Content() {
        LaunchedEffect(code) {
            val scanned = code ?: return@LaunchedEffect
            try {
                val session = TidalPairing.parse(scanned).receive()
                if (again != null && session.userId != again.userId) {
                    error = "Different TIDAL account. Log out before switching."
                    return@LaunchedEffect
                }
                val id = withContext(NonCancellable) {
                    val key = TidalSessions.store(session)
                    val source = again?.copy(token = key) ?: MusicSource(
                        id = newSourceId(), kind = SourceKind.TIDAL, name = "TIDAL",
                        baseUrl = TidalHttp.API_HOST, username = session.userId,
                        token = key, userId = session.userId,
                    )
                    val saved = try {
                        App.settings.saveSource(source)
                    } catch (e: Exception) {
                        TidalSessions.forget(key)
                        throw e
                    }
                    again?.let { TidalSessions.forget(it.token) }
                    saved
                }
                finishAddingSource(id, 0)
            } catch (_: TimeoutCancellationException) {
                error = "Pairing timed out. Check Wi-Fi and run the helper again."
            } catch (e: CancellationException) {
                throw e
            } catch (_: TidalFailure) {
                error = "TIDAL did not accept the sign-in. Please pair again."
            } catch (_: Exception) {
                error = "Couldn’t pair. Check Wi-Fi and scan a fresh code from Ebb."
            } finally {
                code = null
            }
        }
        ListScreen(onBack = { goBack() }, title = "TIDAL") {
            ScrollableList {
                if (code != null) {
                    item { SectionLabel("Verifying your TIDAL account…") }
                } else {
                    error?.let { item { SectionLabel(it) } }
                    item {
                        TextRow(title = "Scan pairing code") {
                            error = null
                            navigateTo<String>({ PairScanner(it) }, resultCallback = { code = it })
                        }
                    }
                    item { SectionLabel("On a computer on this Wi-Fi, run Ebb’s pair.py and sign in on TIDAL’s site.") }
                    item { SectionLabel("Scan the private code it shows within three minutes. A paid subscription is required.") }
                }
            }
        }
    }
}

private class PairScanner(sealed: SealedLightActivity) : AmpScreen<String>(sealed) {
    @Composable
    override fun Content() {
        var read by remember { mutableStateOf<String?>(null) }
        PlayerTheme {
            LightQrCodeScanner(title = "Pair with Ebb", onBack = { goBack() }, onScanned = { read = it })
        }
        LaunchedEffect(read) { read?.let { goBack(it) } }
    }
}
