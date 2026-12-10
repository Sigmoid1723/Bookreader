package com.sigmoid1723.bookreader

import android.text.TextUtils
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.io.LineNumberReader
import java.nio.charset.CharacterCodingException
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Build a reflowable publication so TXT uses the same navigator and locators as EPUB. */
internal object PlainText {
    fun writePublication(source: File, destination: File, book: Book) {
        val title = TextUtils.htmlEncode(book.title)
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

            var sections = 0
            readSections(source) { section ->
                sections++
                val paragraphs = section.split('\n').joinToString("") { line ->
                    if (line.isEmpty()) "<p><br/></p>" else "<p>${TextUtils.htmlEncode(line)}</p>"
                }
                zip.entry("part$sections.xhtml", """
                    <html xmlns="http://www.w3.org/1999/xhtml"><head><title>$title</title>
                    <style>p { white-space: pre-wrap; margin: 0; text-indent: 0; overflow-wrap: anywhere; }</style>
                    </head><body>$paragraphs</body></html>
                """.trimIndent())
            }
            val parts = 1..sections
            val items = parts.joinToString("") { """<item id="s$it" href="part$it.xhtml" media-type="application/xhtml+xml"/>""" }
            val spine = parts.joinToString("") { """<itemref idref="s$it"/>""" }
            val links = parts.joinToString("") { """<li><a href="part$it.xhtml">Section $it</a></li>""" }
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
        }
    }

    private fun ZipOutputStream.entry(name: String, contents: String) {
        putNextEntry(ZipEntry(name))
        write(contents.toByteArray())
        closeEntry()
    }

    private fun readSections(file: File, emit: (String) -> Unit) {
        openReader(file).use { reader ->
            val section = StringBuilder()
            var hasText = false
            try {
                while (true) {
                    val code = reader.read()
                    if (code < 0) break
                    val char = code.toChar()
                    if ((char.isISOControl() && char !in "\t\n\u000c") || char == '\ufffe' || char == '\uffff') {
                        throw IOException("This file contains binary data. Choose a plain-text book.")
                    }
                    if (!char.isWhitespace()) hasText = true
                    val lineBreak = char == '\n' || char == '\u000c'
                    // Prefer line boundaries and keep even an unbroken line small enough for the WebView.
                    if (section.length >= 32_768 && lineBreak) {
                        emit(section.toString())
                        section.clear()
                    } else {
                        section.append(if (lineBreak) '\n' else char)
                        if (section.length >= 65_536 && !char.isHighSurrogate()) {
                            emit(section.toString())
                            section.clear()
                        }
                    }
                }
            } catch (e: CharacterCodingException) {
                throw IOException("Use UTF-8 or UTF-16 with a byte-order mark for plain-text books.", e)
            }
            if (!hasText) throw IOException("This plain-text file has no readable text.")
            if (section.isNotEmpty()) emit(section.toString())
        }
    }

    fun openingText(file: File): String = openReader(file).use { reader ->
        buildString {
            var hasText = false
            while (length < 1600) {
                val code = reader.read()
                if (code < 0) break
                val char = code.toChar()
                if (!hasText && char.isWhitespace()) continue
                hasText = true
                append(if (char == '\u000c') '\n' else char)
            }
            if (lastOrNull()?.isHighSurrogate() == true) deleteCharAt(lastIndex)
        }
    }

    private fun openReader(file: File): LineNumberReader {
        val input = file.inputStream().buffered()
        try {
            input.mark(3)
            val first = input.read()
            val second = input.read()
            val charset = when {
                first == 0xff && second == 0xfe -> Charsets.UTF_16LE
                first == 0xfe && second == 0xff -> Charsets.UTF_16BE
                else -> {
                    if (!(first == 0xef && second == 0xbb && input.read() == 0xbf)) input.reset()
                    Charsets.UTF_8
                }
            }
            return LineNumberReader(InputStreamReader(input, charset.newDecoder()))
        } catch (e: IOException) {
            input.close()
            throw e
        }
    }
}
