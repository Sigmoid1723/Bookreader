package com.sigmoid1723.bookreader

import android.text.TextUtils
import java.io.File
import java.io.IOException
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Share the same stable spine paths across TXT and structured document conversions. */
internal object TextPublication {
    fun write(source: File, destination: File, original: Book, readMetadata: Boolean = false): Book {
        ZipOutputStream(destination.outputStream().buffered()).use { zip ->
            val mime = "application/epub+zip".toByteArray()
            zip.putNextEntry(ZipEntry("mimetype").apply {
                method = ZipEntry.STORED
                size = mime.size.toLong()
                compressedSize = size
                crc = CRC32().apply { update(mime) }.value
            })
            zip.write(mime)
            zip.closeEntry()
            zip.entry("META-INF/container.xml", """
                <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                  <rootfiles><rootfile full-path="book.opf" media-type="application/oebps-package+xml"/></rootfiles>
                </container>
            """.trimIndent())

            val labels = mutableListOf<String>()
            fun section(heading: String?, body: String) {
                val number = labels.size + 1
                val label = TextUtils.htmlEncode(heading ?: "Section $number")
                labels.add(label)
                zip.entry("part$number.xhtml", """
                    <html xmlns="http://www.w3.org/1999/xhtml"><head><title>$label</title>
                    <style>p { white-space: pre-wrap; margin: 0; text-indent: 0; overflow-wrap: anywhere; }</style>
                    </head><body>$body</body></html>
                """.trimIndent())
            }

            val book = if (original.format == "TXT") {
                PlainText.readSections(source) { text ->
                    section(null, text.split('\n').joinToString("") { line ->
                        if (line.isEmpty()) "<p><br/></p>" else "<p>${TextUtils.htmlEncode(line)}</p>"
                    })
                }
                original
            } else {
                val document = DocumentText(::section)
                document.read(source, original.format)
                if (readMetadata) original.copy(
                    title = document.title.ifBlank { original.title },
                    author = document.author,
                ) else original
            }
            val title = TextUtils.htmlEncode(book.title)
            val parts = 1..labels.size
            val items = parts.joinToString("") { """<item id="s$it" href="part$it.xhtml" media-type="application/xhtml+xml"/>""" }
            val spine = parts.joinToString("") { """<itemref idref="s$it"/>""" }
            val links = parts.joinToString("") { """<li><a href="part$it.xhtml">${labels[it - 1]}</a></li>""" }
            zip.entry("nav.xhtml", """
                <html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">
                <head><title>Contents</title></head><body><nav epub:type="toc"><ol>$links</ol></nav></body></html>
            """.trimIndent())
            val authorTag = book.author.trim().takeIf { it.isNotEmpty() }
                ?.let { "<dc:creator>${TextUtils.htmlEncode(it)}</dc:creator>" }
                .orEmpty()
            zip.entry("book.opf", """
                <package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id">
                <metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="id">${book.id}</dc:identifier>
                <dc:title>$title</dc:title>$authorTag<dc:language>und</dc:language>
                <meta property="dcterms:modified">1970-01-01T00:00:00Z</meta></metadata>
                <manifest><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>$items</manifest>
                <spine>$spine</spine></package>
            """.trimIndent())
            return book
        }
    }

    private fun ZipOutputStream.entry(name: String, contents: String) {
        putNextEntry(ZipEntry(name))
        write(contents.toByteArray())
        closeEntry()
    }
}
