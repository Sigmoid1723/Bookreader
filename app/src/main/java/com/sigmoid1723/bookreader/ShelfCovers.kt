package com.sigmoid1723.bookreader

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Typeface
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.LruCache
import android.view.View.MeasureSpec
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile
import kotlin.coroutines.resume
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.epub.EpubLayout
import org.readium.r2.shared.publication.presentation.presentation
import org.readium.r2.shared.util.RelativeUrl

internal class ShelfCovers(private val context: Context, private val library: Library) {
    private val directory = File(context.cacheDir, "shelf-covers-v1")
    private val generation = Mutex()
    private val unavailable = LruCache<String, Boolean>(64)
    private val memory = object : LruCache<String, Bitmap>(
        if (context.getSystemService(ActivityManager::class.java)?.isLowRamDevice == true) {
            1024 * 1024
        } else {
            4 * 1024 * 1024
        }
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    fun memoryCover(book: Book): Bitmap? = memory.get(book.id)

    suspend fun load(book: Book): Bitmap? = memoryCover(book) ?: withContext(Dispatchers.IO) {
        memoryCover(book)?.let { return@withContext it }
        val cached = File(directory, "${book.id}.png")
        (readCached(cached) ?: generate(book, cached))?.also { memory.put(book.id, it) }
    }

    private val backfill = Mutex()
    private val checked = HashSet<String>()

    suspend fun cacheMissing(books: List<Book>) = withContext(Dispatchers.IO) {
        backfill.withLock {
            for (book in books) {
                currentCoroutineContext().ensureActive()
                if (book.id !in checked && cache(book)) checked.add(book.id)
            }
        }
    }

    suspend fun cache(book: Book): Boolean = withContext(Dispatchers.IO) {
        val cached = File(directory, "${book.id}.png")
        if (cached.isFile) return@withContext true
        generate(book, cached)?.recycle()
        cached.isFile
    }

    private suspend fun generate(book: Book, cached: File): Bitmap? = generation.withLock {
        readCached(cached)?.let { return@withLock it }
        val source = library.file(book)
        if (!source.isFile || unavailable.get(book.id) == true) return@withLock null
        val cover = try {
            when (book.format) {
                "PDF" -> pdfCover(source)
                "TXT" -> textCover(source)
                else -> epubCover(book, library.publicationFile(book))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (cover == null) {
            unavailable.put(book.id, true)
        } else {
            try {
                directory.mkdirs()
                val temp = File.createTempFile("cover-", ".tmp", directory)
                try {
                    val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        Bitmap.CompressFormat.WEBP_LOSSLESS
                    } else {
                        Bitmap.CompressFormat.PNG
                    }
                    if (temp.outputStream().use { cover.compress(format, 80, it) }) {
                        temp.renameTo(cached)
                    }
                } finally {
                    temp.delete()
                }
            } catch (_: IOException) {
                // The preview can still be shown when the disk cache is unavailable.
            }
        }
        cover
    }

    private fun readCached(file: File): Bitmap? =
        if (file.isFile) BitmapFactory.decodeFile(file.path) else null

    private suspend fun epubCover(book: Book, source: File): Bitmap? {
        val publication = library.open(book)
        try {
            ZipFile(source).use { zip ->
                val cover = publication.linkWithRel("cover")
                if (cover?.mediaType?.isBitmap == true) readEmbeddedBitmap(cover, zip)?.let { return it }
                val entries = (publication.readingOrder.asSequence() + publication.resources.asSequence())
                    .mapNotNull { link -> epubPath(link)?.let { it to link } }.toMap()
                val fixed = publication.metadata.presentation.layout == EpubLayout.FIXED
                if (cover?.mediaType?.let { it.isHtml || it.matches("image/svg+xml") } == true) {
                    renderEpubPage(cover, zip, entries, fixed)?.let { return it }
                }
                return publication.readingOrder.firstOrNull()?.let { renderEpubPage(it, zip, entries, fixed) }
            }
        } finally {
            publication.close()
        }
    }

    private fun readEmbeddedBitmap(cover: Link, zip: ZipFile): Bitmap? {
        val entry = epubPath(cover)?.let(zip::getEntry) ?: return null
        val bitmap = try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            zip.getInputStream(entry).use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth < 1 || bounds.outHeight < 1) return null
            val options = BitmapFactory.Options().apply { inSampleSize = 1 }
            while (maxOf(bounds.outWidth, bounds.outHeight) / options.inSampleSize > MAX_EDGE * 2) {
                options.inSampleSize *= 2
            }
            zip.getInputStream(entry).use { BitmapFactory.decodeStream(it, null, options) }
        } catch (_: IOException) {
            null
        } ?: return null
        val scale = minOf(1f, MAX_EDGE.toFloat() / maxOf(bitmap.width, bitmap.height))
        val sized = Bitmap.createScaledBitmap(bitmap,
            (bitmap.width * scale).roundToInt().coerceAtLeast(1),
            (bitmap.height * scale).roundToInt().coerceAtLeast(1), true)
        if (sized !== bitmap) bitmap.recycle()
        return sized
    }

