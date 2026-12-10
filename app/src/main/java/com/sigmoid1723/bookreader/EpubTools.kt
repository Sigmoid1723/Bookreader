package com.sigmoid1723.bookreader

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.ScrollView
import androidx.core.view.descendants
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.viewpager.widget.ViewPager
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import org.json.JSONObject
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.navigator.preferences.ReadingProgression
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.epub.EpubLayout
import org.readium.r2.shared.publication.presentation.presentation

internal fun FragmentManager.disablePagedOverscroll(navigator: EpubNavigatorFragment) {
    // Readium creates new page views as the reader moves through the book.
    registerFragmentLifecycleCallbacks(object : FragmentManager.FragmentLifecycleCallbacks() {
        override fun onFragmentViewCreated(fm: FragmentManager, fragment: Fragment, view: View, state: Bundle?) {
            if (fragment.parentFragment != navigator) return
            (view as? ViewGroup)?.descendants?.forEach { child ->
                if (child is WebView || child is ScrollView) child.overScrollMode = View.OVER_SCROLL_NEVER
            }
        }
    }, true)
}

@OptIn(ExperimentalReadiumApi::class)
internal suspend fun EpubNavigatorFragment.readingProgress(publication: Publication, locator: Locator): Double? {
    val progression = locator.locations.totalProgression
    val readingOrder = publication.readingOrder
    val href = locator.href.removeFragment()
    if (publication.metadata.presentation.layout == EpubLayout.FIXED) {
        // In a two-page spread, Readium's locator can point to either side.
        val pager = view?.findViewById<ViewPager>(org.readium.r2.navigator.R.id.resourcePager)
        if (pager != null && pager.currentItem == (pager.adapter?.count ?: 0) - 1) return 1.0
        val index = readingOrder.indexOfFirst { it.url().removeFragment().isEquivalent(href) }
        return if (index >= 0) (index + 1.0) / readingOrder.size else progression
    }
    if (readingOrder.lastOrNull()?.url()?.removeFragment()?.isEquivalent(href) != true) return progression

    // A locator measures from the start of the viewport. Check whether this viewport contains the end.
    val rtl = overflow.value.readingProgression == ReadingProgression.RTL
    val atEnd = evaluateJavascript("""(() => {
        const scroller = document.scrollingElement;
        if (!scroller || !innerWidth) return false;
        if (${settings.value.scroll} && scroller.scrollHeight > innerHeight)
            return scrollY + innerHeight + 1 >= scroller.scrollHeight;
        const last = Math.max(0, Math.round(scroller.scrollWidth / innerWidth) - 1);
        const offset = Math.round(scrollX / innerWidth);
        const fromRight = scrollX < 0 || getComputedStyle(scroller).direction === "rtl";
        const index = fromRight ? last + offset : offset;
        return index === ($rtl ? 0 : last);
    })()""") == "true"
    return if (atEnd) 1.0 else progression
}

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
internal suspend fun EpubNavigatorFragment.readingAnchor(
    script: String,
    page: Locator = currentLocator.value,
): Locator {
    val fallback = visiblePassage(page)
    val selector = fallback.locations["cssSelector"] as? String ?: return fallback
    val raw = speechScript(script, "anchor(${org.json.JSONObject.quote(selector)})", ::evaluateJavascript)
        ?.takeIf { it.startsWith("{") } ?: return fallback
    if (currentLocator.value.href != page.href) return fallback
    val quote = org.json.JSONObject(raw)
    return fallback.copy(text = Locator.Text(
        before = quote.getString("before"),
        highlight = quote.getString("highlight"),
        after = quote.getString("after"),
    ))
}

/** Install into the current document on first use, including after a chapter change. */
private suspend fun speechScript(script: String, call: String, evaluate: suspend (String) -> String?): String? {
    val value = evaluate("window.bookreaderSpeech ? bookreaderSpeech.$call : 'install'")
    return if (value == "\"install\"") {
        evaluate("window.bookreaderSpeech = ($script)(window, document); bookreaderSpeech.$call")
    } else value
}

