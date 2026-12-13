package com.sigmoid1723.bookreader

import android.content.Context
import android.graphics.RectF
import android.text.TextUtils
import android.util.LruCache
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.SecurityProvider
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File
import java.io.IOException
import java.io.StringWriter
import java.security.Security
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.*
import org.readium.r2.shared.util.RelativeUrl
import org.readium.r2.shared.util.Try
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.data.Container
import org.readium.r2.shared.util.data.ReadError
import org.readium.r2.shared.util.mediatype.MediaType
import org.readium.r2.shared.util.resource.Resource
import org.readium.r2.shared.util.resource.StringResource

/** Expose PDF text to the same Readium content iterator and speech session used for EPUB. */
@OptIn(ExperimentalReadiumApi::class)
internal object PdfSpeech {
    private val pageCache = LruCache<String, PdfPageText>(8)
    @Volatile private var securityProviderInitialized = false

    private fun cacheKey(file: File, page: Int): String =
        "${file.absolutePath}:${file.lastModified()}:$page"

    private fun url(page: Int) = requireNotNull(RelativeUrl("page-$page.html"))

    fun locator(page: Int) = Locator(href = url(page), mediaType = MediaType.HTML)

    fun language(context: Context, file: File): String? =
        document(context, file).use { it.documentCatalog.language }

    fun layout(context: Context, file: File, page: Int): PdfPageText {
        val key = cacheKey(file, page)
        pageCache.get(key)?.let { return it }
        val extracted = document(context, file).use { pdf ->
            checkPermissions(pdf)
            pageText(context, file, pdf, page - 1, collectBounds = true)
        }
        pageCache.put(key, extracted)
        return extracted
    }

    suspend fun forEachEmbeddedPage(context: Context, file: File, visit: suspend (Int, List<String>) -> Unit) {
        document(context, file).use { pdf ->
            checkSearchPermissions(pdf)
            for (index in 0 until pdf.numberOfPages) {
                currentCoroutineContext().ensureActive()
                val text = PdfPageTextStripper(collectBounds = false).extract(pdf, index)
                visit(index + 1, text.paragraphs)
            }
        }
    }

    suspend fun embeddedPageLengths(context: Context, file: File): DoubleArray =
        document(context, file).use { pdf ->
            checkPermissions(pdf)
            val stripper = FastPageTextStripper()
            DoubleArray(pdf.numberOfPages) { index ->
                currentCoroutineContext().ensureActive()
                val page = pdf.getPage(index)
                if (!page.hasContents()) 0.0
                else ListeningEstimate.countTextUnits(stripper.extract(pdf, page))
            }
        }

    private class FastPageTextStripper : PDFTextStripper() {
        private val writer = StringWriter()

        fun extract(pdf: PDDocument, page: com.tom_roush.pdfbox.pdmodel.PDPage): String {
            writer.buffer.setLength(0)
            document = pdf
            output = writer
            startPage = currentPageNo
            endPage = currentPageNo
            sortByPosition = false
            lineSeparator = " "
            processPage(page)
            return writer.toString()
        }
    }

    fun matchBounds(context: Context, file: File, position: PdfSearchPosition): List<RectF> {
        pageCache.get(cacheKey(file, position.page))?.let { return it.matchBounds(position) }
        return document(context, file).use { pdf ->
            checkSearchPermissions(pdf)
            PdfPageTextStripper(collectBounds = true).extract(pdf, position.page - 1).matchBounds(position)
        }
    }

    private fun checkSearchPermissions(pdf: PDDocument) {
        if (!pdf.currentAccessPermission.canExtractContent()) {
            throw IOException("This PDF restricts text extraction.")
        }
    }

    private fun pageText(context: Context, file: File, pdf: PDDocument, index: Int, collectBounds: Boolean): PdfPageText {
        val embedded = PdfPageTextStripper(collectBounds).extract(pdf, index)
        return if (embedded.paragraphs.isEmpty() && pdf.getPage(index).hasContents()) {
            PdfOcr.layout(context, file, pdf, index)
        } else embedded
    }

    private fun ensureSecurityProvider() {
        if (securityProviderInitialized) return
        synchronized(this) {
            if (!securityProviderInitialized) {
                val provider = Security.getProvider("AndroidOpenSSL") ?: Security.getProviders().firstOrNull()
                if (provider != null) SecurityProvider.setProvider(provider)
                securityProviderInitialized = true
            }
        }
    }

    private fun document(context: Context, file: File): PDDocument {
        ensureSecurityProvider()
        PDFBoxResourceLoader.init(context.applicationContext)
        val memory = MemoryUsageSetting.setupMixed(8L * 1024 * 1024).setTempDir(context.cacheDir)
        return PDDocument.load(file, memory)
    }

    private fun checkPermissions(pdf: PDDocument) {
        val permissions = pdf.currentAccessPermission
        if (!permissions.canExtractForAccessibility() && !permissions.canExtractContent()) {
            throw IOException("This PDF restricts text extraction for read-aloud.")
        }
    }

    fun open(context: Context, file: File, book: Book): Publication {
        val pdf = document(context, file)
        try {
            checkPermissions(pdf)
            val links = (1..pdf.numberOfPages).map { Link(url(it), MediaType.HTML, "Page $it") }
            val metadata = Metadata(identifier = book.id, localizedTitle = LocalizedString(book.title),
                languages = listOfNotNull(pdf.documentCatalog.language),
                authors = listOfNotNull(book.author.takeIf(String::isNotBlank)?.let { Contributor(LocalizedString(it)) }))
            return Publication(Manifest(metadata = metadata, readingOrder = links), Pages(context.applicationContext, file, pdf, links),
                Publication.ServicesBuilder(content = SpeechPassage::content))
        } catch (failure: Throwable) {
            pdf.close()
            throw failure
        }
    }

    private class Pages(
        private val context: Context,
        private val file: File,
        private val pdf: PDDocument,
        links: List<Link>,
    ) : Container<Resource> {
        private val indices = links.mapIndexed { index, link -> link.url() to index }.toMap()
        override val entries get() = indices.keys
        private var closed = false

        override fun get(url: Url): Resource? {
            val index = indices[url] ?: return null
            return StringResource {
                withContext(Dispatchers.IO) {
                    try {
                        val paragraphs = synchronized(this@Pages) {
                            if (closed) throw IOException("PDF is closed.")
                            // Reuse the reader's layout where possible. Background playback needs only text.
                            pageCache.get(cacheKey(file, index + 1))?.paragraphs
                                ?: pageText(context, file, pdf, index, collectBounds = false).paragraphs
                        }
                        Try.success(buildString {
                            append("<html><body>")
                            paragraphs.forEachIndexed { i, text ->
                                append("<p id='p").append(i).append("'>").append(TextUtils.htmlEncode(text)).append("</p>")
                            }
                            append("</body></html>")
                        })
                    } catch (e: IOException) {
                        Try.failure(ReadError.Decoding(e))
                    }
                }
            }
        }

        @Synchronized override fun close() {
            closed = true
            pdf.close()
        }
    }
}
