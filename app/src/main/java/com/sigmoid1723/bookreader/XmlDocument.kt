package com.sigmoid1723.bookreader

import android.util.Xml
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipException
import java.util.zip.ZipFile
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException

internal class BoundedInputStream(
    input: InputStream,
    private val maxBytes: Long,
) : FilterInputStream(input) {
    var count: Long = 0L
        private set

    override fun read(): Int {
        if (count >= maxBytes) return -1
        val b = super.read()
        if (b >= 0) count++
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        val remaining = maxBytes - count
        if (remaining <= 0L) return -1
        val n = super.read(b, off, minOf(len.toLong(), remaining).toInt())
        if (n > 0) count += n
        return n
    }

    override fun skip(n: Long): Long {
        if (n <= 0L) return 0L
        val remaining = maxBytes - count
        if (remaining <= 0L) return 0L
        val skipped = super.skip(minOf(n, remaining))
        if (skipped > 0L) count += skipped
        return skipped
    }
}

private const val MAX_XML_BYTES = 16L * 1024 * 1024

internal fun DocumentText.readXmlDocument(file: File, format: String) {
    try {
        if (format == "FB2") {
            file.inputStream().use { readBody(it, format, "FictionBook") }
            return
        }
        val word = format == "DOCX"
        ZipFile(file).use { zip ->
            val meta = zip.getEntry(if (word) "docProps/core.xml" else "meta.xml")
            if (meta != null) zip.getInputStream(meta).use { input ->
                val text = StringBuilder()
                parseXml(input) {
                    when (eventType) {
                        XmlPullParser.START_TAG -> text.clear()
                        XmlPullParser.TEXT, XmlPullParser.CDSECT, XmlPullParser.ENTITY_REF -> text.append(this.text)
                        XmlPullParser.END_TAG -> when (name) {
                            "title" -> title = text.toString().trim().take(512)
                            "creator" -> author = text.toString().trim().take(512)
                            "initial-creator" -> if (author.isBlank()) author = text.toString().trim().take(512)
                        }
                    }
                }
            }
            val content = zip.getEntry(if (word) "word/document.xml" else "content.xml")
                ?: throw IOException("The $format file is missing its document text.")
            zip.getInputStream(content).use { readBody(it, format, if (word) "document" else "document-content") }
        }
    } catch (e: XmlPullParserException) {
        throw IOException("This $format document contains invalid XML.", e)
    } catch (e: ZipException) {
        throw IOException("This $format document is damaged or encrypted.", e)
    }
}

private fun DocumentText.readBody(input: InputStream, format: String, root: String) {
    val word = format == "DOCX"
    val fiction = format == "FB2"
    val bodyName = if (format == "ODT") "text" else "body"
    var bodyDepth = 0
    var blockDepth = 0
    var skipDepth = 0
    var inTitleInfo = false
    var inWordText = false
    var inTitle = false
    var heading = false
    val text = StringBuilder()
    val authorParts = mutableListOf<String>()
    parseXml(input) {
        if (skipDepth > 0) {
            if (eventType == XmlPullParser.END_TAG && depth == skipDepth) skipDepth = 0
            return@parseXml
        }
        when (eventType) {
            XmlPullParser.START_TAG -> {
                if (depth == 1 && name != root) throw IOException("This is not a $format document.")
                if (name == bodyName && bodyDepth == 0) bodyDepth = depth
                if (bodyDepth == 0) {
                    if (fiction && name == "title-info") inTitleInfo = true
                    if (inTitleInfo) text.clear()
                } else when (name) {
                    "del", "annotation", "tracked-changes" -> skipDepth = depth
                    "title" -> if (fiction) inTitle = true
                    "t" -> inWordText = true
                    "p", "h", "v", "subtitle", "text-author", "date", "td", "th" -> if (blockDepth == 0) {
                        blockDepth = depth
                        heading = inTitle || name == "h" || name == "subtitle"
                        text.clear()
                    }
                    "pStyle" -> if (word && attribute("val")?.startsWith("Heading", true) == true) heading = true
                    "outlineLvl" -> if (word && (attribute("val")?.toIntOrNull() ?: 9) < 9) heading = true
                    "tab" -> text.append('\t')
                    "br", "cr", "line-break" -> text.append('\n')
                    "s" -> if (format == "ODT") text.append(" ".repeat((attribute("c")?.toIntOrNull() ?: 1).coerceIn(1, 100)))
                }
            }
            XmlPullParser.TEXT, XmlPullParser.CDSECT, XmlPullParser.ENTITY_REF -> {
                if (inTitleInfo || (blockDepth > 0 && (!word || inWordText))) text.append(this.text)
            }
            XmlPullParser.END_TAG -> {
                if (inTitleInfo) {
                    val value = text.take(512).toString().trim()
                    when (name) {
                        "book-title" -> title = value
                        "first-name", "middle-name", "last-name", "nickname" -> if (value.isNotEmpty()) authorParts.add(value)
                        "author" -> {
                            val person = authorParts.joinToString(" ")
                            if (person.isNotEmpty()) author = listOf(author, person).filter { it.isNotBlank() }.joinToString(", ").take(512)
                            authorParts.clear()
                        }
                        "title-info" -> inTitleInfo = false
                    }
                }
                if (depth == blockDepth) {
                    paragraph(text.toString(), heading)
                    text.clear()
                    blockDepth = 0
                }
                if (name == "title") inTitle = false
                if (name == "t") inWordText = false
                if (depth == bodyDepth) bodyDepth = 0
            }
        }
        if (text.length > 1_048_576) throw IOException("A document paragraph is too long.")
    }
}

private fun XmlPullParser.attribute(localName: String): String? {
    for (index in 0 until attributeCount) {
        if (getAttributeName(index) == localName) return getAttributeValue(index)
    }
    return null
}

// Only read the named XML parts, with a bound on the actual decompressed bytes.
private inline fun parseXml(input: InputStream, visit: XmlPullParser.() -> Unit) {
    val stream = BoundedInputStream(input, MAX_XML_BYTES + 1)
    val parser = Xml.newPullParser()
    parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
    parser.setInput(stream.buffered(), null)
    // Android's pull parser can return END_DOCUMENT at EOF even with unclosed tags.
    var closedRoot = false
    while (true) {
        val token = parser.nextToken()
        if (stream.count > MAX_XML_BYTES) throw IOException("Document XML exceeds 16 MiB.")
        if (token == XmlPullParser.END_DOCUMENT) break
        if (parser.depth > 128 || token == XmlPullParser.DOCDECL ||
            (token == XmlPullParser.ENTITY_REF && parser.text == null) ||
            (closedRoot && token == XmlPullParser.START_TAG)) {
            throw IOException("Unsupported document XML.")
        }
        if (token == XmlPullParser.END_TAG && parser.depth == 1) closedRoot = true
        parser.visit()
    }
    if (!closedRoot) throw IOException("The document XML is incomplete.")
}