@OptIn(ExperimentalReadiumApi::class)
internal suspend fun EpubNavigatorFragment.bookmarkAnchor(script: String): Locator {
    val page = currentLocator.value
    val visible = visiblePassage(page)
    val selector = JSONObject.quote(visible.locations["cssSelector"] as? String)
    val raw = speechScript(script, "visibleAnchor(0, window.innerHeight, true, $selector)", ::evaluateJavascript)
        ?.takeIf { it.startsWith("{") } ?: return visible
    if (currentLocator.value != page) return page
    val anchor = JSONObject(raw)
    return page.copy(
        locations = page.locations.copy(otherLocations = page.locations.otherLocations + mapOf(
            "cssSelector" to anchor.getString("selector"),
            "bookmarkOffset" to anchor.getInt("offset"),
        )),
        text = Locator.Text(highlight = anchor.getString("highlight")),
    )
}

@OptIn(ExperimentalReadiumApi::class)
internal suspend fun EpubNavigatorFragment.goToBookmark(script: String, bookmark: Locator) {
    val selector = bookmark.locations["cssSelector"] as? String
    val offset = bookmark.locations["bookmarkOffset"] as? Number
    if (selector == null || offset == null) {
        go(bookmark, animated = false)
        return
    }
    val fallback = bookmark.copy(
        locations = Locator.Locations(progression = bookmark.locations.progression),
        text = Locator.Text(),
    )
    if (currentLocator.value.href.removeFragment() != bookmark.href.removeFragment()) go(fallback, animated = false)
    val path = JSONObject.quote("/" + android.net.Uri.decode(bookmark.href.removeFragment().toString()).trimStart('/'))
    val rtl = overflow.value.readingProgression == ReadingProgression.RTL
    val call = "bookmarkPage(${JSONObject.quote(selector)}, ${offset.toInt()}, $rtl)"
    val progression = withTimeoutOrNull(2500) {
        var result: Double? = null
        while (result == null) {
            if (evaluateJavascript("decodeURI(location.pathname).endsWith($path) && document.fonts.status === 'loaded'") == "true") {
                result = speechScript(script, call, ::evaluateJavascript)?.toDoubleOrNull()
            }
            if (result == null) delay(32)
        }
        result
    }
    go(fallback.copy(locations = Locator.Locations(progression = progression ?: bookmark.locations.progression)),
        animated = false)
}

@OptIn(ExperimentalReadiumApi::class)
internal suspend fun EpubNavigatorFragment.goToHighlight(script: String, highlight: Locator) {
    val fallback = highlight.copy(
        locations = Locator.Locations(progression = highlight.locations.progression),
        text = Locator.Text(),
    )
    if (currentLocator.value.href.removeFragment() != highlight.href.removeFragment()) {
        go(fallback, animated = false)
    }
    val payload = JSONObject()
        .put("selector", highlight.locations["cssSelector"])
        .put("start", highlight.locations["highlightStart"])
        .put("length", highlight.locations["highlightLength"])
        .put("bodyQuote", highlight.locations["highlightBodyQuote"])
        .put("occurrence", highlight.locations["highlightOccurrence"])
        .put("quote", highlight.text.highlight)
        .put("before", highlight.text.before)
        .put("after", highlight.text.after)
    val path = JSONObject.quote("/" + android.net.Uri.decode(highlight.href.removeFragment().toString()).trimStart('/'))
    val rtl = overflow.value.readingProgression == ReadingProgression.RTL
    val call = "highlightPage($payload, $rtl)"
    val progression = withTimeoutOrNull(2500) {
        var result: Double? = null
        while (result == null) {
            if (evaluateJavascript("decodeURI(location.pathname).endsWith($path) && document.fonts.status === 'loaded'") == "true") {
                result = speechScript(script, call, ::evaluateJavascript)?.toDoubleOrNull()
            }
            if (result == null) delay(32)
        }
        result
    }
    go(
        fallback.copy(locations = Locator.Locations(progression = progression ?: highlight.locations.progression)),
        animated = false,
    )
}

