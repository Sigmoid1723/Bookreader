package com.sigmoid1723.bookreader

import android.content.Context
import android.text.TextUtils
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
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
    private fun url(page: Int) = requireNotNull(RelativeUrl("page-$page.html"))

    fun locator(page: Int) = Locator(href = url(page), mediaType = MediaType.HTML)

    fun layout(context: Context, file: File, page: Int): PdfPageText = document(context, file).use { pdf ->
        PdfPageText(collectBounds = true).apply { paragraphs(pdf, page - 1) }
    }

    private fun document(context: Context, file: File): PDDocument {
        PDFBoxResourceLoader.init(context.applicationContext)
        val memory = MemoryUsageSetting.setupMixed(8L * 1024 * 1024).setTempDir(context.cacheDir)
        return PDDocument.load(file, memory)
    }

    fun open(context: Context, file: File, book: Book): Publication {
        val pdf = document(context, file)
        try {
            val permissions = pdf.currentAccessPermission
            if (!permissions.canExtractForAccessibility() && !permissions.canExtractContent()) {
                throw IOException("This PDF restricts text extraction for read-aloud.")
            }
            val links = (1..pdf.numberOfPages).map { Link(url(it), MediaType.HTML, "Page $it") }
            val metadata = Metadata(identifier = book.id, localizedTitle = LocalizedString(book.title),
                languages = listOfNotNull(pdf.documentCatalog.language),
                authors = listOfNotNull(book.author.takeIf(String::isNotBlank)?.let { Contributor(LocalizedString(it)) }))
            return Publication(Manifest(metadata = metadata, readingOrder = links), Pages(pdf, links),
                Publication.ServicesBuilder(content = SpeechPassage::content))
        } catch (failure: Throwable) {
            pdf.close()
            throw failure
        }
    }

    private class Pages(private val pdf: PDDocument, links: List<Link>) : Container<Resource> {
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
                            PdfPageText().paragraphs(pdf, index)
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
