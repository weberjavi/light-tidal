package com.sublunar.amp.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import com.sublunar.amp.source.AddEntry
import com.sublunar.amp.ui.LightType
import com.sublunar.amp.ui.PlayerTheme
import com.sublunar.amp.ui.components.AppText
import com.sublunar.amp.ui.components.HEADING_ROW_PX
import com.sublunar.amp.ui.components.ListScreen
import com.sublunar.amp.ui.components.MENU_INSET_PX
import com.sublunar.amp.ui.components.TextRole
import com.sublunar.amp.ui.components.rowClickable
import com.sublunar.amp.ui.px
import com.sublunar.amp.ui.pxSp
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightThemeTokens
import kotlin.math.PI
import kotlin.math.sin

/** First launch and the signed-out state share a single account action. */
@Composable
fun WelcomeContent(entries: List<AddEntry>, onChoose: (AddEntry) -> Unit) {
    val service = entries.single()
    PlayerTheme(library = true) {
        Column(modifier = Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                val ink = LightThemeTokens.colors.content
                Canvas(Modifier.fillMaxWidth(0.52f).height(px(216))) {
                    val spacing = size.width / 37
                    for (i in 0..36) {
                        val phase = i / 36.0 * PI
                        val envelope = sin(phase) * (0.62 + 0.38 * sin(phase * 5 - 0.6))
                        val center = size.height * (0.5f + 0.12f * sin(phase * 3).toFloat())
                        val half = size.height * 0.40f * envelope.toFloat()
                        val x = (i + 0.5f) * spacing
                        drawLine(ink, Offset(x, center - half), Offset(x, center + half), spacing * 0.53f, StrokeCap.Round)
                    }
                }
                Spacer(Modifier.height(px(50)))
                AppText("Ebb", pxSp(124), role = TextRole.Heading, exact = true)
                AppText("Music from " + service.label, pxSp(LightType.FINE_PX), dim = true)
            }
            LightBottomBar(items = listOf(LightBarButton.Text("SIGN IN", onClick = { onChoose(service) })))
        }
    }
}

/**
 * The ways to add a source, for first run and Add Source: rows at the settings'
 * size and pitch, six to the page.
 */
@Composable
internal fun SourceChoices(title: String, entries: List<AddEntry>, onChoose: (AddEntry) -> Unit, onBack: (() -> Unit)?) {
    ListScreen(onBack = onBack, title = title) {
        entries.forEach { entry ->
            // The label alone is centred in its slot's height, so every label keeps the
            // same pitch; a detail hangs under it, in the gap to the next.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(px(HEADING_ROW_PX))
                    .rowClickable({ onChoose(entry) })
                    .padding(start = px(MENU_INSET_PX)),
                contentAlignment = Alignment.CenterStart,
            ) {
                AppText(
                    entry.label,
                    pxSp(LightType.HEADING_PX),
                    lineHeight = pxSp(LightType.HEADING_LINE_PX),
                    role = TextRole.Heading,
                    maxLines = 1,
                )
                entry.detail?.let {
                    AppText(
                        it,
                        pxSp(LightType.DETAIL_PX),
                        lineHeight = pxSp(LightType.DETAIL_LINE_PX),
                        role = TextRole.Detail,
                        dim = true,
                        maxLines = 1,
                        modifier = Modifier.offset(y = px((LightType.HEADING_LINE_PX + LightType.DETAIL_LINE_PX) / 2)),
                    )
                }
            }
        }
    }
}
