package com.sigmoid1723.bookreader

import androidx.core.text.htmlEncode
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Shared spine and navigation for reflowable books and fixed-layout comics. */
internal object EpubWriter {
    fun write(source: File, destination: File, original: Book, readMetadata: Boolean = false): Book {
        if (original.format in setOf("FBZ", "HTMLZ", "TXTZ")) {
            return withZippedBook(source, destination, original.format) { file, format ->
                write(file, destination, original.copy(format = format), readMetadata).copy(format = original.format)
            }
        }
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
                val label = (heading ?: "Section $number").htmlEncode()
                labels.add(label)
                zip.entry("part$number.xhtml", """
                    <html xmlns="http://www.w3.org/1999/xhtml"><head><title>$label</title>
                    <style>p { white-space: pre-wrap; margin: 0; text-indent: 0; overflow-wrap: anywhere; }</style>
                    </head><body>$body</body></html>
                """.trimIndent())
            }

            val comic = original.format in BookFormats.comics
            val images = if (comic) ComicArchive.writePages(source, original.format, zip, destination.parentFile) else emptyList()
            val book = if (comic) {
                for ((index, image) in images.withIndex()) {
                    val page = index + 1
                    labels.add("Page $page")
                    zip.entry("part$page.xhtml", """
                        <html xmlns="http://www.w3.org/1999/xhtml"><head><title>Page $page</title>
                        <meta name="viewport" content="width=${image.width},height=${image.height}"/>
                        <style>html,body,img { margin:0; padding:0; width:100%; height:100%; display:block; }</style>
                        </head><body><img src="${image.path}" alt=""/></body></html>
                    """.trimIndent())
                }
                original
            } else if (original.format == "TXT") {
                PlainText.readSections(source) { text ->
                    section(null, text.split('\n').joinToString("") { line ->
                        if (line.isEmpty()) "<p><br/></p>" else "<p>${line.htmlEncode()}</p>"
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
            val title = book.title.htmlEncode()
            val parts = 1..labels.size
            val items = parts.joinToString("") { """<item id="s$it" href="part$it.xhtml" media-type="application/xhtml+xml"/>""" }
            val art = images.mapIndexed { index, image ->
                val cover = if (index == 0) " properties=\"cover-image\"" else ""
                """<item id="i$index" href="${image.path}" media-type="${image.mime}"$cover/>"""
            }.joinToString("")
            val layout = if (comic) """
                <meta property="rendition:layout">pre-paginated</meta>
                <meta property="rendition:spread">none</meta>
            """.trimIndent() else ""
            val spine = parts.joinToString("") { """<itemref idref="s$it"/>""" }
            val links = parts.joinToString("") { """<li><a href="part$it.xhtml">${labels[it - 1]}</a></li>""" }
            zip.entry("nav.xhtml", """
                <html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">
                <head><title>Contents</title></head><body><nav epub:type="toc"><ol>$links</ol></nav></body></html>
            """.trimIndent())
            val authorTag = book.author.trim().takeIf { it.isNotEmpty() }
                ?.let { "<dc:creator>${it.htmlEncode()}</dc:creator>" }
                .orEmpty()
            zip.entry("book.opf", """
                <package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id">
                <metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="id">${book.id}</dc:identifier>
                <dc:title>$title</dc:title>$authorTag<dc:language>und</dc:language>
                <meta property="dcterms:modified">1970-01-01T00:00:00Z</meta>$layout</metadata>
                <manifest><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>$items$art</manifest>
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
