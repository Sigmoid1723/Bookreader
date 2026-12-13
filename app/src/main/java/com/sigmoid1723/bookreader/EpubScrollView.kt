package com.sigmoid1723.bookreader

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.webkit.WebMessage
import android.webkit.WebMessagePort
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.BufferedInputStream
import java.io.InputStream
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.readium.r2.navigator.preferences.Theme
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.InternalReadiumApi
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.epub.EpubLayout
import org.readium.r2.shared.publication.presentation.presentation
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.data.asInputStream
import org.readium.r2.shared.util.http.HttpHeaders

@OptIn(ExperimentalReadiumApi::class)
@SuppressLint("SetJavaScriptEnabled")
internal class EpubScrollView(
    context: Context,
    private val publication: Publication,
    private val navigation: BookNavigation,
    initial: Locator?,
    private val speechScript: String,
    appearance: Appearance,
    private val onTap: (Locator?, Long?) -> Unit,
    private val onReady: () -> Unit,
    private val onUserScroll: () -> Unit = {},
    private val onInternalLink: (Locator?) -> Unit = {},
) : WebView(context) {
    private companion object {
        const val ORIGIN = "https://bookreader.invalid"
        const val READER = "$ORIGIN/reader"
        const val BOOK_PATH = "/book/"
        const val BOOK_POLICY = "default-src 'none'; style-src 'self' 'unsafe-inline'; " +
            "img-src 'self' data:; font-src 'self' data:; media-src 'self' data:; form-action 'none'"
    }

    private val spine = publication.readingOrder
    val fixedLayout = publication.metadata.presentation.layout == EpubLayout.FIXED
    private val initialPage = indexOf(initial?.href).coerceAtLeast(0)
    private val position = MutableStateFlow(initial?.takeIf { indexOf(it.href) >= 0 } ?: locatorAt(initialPage))
    val currentLocator = position.asStateFlow()
    private var channel: WebMessagePort? = null
    private var pendingDestination = destination(initialPage, initial)
    private var pageStyle = pageStyle(appearance)
    private var listening = false
    private var pendingSpeech: Any = JSONObject.NULL
    private var pendingHighlights: JSONArray = JSONArray()
    private val document = """<!doctype html>
        <html lang="en"><head><meta charset="utf-8">
        <meta name="viewport" content="width=device-width, initial-scale=1">
        <style>
            html { background: #fff; overflow-anchor: none; overflow-x: hidden; touch-action: pan-y; }
            body { margin: 0; }
            section { position: relative; overflow: hidden; }
            .fixed section + section { margin-top: 8px; }
            iframe { position: absolute; top: 0; left: 0; transform-origin: top left; border: 0; }
            .user-highlights, .speech, .search-match { position: absolute; inset: 0; pointer-events: none; }
            .user-highlights > div {
                position: absolute;
                box-sizing: content-box;
                background: transparent;
                padding: 0 2px;
                margin: -1px 0 0 -2px;
                border: 0 solid var(--br-line);
                border-top-width: 1px;
                border-bottom-width: 1px;
                border-radius: 0;
            }
            .user-highlights > div.br-hl-start {
                border-left: 2.5px solid var(--br-ink);
                margin-left: -4.5px;
                border-top-left-radius: 4px;
                border-bottom-left-radius: 4px;
            }
            .user-highlights > div.br-hl-end {
                border-right: 1.5px solid var(--br-cap);
                border-top-right-radius: 4px;
                border-bottom-right-radius: 4px;
            }
            .user-highlights > div.br-hl-note.br-hl-end::after {
                content: "";
                position: absolute;
                top: -3px;
                right: -3px;
                width: 6px;
                height: 6px;
                background: var(--br-ink);
                border: 1px solid var(--br-page);
                border-radius: 1px;
                transform: rotate(45deg);
                box-sizing: border-box;
                pointer-events: none;
            }
            .speech > div, .search-match > div { position: absolute; background: var(--speech-color); }
        </style>
        <script defer src="/speech.js"></script><script defer src="/reader.js"></script>
        </head><body></body></html>
    """.trimIndent()

    init {
        settings.javaScriptEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse =
                serve(request)

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                request.isForMainFrame || bookHref(request.url) == null

            override fun onPageFinished(view: WebView, url: String) {
                if (url != READER || channel != null) return
                val ports = createWebMessageChannel()
                channel = ports[0].apply {
                    setWebMessageCallback(object : WebMessagePort.WebMessageCallback() {
                        override fun onMessage(port: WebMessagePort, message: WebMessage) {
                            message.data?.let(::receive)
                        }
                    })
                }
                val config = JSONObject()
                    .put("pages", JSONArray(spine.map { link ->
                        JSONObject().put("url", BOOK_PATH + link.url().toString().trimStart('/'))
                            .put("title", link.title.orEmpty())
                    }))
                    .put("fixed", fixedLayout)
                    .put("style", pageStyle)
                    .put("destination", pendingDestination)
                    .put("listening", listening)
                    .put("speech", pendingSpeech)
                    .put("highlights", pendingHighlights)
                postWebMessage(WebMessage(config.toString(), arrayOf(ports[1])), Uri.parse(ORIGIN))
            }
        }
    }

    fun open() = loadUrl(READER)

    fun go(link: Link) {
        publication.locatorFromLink(link)?.let(::go)
    }

    fun go(locator: Locator) {
        val index = indexOf(locator.href)
        if (index >= 0) go(index, destination(index, locator))
    }

    private fun go(index: Int, target: JSONObject) {
        position.value = locatorAt(index)
        pendingDestination = target
        send("go", pendingDestination)
    }

    fun showSearch(active: Boolean, locator: Locator?) {
        val value = JSONObject().put("active", active)
        locator?.let { value.put("match", destination(indexOf(it.href), it)) }
        send("search", value)
    }

    fun setHighlights(highlights: List<Highlight>, pageTheme: Theme) {
        val darkPage = pageTheme == Theme.DARK
        val pageColor = "#%06x".format(pageTheme.backgroundColor and 0xffffff)
        val array = JSONArray()
        for (item in highlights) {
            val loc = runCatching { Locator.fromJSON(JSONObject(item.locator)) }.getOrNull() ?: continue
            val pageIndex = indexOf(loc.href)
            if (pageIndex < 0) continue
            val color = HighlightColor.fromName(item.color)
            val entry = JSONObject()
                .put("id", item.id)
                .put("page", pageIndex)
                .put("selector", loc.locations["cssSelector"])
                .put("start", loc.locations["highlightStart"])
                .put("length", loc.locations["highlightLength"])
                .put("bodyQuote", loc.locations["highlightBodyQuote"])
                .put("occurrence", loc.locations["highlightOccurrence"])
                .put("quote", loc.text.highlight ?: item.quote)
                .put("before", loc.text.before.orEmpty())
                .put("after", loc.text.after.orEmpty())
                .put("inkColor", color.inkCss(darkPage))
                .put("lineColor", color.lineCss(darkPage))
                .put("capColor", color.capCss(darkPage))
                .put("pageColor", pageColor)
                .put("hasNote", item.note.isNotBlank())
            array.put(entry)
        }
        pendingHighlights = array
        send("highlights", array)
    }

    fun readSelectionAnchor(callback: (JSONObject?) -> Unit) {
        evaluateJavascript("window.bookreaderSelectionAnchor ? window.bookreaderSelectionAnchor() : ''") { raw ->
            val decoded = TextLookup.decodeJsString(raw)
            val json = if (decoded.startsWith("{")) runCatching { JSONObject(decoded) }.getOrNull() else null
            callback(json)
        }
    }

    fun locatorForPageIndex(index: Int): Locator? = locatorAt(index)

    fun follow(
        passage: Locator?,
        offset: Int,
        align: Boolean,
        color: Int,
        follow: Boolean = true,
        animate: Boolean = false,
        topInsetPx: Int = 0,
        bottomInsetPx: Int = 0,
    ) {
        if (passage == null && pendingSpeech == JSONObject.NULL) return
        val density = resources.displayMetrics.density.coerceAtLeast(1f)
        pendingSpeech = passage?.let {
            JSONObject().put("page", indexOf(it.href))
                .put("selector", it.locations["cssSelector"])
                .put("quote", it.text.highlight)
                .put("before", it.text.before.orEmpty())
                .put("offset", offset)
                .put("align", align)
                .put("follow", follow)
                .put("animate", animate)
                .put("topInset", topInsetPx / density)
                .put("bottomInset", bottomInsetPx / density)
                .put("color", "rgba(${Color.red(color)}, ${Color.green(color)}, " +
                    "${Color.blue(color)}, ${SPEECH_HIGHLIGHT_ALPHA / 255f})")
        } ?: JSONObject.NULL
        send("speech", pendingSpeech)
    }

    fun setListening(active: Boolean) {
        listening = active
        send("listening", active)
    }

    fun cancelAutoScroll() {
        send("cancelScroll", JSONObject.NULL)
    }

    fun setAppearance(appearance: Appearance) {
        val style = pageStyle(appearance)
        if (style.toString() == pageStyle.toString()) return
        pageStyle = style
        send("style", style)
    }

    suspend fun visiblePassage(bookmark: Boolean = false): Locator? {
        if (fixedLayout) return position.value
        val raw = evaluateSpeechJavascript("window.bookreaderPosition?.($bookmark)")
        val message = raw?.takeIf { it.startsWith("{") }?.let(::JSONObject) ?: return position.value
        return locatorFromPosition(message) ?: position.value
    }

    suspend fun isSpeechVisible(): Boolean = evaluateSpeechJavascript("window.bookreaderSpeechVisible?.()") == "true"

    suspend fun isPassageVisible(passage: Locator, offset: Int = 0): Boolean {
        val index = indexOf(passage.href)
        if (index < 0) return false
        if (fixedLayout) {
            return currentLocator.value?.href?.removeFragment()
                ?.isEquivalent(passage.href.removeFragment()) == true
        }
        val highlight = passage.text.highlight
        val clampedOffset = if (highlight.isNullOrEmpty()) 0 else offset.coerceIn(0, (highlight.length - 1).coerceAtLeast(0))
        val payload = JSONObject()
            .put("page", index)
            .put("selector", passage.locations["cssSelector"])
            .put("quote", highlight)
            .put("before", passage.text.before.orEmpty())
            .put("offset", clampedOffset)
        return evaluateSpeechJavascript("window.bookreaderLocatorVisible?.($payload)") == "true"
    }

    fun readSelectedText(callback: (String) -> Unit) {
        evaluateJavascript("window.bookreaderSelectedText ? window.bookreaderSelectedText() : ''") { raw ->
            callback(TextLookup.decodeJsString(raw))
        }
    }

    fun clearTextSelection() {
        evaluateJavascript("window.bookreaderClearSelection?.()", null)
    }

    fun release() {
        channel?.close()
        channel = null
        stopLoading()
        destroy()
    }

    private fun send(type: String, value: Any) {
        channel?.postMessage(WebMessage(JSONObject().put("type", type).put("value", value).toString()))
    }

    private fun receive(data: String) {
        val message = runCatching { JSONObject(data) }.getOrNull() ?: return
        val page = message.optInt("page", -1)
        when (message.optString("type")) {
            "ready" -> onReady()
            "position" -> locatorFromPosition(message)?.let { position.value = it }
            "tap" -> {
                val highlightId = if (message.has("highlightId") && !message.isNull("highlightId")) {
                    message.optLong("highlightId", -1L).takeIf { it > 0L }
                } else null
                onTap(
                    message.optJSONObject("hit")?.let { hit ->
                        locatorAt(page)?.let { sentenceAtHit(publication, it, hit) }
                    },
                    highlightId,
                )
            }
            "link" -> openLink(
                Uri.parse(message.optString("href")),
                message.optJSONObject("origin")?.let(::locatorFromPosition) ?: position.value,
            )
            "userScroll" -> onUserScroll()
        }
    }

    private fun openLink(uri: Uri, origin: Locator?) {
        val index = indexOf(bookHref(uri))
        if (index >= 0) {
            val currentHref = (origin ?: position.value)?.href
            val targetHref = spine.getOrNull(index)?.url()
            val sameResource = currentHref != null && targetHref != null &&
                currentHref.removeFragment().isEquivalent(targetHref.removeFragment())
            if (!sameResource || !uri.fragment.isNullOrEmpty()) {
                onInternalLink(origin)
            }
            onUserScroll()
            go(index, JSONObject().put("page", index).put("fragment", uri.fragment))
        } else if (uri.scheme in listOf("https", "http") && uri.host != Uri.parse(ORIGIN).host) {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
            } catch (_: ActivityNotFoundException) {
                // The reading view has no browser for external links.
            }
        }
    }

    private fun indexOf(href: Url?): Int = navigation.indexOf(href)

    private fun locatorAt(index: Int): Locator? =
        spine.getOrNull(index)?.let(publication::locatorFromLink)?.let { locator ->
            val progress = (index + if (fixedLayout) 1.0 else 0.0) / spine.size
            locator.copy(locations = locator.locations.copy(totalProgression = progress))
        }

    private fun locatorFromPosition(message: JSONObject): Locator? {
        val index = message.optInt("page", -1)
        val base = locatorAt(index) ?: return null
        if (fixedLayout) return base
        val progression = message.optDouble("progression", 0.0).coerceIn(0.0, 1.0)
        val anchor = message.optJSONObject("anchor")
        val attributes = buildMap {
            anchor?.optString("selector")?.takeIf(String::isNotEmpty)?.let { put("cssSelector", it) }
            if (anchor?.has("offset") == true) put("bookmarkOffset", anchor.getInt("offset"))
            put("scrollOffset", message.optDouble("offset", 0.0))
            put("scrollWidth", message.optDouble("width", 0.0))
            put("scrollFont", message.optInt("font", 0))
            message.optString("family").takeIf(String::isNotEmpty)?.let { put("scrollFontFamily", it) }
            if (message.has("lineHeight") && !message.isNull("lineHeight")) {
                put("scrollLineHeight", message.optDouble("lineHeight"))
            }
            if (message.has("marginPx") && !message.isNull("marginPx")) {
                put("scrollMarginPx", message.optInt("marginPx"))
            }
        }
        return base.copy(
            locations = base.locations.copy(
                fragments = listOfNotNull(message.optString("fragment").takeIf(String::isNotEmpty)),
                progression = progression,
                totalProgression = if (message.optBoolean("atEnd")) 1.0 else (index + progression) / spine.size,
                otherLocations = attributes,
            ),
            text = anchor?.let {
                Locator.Text(
                    before = it.optString("before"),
                    highlight = it.optString("highlight"),
                    after = it.optString("after"),
                )
            } ?: Locator.Text(),
        )
    }

    private fun destination(index: Int, locator: Locator?) = JSONObject()
        .put("page", index)
        .put("fragment", locator?.locations?.fragments?.firstOrNull())
        .put("progression", locator?.locations?.progression)
        .put("selector", locator?.locations?.get("cssSelector"))
        .put("bookmarkOffset", locator?.locations?.get("bookmarkOffset"))
        .put("highlightStart", locator?.locations?.get("highlightStart"))
        .put("highlightLength", locator?.locations?.get("highlightLength"))
        .put("highlightBodyQuote", locator?.locations?.get("highlightBodyQuote"))
        .put("highlightOccurrence", locator?.locations?.get("highlightOccurrence"))
        .put("occurrence", locator?.locations?.get("searchOccurrence"))
        .put("quote", locator?.text?.highlight)
        .put("before", locator?.text?.before)
        .put("after", locator?.text?.after)
        .put("offset", locator?.locations?.get("scrollOffset"))
        .put("width", locator?.locations?.get("scrollWidth"))
        .put("font", locator?.locations?.get("scrollFont"))
        .put("family", locator?.locations?.get("scrollFontFamily"))
        .put("lineHeight", locator?.locations?.get("scrollLineHeight"))
        .put("marginPx", locator?.locations?.get("scrollMarginPx"))

    private fun pageStyle(appearance: Appearance): JSONObject {
        val theme = appearance.pageTheme(resources.configuration, fixedLayout)
        val customFont = appearance.activeCustomFont(context)
        fun cssColor(color: Int) = "#%06x".format(color and 0xffffff)
        return JSONObject().put("size", appearance.percent)
            .put("family", customFont?.cssFamily ?: appearance.font.cssFamily)
            .put("fontUrl", customFont?.scrollPath ?: appearance.font.asset?.let { "/$it" })
            .put("fontFallback", if (customFont != null) "serif" else appearance.font.fallback)
            .put("lineHeight", appearance.lineSpacing.cssLineHeight)
            .put("marginPx", appearance.pageMargins.scrollPaddingPx)
            .put("background", cssColor(theme.backgroundColor))
            .put("foreground", cssColor(theme.contentColor))
            .put("sepia", theme == Theme.SEPIA)
    }

    private fun bookHref(uri: Uri): Url? {
        if (uri.scheme != "https" || uri.host != "bookreader.invalid" || uri.port != -1) return null
        val path = uri.path?.takeIf { it.startsWith(BOOK_PATH) } ?: return null
        return Url.fromDecodedPath(path.removePrefix(BOOK_PATH))
    }

    @OptIn(InternalReadiumApi::class)
    private fun serve(request: WebResourceRequest): WebResourceResponse {
        val uri = request.url
        when (uri.toString()) {
            READER -> return response("text/html", document.byteInputStream(), "UTF-8")
            "$ORIGIN/speech.js" -> return response("application/javascript", speechScript.byteInputStream(), "UTF-8")
            "$ORIGIN/reader.js" -> return response("application/javascript", resources.openRawResource(R.raw.epub_scroll), "UTF-8")
        }
        val fontAsset = ReadingFont.entries.firstNotNullOfOrNull { font ->
            font.asset?.takeIf { uri.toString() == "$ORIGIN/$it" }
        }
        if (fontAsset != null) return response("font/ttf", context.assets.open(fontAsset))
        val customFontPath = uri.path?.takeIf { it.startsWith(CustomFonts.SCROLL_PREFIX) }
        if (customFontPath != null) {
            val fileName = customFontPath.removePrefix(CustomFonts.SCROLL_PREFIX)
            val fontFile = CustomFonts.fileForName(context, fileName)
            if (fontFile != null) {
                val mime = if (fileName.endsWith(".otf", ignoreCase = true)) "font/otf" else "font/ttf"
                return response(mime, BufferedInputStream(fontFile.inputStream()))
            }
            return WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), "".byteInputStream())
        }
        val href = bookHref(uri)
        val type = href?.let { publication.linkWithHref(it)?.mediaType }?.toString()
            ?: android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(uri.path.orEmpty().substringAfterLast('.').lowercase())
        val resource = href?.let(publication::get)
            ?: return WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), "".byteInputStream())
        val mime = type ?: "application/octet-stream"
        val range = HttpHeaders(request.requestHeaders).range
        if (range != null && (mime.startsWith("audio/") || mime.startsWith("video/"))) {
            val length = runBlocking { resource.length().getOrNull() } ?: 0
            val start = range.start
            val end = minOf(range.end ?: (length - 1), length - 1)
            if (start < 0 || start > end) {
                resource.close()
                return WebResourceResponse(mime, null, 416, "Range Not Satisfiable",
                    mapOf("Content-Range" to "bytes */$length"), "".byteInputStream())
            }
            return WebResourceResponse(mime, null, 206, "Partial Content",
                mapOf("Accept-Ranges" to "bytes", "Content-Range" to "bytes $start-$end/$length",
                    "Content-Length" to (end - start + 1).toString(), "Content-Security-Policy" to BOOK_POLICY),
                BufferedInputStream(resource.asInputStream(start..end)),
            )
        }
        return response(mime, BufferedInputStream(resource.asInputStream()), policy = BOOK_POLICY)
    }

    private fun response(type: String, body: InputStream, encoding: String? = null, policy: String? = null) =
        WebResourceResponse(type, encoding, 200, "OK", buildMap {
            put("Cache-Control", "no-store")
            if (policy != null) put("Content-Security-Policy", policy)
        }, body)
}