internal suspend fun WebView.readSelectionAnchor(script: String): JSONObject? {
    val raw = speechScript(script, "selectionAnchor()", ::evaluateSpeechJavascript)
    val trimmed = raw?.takeIf { it.startsWith("{") } ?: return null
    return runCatching { JSONObject(trimmed) }.getOrNull()
}

@OptIn(ExperimentalReadiumApi::class)
internal suspend fun EpubNavigatorFragment.goToSearchMatch(
    script: String, match: Locator, isSelected: () -> Boolean,
): Locator? {
    if (currentLocator.value.href != match.href) go(match, animated = false)
    val target = org.json.JSONObject().put("quote", match.text.highlight).put("before", match.text.before)
        .put("after", match.text.after).put("occurrence", match.locations["searchOccurrence"])
    val rtl = overflow.value.readingProgression == ReadingProgression.RTL
    val path = org.json.JSONObject.quote("/" + android.net.Uri.decode(match.href.toString()).trimStart('/'))
    val page = kotlinx.coroutines.withTimeoutOrNull(2500) {
        var result: org.json.JSONObject? = null
        while (result == null) {
            if (evaluateJavascript("decodeURI(location.pathname).endsWith($path)") == "true") {
                result = speechScript(script, "searchPage($target,$rtl)", ::evaluateJavascript)
                    ?.takeIf { it.startsWith("{") }?.let { org.json.JSONObject(it) }
            }
            if (result == null) kotlinx.coroutines.delay(32)
        }
        result
    }
    if (!isSelected()) return null
    if (page == null) {
        go(match, animated = false)
        return match
    }
    go(match.copy(locations = Locator.Locations(progression = page.getDouble("progression")),
        text = Locator.Text()), animated = false)
    val text = page.getJSONObject("text")
    return match.copyWithLocations(otherLocations = match.locations.otherLocations +
        ("cssSelector" to page.getString("selector"))).copy(text = Locator.Text(
        before = text.getString("before"),
        highlight = text.getString("highlight"),
        after = text.getString("after"),
    ))
}

@OptIn(ExperimentalReadiumApi::class)
internal suspend fun EpubNavigatorFragment.followSentence(
    script: String,
    passage: Locator,
    offset: Int,
    session: Long,
    align: Boolean,
    canTurnPage: () -> Boolean,
    onNavigate: (Locator) -> Unit = {},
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
    if (canTurnPage()) {
        val target = passage.copy(text = Locator.Text(), locations = Locator.Locations(progression = progression))
        onNavigate(target)
        go(target, animated = false)
    }
}

@OptIn(ExperimentalReadiumApi::class)
internal suspend fun EpubNavigatorFragment.isSpeechVisible(script: String, passage: Locator, offset: Int): Boolean {
    val current = currentLocator.value
    if (!current.href.removeFragment().isEquivalent(passage.href.removeFragment())) return false
    val highlight = passage.text.highlight
    if (highlight.isNullOrEmpty()) {
        val currentProg = current.locations.progression
        val savedProg = passage.locations.progression
        return currentProg == null || savedProg == null || kotlin.math.abs(currentProg - savedProg) < 0.03
    }
    val clampedOffset = offset.coerceIn(0, (highlight.length - 1).coerceAtLeast(0))
    val args = org.json.JSONArray().put(passage.locations["cssSelector"]).put(highlight)
        .put(passage.text.before.orEmpty()).put(clampedOffset)
    return speechScript(script, "wordVisible.apply(null,$args)", ::evaluateJavascript) == "true"
}

internal suspend fun WebView.evaluateSpeechJavascript(script: String): String? =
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
    return sentenceAtHit(publication, page, org.json.JSONObject(raw))
}

internal fun sentenceAtHit(publication: Publication, page: Locator, hit: org.json.JSONObject?): Locator? {
    if (hit == null) return null
    val block = page.copy(locations = Locator.Locations(otherLocations = mapOf("cssSelector" to hit.getString("selector"))))
    val language = hit.optString("language").takeUnless { it.isBlank() || it == "null" } ?: publication.metadata.languages.firstOrNull()
    return SpeechPassage.sentenceAt(block, hit.getString("text"), hit.getInt("offset"), language)
}
