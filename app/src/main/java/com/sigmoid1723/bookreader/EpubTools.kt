package com.sigmoid1723.bookreader

import android.webkit.WebView
import android.view.ViewGroup
import androidx.core.view.descendants
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.navigator.preferences.ReadingProgression
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.epub.EpubLayout
import org.readium.r2.shared.publication.presentation.presentation

@OptIn(ExperimentalReadiumApi::class)
internal suspend fun EpubNavigatorFragment.visiblePassage(page: Locator = currentLocator.value): Locator {
    val visible = firstVisibleElementLocator()?.takeIf { it.href == page.href } ?: return page
    // Keep Readium's percentage as a fallback for books whose text or markup changes.
    return page.copy(
        locations = page.locations.copy(otherLocations = page.locations.otherLocations + visible.locations.otherLocations),
        text = visible.text.copy(highlight = visible.text.highlight?.take(512))
    )
}

@OptIn(ExperimentalReadiumApi::class)
@Composable
internal fun EpubTools(
    publication: Publication,
    navigator: EpubNavigatorFragment,
    appearance: Appearance,
    onAppearance: (Appearance) -> Unit,
) {
    var chaptersOpen by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        TextButton(onClick = { chaptersOpen = true }) { Text("Chapters") }
        AppearanceButton(appearance, onAppearance, showFontSize = publication.metadata.presentation.layout != EpubLayout.FIXED)
    }
    if (chaptersOpen) {
        val close = { chaptersOpen = false }
        val entries = remember(publication) {
            buildList<Pair<Link, Int>> {
                fun append(links: List<Link>, depth: Int) {
                    for (link in links) {
                        add(link to depth)
                        append(link.children, depth + 1)
                    }
                }
                append(publication.tableOfContents.ifEmpty { publication.readingOrder }, 0)
            }
        }
        AlertDialog(onDismissRequest = close, title = { Text("Chapters") }, text = {
            LazyColumn {
                items(entries.size) { index ->
                    val (link, depth) = entries[index]
                    Text(link.title ?: "Section ${index + 1}", Modifier.fillMaxWidth()
                        .clickable { navigator.go(link); close() }
                        .padding(start = (depth.coerceAtMost(5) * 12).dp, top = 12.dp, bottom = 12.dp))
                }
            }
        }, confirmButton = { TextButton(onClick = close) { Text("Close") } })
    }
}


/** Install into the current document on first use, including after a chapter change. */
private suspend fun speechScript(script: String, call: String, evaluate: suspend (String) -> String?): String? {
    val value = evaluate("window.bookreaderSpeech ? bookreaderSpeech.$call : 'install'")
    return if (value == "\"install\"") evaluate("window.bookreaderSpeech = $script; bookreaderSpeech.$call") else value
}

@OptIn(ExperimentalReadiumApi::class)
internal suspend fun EpubNavigatorFragment.followSentence(
    script: String,
    passage: Locator,
    offset: Int,
    session: Long,
    align: Boolean,
) {
    val visible = passage.href == currentLocator.value.href
    val args = org.json.JSONArray().put(passage.locations["cssSelector"]).put(passage.text.highlight)
        .put(passage.text.before.orEmpty()).put(offset).put(session).put(visible).put(align)
        .put(settings.value.scroll).put(overflow.value.readingProgression == ReadingProgression.RTL)
    val call = "follow.apply(null,$args)"
    val result = if (visible) {
        speechScript(script, call, ::evaluateJavascript)
    } else {
        // Readium retains nearby chapters while the user browses. Track the spoken page there too.
        val path = "/" + android.net.Uri.decode(passage.href.toString()).trimStart('/')
        val host = view as? ViewGroup ?: return
        val web = host.descendants.filterIsInstance<WebView>().firstOrNull {
            android.net.Uri.parse(it.url.orEmpty()).path?.endsWith(path) == true
        } ?: return
        speechScript(script, call, web::evaluateSpeechJavascript)
    }
    val progression = result?.toDoubleOrNull()?.takeIf { it in 0.0..1.0 } ?: return
    go(passage.copy(text = Locator.Text(), locations = Locator.Locations(progression = progression)), animated = false)
}

private suspend fun WebView.evaluateSpeechJavascript(script: String): String? =
    suspendCancellableCoroutine { continuation ->
        evaluateJavascript(script) { if (continuation.isActive) continuation.resume(it) }
    }

@OptIn(ExperimentalReadiumApi::class)
internal suspend fun EpubNavigatorFragment.sentenceAt(publication: Publication, script: String, x: Float, y: Float): Locator? {
    var page = currentLocator.value
    val raw = if (publication.metadata.presentation.layout != EpubLayout.FIXED) {
        speechScript(script, "hit($x / devicePixelRatio, $y / devicePixelRatio)", ::evaluateJavascript)
    } else {
        // The fixed-layout navigator supplies tap coordinates in its unscaled page layout.
        val host = view as? ViewGroup ?: return null
        val origin = IntArray(2).also(host::getLocationOnScreen)
        val loc = IntArray(2)
        val web = host.descendants.filterIsInstance<WebView>().firstOrNull {
            it.getLocationOnScreen(loc)
            it.isShown && x + origin[0] - loc[0] in 0f..it.width.toFloat() &&
                y + origin[1] - loc[1] in 0f..it.height.toFloat()
        } ?: return null
        val path = android.net.Uri.parse(web.url ?: return null).path.orEmpty()
        val link = publication.readingOrder.firstOrNull {
            path.endsWith("/" + android.net.Uri.decode(it.url().toString()).trimStart('/'))
        } ?: return null
        page = publication.locatorFromLink(link) ?: return null
        val localX = (x + origin[0] - loc[0]) / web.width
        val localY = (y + origin[1] - loc[1]) / web.height
        speechScript(script, "hit($localX * visualViewport.width, $localY * visualViewport.height)", web::evaluateSpeechJavascript)
    }?.takeIf { it.startsWith("{") } ?: return null
    val hit = org.json.JSONObject(raw)
    val block = page.copy(locations = Locator.Locations(otherLocations = mapOf("cssSelector" to hit.getString("selector"))))
    val language = hit.optString("language").takeUnless { it.isBlank() || it == "null" } ?: publication.metadata.languages.firstOrNull()
    return SpeechPassage.sentenceAt(block, hit.getString("text"), hit.getInt("offset"), language)
}
