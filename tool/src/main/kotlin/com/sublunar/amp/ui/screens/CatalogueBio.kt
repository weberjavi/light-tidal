package com.sublunar.amp.ui.screens

import com.sublunar.amp.ui.components.EmptyState
import com.sublunar.amp.ui.components.CenteredNote
import kotlinx.coroutines.CancellationException
import com.sublunar.amp.log.logName
import com.sublunar.amp.log.Log
import com.sublunar.amp.data.CatalogueServer
import com.sublunar.amp.data.CatalogueReleaseInfo
import com.sublunar.amp.App
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import com.thelightphone.sdk.SimpleLightScreen
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.style.TextDecoration
import com.sublunar.amp.ui.LightType
import com.sublunar.amp.ui.components.AppHeader
import com.sublunar.amp.ui.components.ScrollableList
import com.sublunar.amp.ui.components.TextRole
import com.sublunar.amp.ui.components.TitleCard
import com.sublunar.amp.ui.components.appTextStyle
import com.sublunar.amp.ui.px
import com.sublunar.amp.ui.pxSp
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.ui.LightThemeTokens

/**
 * An artist's biography as Qobuz's web player cleans it: bold, italics and
 * line breaks kept, and the links (which it drops) kept as links; a line's
 * end a break; Last.fm's credit a paragraph of its own, or nothing where it
 * is all there is. Paragraphs come apart at blank lines.
 */
internal fun bioParagraphs(raw: String?): List<String> {
    if (raw.isNullOrBlank()) return emptyList()
    val kept = TAG.replace(raw) { tag ->
        val name = tag.groupValues[2].lowercase()
        when {
            name in KEPT_TAGS -> tag.value
            name == "a" && tag.groupValues[1].isEmpty() ->
                HREF.find(tag.value)?.groupValues?.get(1)?.takeIf { it.startsWith("http") }?.let { "<a href=\"$it\">" } ?: ""
            name == "a" -> "</a>"
            name == "p" -> "\n\n"
            else -> ""
        }
    }
    // Last.fm's credit alone is no biography; after one, a paragraph of its own.
    if (TAG.replace(kept, "").trim().startsWith(LAST_FM_START)) return emptyList()
    return LAST_FM_CREDIT.replace(kept) { "\n\n${it.value}" }
        .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
        .split(Regex("\n\\s*\n"))
        .map { it.trim('\n', ' ') }
        .filter { it.isNotBlank() }
        .map { paragraph -> linkBareAddresses(paragraph).replace("\n", "<br>") }
}

/** Addresses written out in the text, outside any link, made links. */
private fun linkBareAddresses(html: String): String {
    var inLink = false
    return Regex("(<[^>]+>)|([^<]+)").findAll(html).joinToString("") { part ->
        val tag = part.groupValues[1]
        if (tag.isNotEmpty()) {
            if (tag.startsWith("<a ", ignoreCase = true)) inLink = true
            if (tag.equals("</a>", ignoreCase = true)) inLink = false
            tag
        } else if (inLink) {
            part.value
        } else {
            BARE_ADDRESS.replace(part.value) { "<a href=\"${it.value}\">${it.value}</a>" }
        }
    }
}

/**
 * A little secret: an artist's or label's name on their page, tapped, opens
 * their whole bio. Null where there is none, and the name is just a name.
 */
@Composable
// Parked 2026-12-14: no page opens a bio or a release's info, until the user asks for them back.
internal fun SimpleLightScreen<*>.rememberBioOpener(html: String?, name: String, kind: String): (() -> Unit)? {
    val bio = remember(html) { bioParagraphs(html) }
    if (bio.isEmpty()) return null
    return { go { ArtistBioScreen(it, name, bio, kind) } }
}

/**
 * The whole biography, under the artist's name, as Qobuz shows it: its
 * paragraphs at the screen's left, its italics and bold kept. A link opens
 * as a QR code, for another phone to follow: a tool can't open one itself.
 */
class ArtistBioScreen(
    sealed: SealedLightActivity,
    private val name: String,
    private val paragraphs: List<String>,
    /** What they are, under the name: an artist, or a label. */
    private val kind: String = "Artist",
) : AmpScreen<Unit>(sealed) {

    @Composable
    override fun Content() {
        // A size under the lists' own: a page of reading.
        val style = appTextStyle(pxSp(LightType.DETAIL_PX), pxSp(LightType.DETAIL_LINE_PX), TextRole.Detail)
            .copy(color = LightThemeTokens.colors.content)
        val links = TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline))
        LibrarySubPage {
            AppHeader(onBack = { goBack() }, title = name, titleContent = { TitleCard(name, kind) })
            ScrollableList {
                items(paragraphs) { paragraph ->
                    val text = remember(paragraph) {
                        AnnotatedString.fromHtml(paragraph, linkStyles = links) { link ->
                            val address = (link as? LinkAnnotation.Url)?.url ?: return@fromHtml
                            go { QrScreen(it, title = hostOf(address), address = address) }
                        }
                    }
                    Column {
                        Text(text, style = style)
                        Spacer(Modifier.height(px(BIO_PARAGRAPH_GAP_PX)))
                    }
                }
            }
        }
    }
}

/** "https://www.last.fm/music/…" as "last.fm": the QR page's title. */
private fun hostOf(address: String): String =
    address.substringAfter("://").substringBefore('/').removePrefix("www.").ifBlank { "Link" }

private val TAG = Regex("<(/?)\\s*([a-zA-Z0-9]+)[^>]*>")
private val HREF = Regex("href\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
private val BARE_ADDRESS = Regex("https?://[^\\s<>\"]+[^\\s<>\".,;:!?)]")
private val KEPT_TAGS = setOf("b", "i", "em", "strong", "br")
private const val LAST_FM_START = "Read more on Last.fm"
private val LAST_FM_CREDIT = Regex("(<a [^>]*>)?Read more on Last\\.fm")



/** Between one paragraph and the next. */
private const val BIO_PARAGRAPH_GAP_PX = 40

/**
 * A release's info, a little secret as a bio is: its name on its page,
 * tapped. Its facts, then the catalogue's words on it, read as it opens.
 */
class ReleaseInfoScreen(
    sealed: SealedLightActivity,
    private val albumId: String,
    private val title: String,
) : AmpScreen<Unit>(sealed) {

    private val info = mutableStateOf<CatalogueReleaseInfo?>(null)
    private val failed = mutableStateOf(false)

    @Composable
    override fun Content() {
        LaunchedEffect(Unit) {
            if (info.value != null) return@LaunchedEffect
            try {
                info.value = (App.serverClient.value as? CatalogueServer)?.catalogueReleaseInfo(albumId)
                failed.value = info.value == null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("AmpSync", "release info failed: ${e.logName()}")
                failed.value = true
            }
        }
        val style = appTextStyle(pxSp(LightType.DETAIL_PX), pxSp(LightType.DETAIL_LINE_PX), TextRole.Detail)
            .copy(color = LightThemeTokens.colors.content)
        val shown = info.value
        LibrarySubPage {
            AppHeader(onBack = { goBack() }, title = title, titleContent = { TitleCard(title, "Release") })
            when {
                shown == null && failed.value -> EmptyState("TIDAL didn't answer")
                shown == null -> CenteredNote("Loading…")
                else -> ScrollableList {
                    if (shown.facts.isNotEmpty()) {
                        item(key = "facts") {
                            Column {
                                CatalogueFacts(shown.facts)
                                Spacer(Modifier.height(px(BIO_PARAGRAPH_GAP_PX)))
                            }
                        }
                    }
                }
            }
        }
    }
}