    private fun epubPath(link: Link): String? =
        (link.url() as? RelativeUrl)?.path?.trimStart('/')

    private suspend fun renderEpubPage(
        page: Link,
        zip: ZipFile,
        entries: Map<String, Link>,
        fixed: Boolean,
    ): Bitmap? {
        val relative = page.url() as? RelativeUrl ?: return null
        val url = "$EPUB_ORIGIN/${relative.removeFragment().toString().trimStart('/')}"
        return withContext(Dispatchers.Main) {
            val view = WebView(context)
            try {
                view.settings.apply {
                    allowFileAccess = false
                    allowContentAccess = false
                    blockNetworkLoads = true
                    useWideViewPort = fixed
                    loadWithOverviewMode = fixed
                }
                view.isVerticalScrollBarEnabled = false
                view.isHorizontalScrollBarEnabled = false
                val width = (360 * context.resources.displayMetrics.density).roundToInt()
                val height = width * MAX_EDGE / PREVIEW_WIDTH
                view.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
                view.layout(0, 0, width, height)
                withTimeoutOrNull(6_000) {
                    suspendCancellableCoroutine<Unit> { ready ->
                        view.webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

                            override fun shouldInterceptRequest(
                                view: WebView, request: WebResourceRequest,
                            ): WebResourceResponse = epubResource(request.url, entries, zip)

                            override fun onPageFinished(view: WebView, loaded: String) {
                                if (loaded != url || !ready.isActive) return
                                view.postVisualStateCallback(0, object : WebView.VisualStateCallback() {
                                    override fun onComplete(requestId: Long) {
                                        if (ready.isActive) ready.resume(Unit)
                                    }
                                })
                            }
                        }
                        view.loadUrl(url)
                    }
                } ?: return@withContext null
                Bitmap.createBitmap(PREVIEW_WIDTH, MAX_EDGE, Bitmap.Config.ARGB_8888).apply {
                    eraseColor(Color.WHITE)
                    val canvas = Canvas(this)
                    val scale = PREVIEW_WIDTH.toFloat() / width
                    canvas.scale(scale, scale)
                    view.draw(canvas)
                }
            } finally {
                view.destroy()
            }
        }
    }

    private fun epubResource(uri: Uri, entries: Map<String, Link>, zip: ZipFile): WebResourceResponse {
        if (uri.scheme == "https" && uri.encodedAuthority == "epub.invalid") {
            val path = uri.path?.trimStart('/')
            val type = entries[path]?.mediaType
            if (path != null && type != null) {
                // WebView can finish or cancel while a subresource is still loading.
                try {
                    val entry = zip.getEntry(path)
                    if (entry != null && entry.size in 0..MAX_EPUB_RESOURCE_BYTES) {
                        val bytes = ByteArray(entry.size.toInt())
                        zip.getInputStream(entry).use { input ->
                            DataInputStream(input).readFully(bytes)
                        }
                        return WebResourceResponse("${type.type}/${type.subtype}", type.charset?.name(),
                            bytes.inputStream())
                    }
                } catch (_: IOException) {
                } catch (_: IllegalStateException) {
                }
            }
        }
        return WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), byteArrayOf().inputStream())
    }

    private fun pdfCover(source: File): Bitmap {
        val descriptor = ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY)
        val renderer = try {
            PdfRenderer(descriptor)
        } catch (e: Exception) {
            descriptor.close()
            throw e
        }
        renderer.use {
            it.openPage(0).use { page ->
                val scale = MAX_EDGE.toFloat() / maxOf(page.width, page.height)
                val width = ceil(page.width * scale).toInt().coerceAtLeast(1)
                val height = ceil(page.height * scale).toInt().coerceAtLeast(1)
                return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
                    eraseColor(Color.WHITE)
                    val transform = Matrix().apply { setScale(scale, scale) }
                    page.render(this, null, transform, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
            }
        }
    }

    private fun textCover(source: File): Bitmap? {
        val text = PlainText.openingText(source).takeIf { it.isNotBlank() } ?: return null
        val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF29251D.toInt()
            textSize = 13f
            typeface = Typeface.SERIF
        }
        val margin = 16
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, PREVIEW_WIDTH - 2 * margin)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setMaxLines(16)
            .build()
        return Bitmap.createBitmap(PREVIEW_WIDTH, MAX_EDGE, Bitmap.Config.ARGB_8888).apply {
            eraseColor(0xFFF8F3E5.toInt())
            val canvas = Canvas(this)
            canvas.translate(margin.toFloat(), margin.toFloat())
            layout.draw(canvas)
        }
    }

    private companion object {
        const val PREVIEW_WIDTH = 220
        const val MAX_EDGE = 300
        const val MAX_EPUB_RESOURCE_BYTES = 8L * 1024 * 1024
        const val EPUB_ORIGIN = "https://epub.invalid"
    }
}
