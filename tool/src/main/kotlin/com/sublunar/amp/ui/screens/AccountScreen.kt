package com.sublunar.amp.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.sublunar.amp.App
import com.sublunar.amp.ui.components.ListScreen
import com.sublunar.amp.ui.components.ScrollableList
import com.sublunar.amp.ui.components.TextRow
import com.thelightphone.sdk.SealedLightActivity

/** Show the paired account and require confirmation before removing it. */
class AccountScreen(sealed: SealedLightActivity) : AmpScreen<Unit>(sealed) {

    @Composable
    override fun Content() {
        val active by App.settings.activeSource.state.collectAsState()
        val source = active?.takeIf { it.hasServer }
        ListScreen(onBack = { goBack() }, title = "Account", headingRows = true) {
            ScrollableList {
                if (source == null) return@ScrollableList
                item { TextRow(title = source.name, value = source.username.ifBlank { null }) }
                source.provider.ui.connection(source)?.open?.let { open ->
                    item { TextRow(title = "Sign in again") { go { open(it) } } }
                }
                item {
                    TextRow(
                        title = "Log Out",
                        subtitle = "Remove this account from Ebb",
                        onClick = {
                            confirm(
                                "Are you sure you want to log out of ${source.name}?",
                                detail = "Your TIDAL library stays on your account.",
                            ) {
                                forgetCataloguePages()
                                App.removeSource(source)
                                backToRoot()
                            }
                        },
                    )
                }
            }
        }
    }
}
