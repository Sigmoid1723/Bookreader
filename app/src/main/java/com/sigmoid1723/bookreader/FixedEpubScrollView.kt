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
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.InternalReadiumApi
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.data.asInputStream
import org.readium.r2.shared.util.http.HttpHeaders

@OptIn(ExperimentalReadiumApi::class)
@SuppressLint("SetJavaScriptEnabled")
internal class FixedEpubScrollView(
    context: Context,
    private val publication: Publication,
    initial: Locator?,
    private val speechScript: String,
    private val onTap: (Locator?) -> Unit,
    private val onReady: () -> Unit,
) : WebView(context) {
    private companion object {
        const val ORIGIN = "https://bookreader.invalid"
        const val READER = "$ORIGIN/reader"
        const val BOOK_PATH = "/book/"
        const val BOOK_POLICY = "default-src 'none'; style-src 'self' 'unsafe-inline'; " +
            "img-src 'self' data:; font-src 'self' data:; media-src 'self' data:; form-action 'none'"
    }

    private val spine = publication.readingOrder
    private val initialPage = indexOf(initial?.href).coerceAtLeast(0)
    private val position = MutableStateFlow(locatorAt(initialPage))
    val currentLocator = position.asStateFlow()
    private var channel: WebMessagePort? = null
    private var pendingDestination = destination(initialPage, initial?.locations?.fragments?.firstOrNull())
    private var pendingSpeech: Any = JSONObject.NULL
    private val document = """<!doctype html>
        <html lang="en"><head><meta charset="utf-8">
        <meta name="viewport" content="width=device-width, initial-scale=1">
        <style>
            html { background: #fff; overflow-anchor: none; }
            body { margin: 0; }
            section { position: relative; overflow: hidden; }
            section + section { margin-top: 8px; }
            iframe { position: absolute; top: 0; left: 0; transform-origin: top left; border: 0; }
            .speech { position: absolute; inset: 0; pointer-events: none; }
            .speech > div { position: absolute; background: var(--speech-color); }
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
                    .put("destination", pendingDestination)
                    .put("speech", pendingSpeech)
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
        if (index >= 0) go(index, locator.locations.fragments.firstOrNull())
    }

    private fun go(index: Int, fragment: String?) {
        position.value = locatorAt(index)
        pendingDestination = destination(index, fragment)
        send("go", pendingDestination)
    }

    fun decorate(passage: Locator?, color: Int) {
        pendingSpeech = passage?.let {
            JSONObject().put("page", indexOf(it.href))
                .put("selector", it.locations["cssSelector"])
                .put("quote", it.text.highlight)
                .put("before", it.text.before.orEmpty())
                .put("color", "rgba(${Color.red(color)}, ${Color.green(color)}, " +
                    "${Color.blue(color)}, ${SPEECH_HIGHLIGHT_ALPHA / 255f})")
        } ?: JSONObject.NULL
        send("speech", pendingSpeech)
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
            "position" -> if (page in spine.indices) position.value = locatorAt(page)
            "tap" -> onTap(locatorAt(page)?.let { locator ->
                sentenceAtHit(publication, locator, message.optJSONObject("hit"))
            })
            "link" -> openLink(Uri.parse(message.optString("href")))
        }
    }

    private fun openLink(uri: Uri) {
        val index = indexOf(bookHref(uri))
        if (index >= 0) {
            go(index, uri.fragment)
        } else if (uri.scheme in listOf("https", "http") && uri.host != Uri.parse(ORIGIN).host) {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
            } catch (_: ActivityNotFoundException) {
                // The reading view has no browser for external links.
            }
        }
    }

    private fun indexOf(href: Url?): Int =
        if (href == null) -1 else spine.indexOfFirst { it.url().removeFragment().isEquivalent(href.removeFragment()) }

    private fun locatorAt(index: Int): Locator? =
        spine.getOrNull(index)?.let(publication::locatorFromLink)?.let { locator ->
            locator.copy(locations = locator.locations.copy(totalProgression = (index + 1.0) / spine.size))
        }

    private fun destination(index: Int, fragment: String?) =
        JSONObject().put("page", index).put("fragment", fragment)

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
            "$ORIGIN/reader.js" -> return response("application/javascript", resources.openRawResource(R.raw.fixed_epub_scroll), "UTF-8")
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
