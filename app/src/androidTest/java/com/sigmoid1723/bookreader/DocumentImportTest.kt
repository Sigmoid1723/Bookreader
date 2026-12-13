package com.sigmoid1723.bookreader

import android.content.ContextWrapper
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.epub.EpubLayout
import org.readium.r2.shared.publication.presentation.presentation
import org.readium.r2.shared.publication.services.content.content

@OptIn(ExperimentalReadiumApi::class)
class DocumentImportTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val root = File(app.cacheDir, "document-test-${System.nanoTime()}").apply { mkdirs() }
    private val context = object : ContextWrapper(app) {
        override fun getFilesDir() = root
        override fun getCacheDir() = root
    }
    private val db = Room.inMemoryDatabaseBuilder(app, LibraryDatabase::class.java).build()
    private val library = Library(context, db.books(), db)

    @After fun cleanup() {
        db.close()
        root.deleteRecursively()
    }

    @Test fun extensionsOverrideGenericTypesAndMimeWorksWithoutAName() {
        assertEquals("MD", BookFormats.detect("Notes.MARKDOWN", "text/plain"))
        assertEquals("HTML", BookFormats.detect("page.HTM", null))
        assertEquals("DOCX", BookFormats.detect(null, "application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
        assertEquals("FB2", BookFormats.detect("book.fb2", "application/octet-stream"))
        assertEquals("MD", BookFormats.detect(null, "Text/Markdown; charset=UTF-8"))
        assertEquals("TXT", BookFormats.detect(null, "text/plain"))
        assertNull(BookFormats.detect("unrelated.xml", "application/xml"))
    }

    @Test fun markdownAndHtmlBecomeSearchableChaptersWithoutActiveContent() = runBlocking {
        val markdown = File(root, "notes.MD").apply {
            writeBytes("\uFEFF# North & South\n\nA **field** guide.\n\n## Arrival\n\nThe [amber lantern](https://example.org)."
                .toByteArray(Charsets.UTF_16LE))
        }
        val html = File(root, "notes.xhtml").apply {
            writeText("""<html><head><title>North &amp; South</title><meta name="author" content="Jo"/></head>
                <body><h1>North &amp; South</h1><p>A <i>field</i> guide.</p><h2>Arrival</h2>
                <script>secret()</script><p hidden>secret</p><p onclick="secret()">The amber lantern.</p>
                <img src="https://example.org"/></body></html>""")
        }
        verify(markdown, "MD", "")
        verify(html, "HTML", "Jo")
    }

    @Test fun fictionBookSkipsMetadataAndBinaryData() = runBlocking {
        val source = File(root, "story.fb2").apply {
            writeText("""<FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0"><description><title-info>
                <author><first-name>Jo</first-name><last-name>Hill</last-name></author>
                <book-title>North &amp; South</book-title><annotation><p>secret</p></annotation>
                </title-info></description><body><section><title><p>North &amp; South</p></title>
                <p>A <emphasis>field</emphasis> guide.</p></section><section><title><p>Arrival</p></title>
                <p>The amber lantern.</p></section></body><binary>secret</binary></FictionBook>""")
        }
        verify(source, "FB2", "Jo Hill")
    }

    @Test fun officeDocumentsPreserveRunsAndHeadings() = runBlocking {
        val meta = """<dc:title>North &amp; South</dc:title><dc:creator>Jo</dc:creator>"""
        val word = archive("guide.docx",
            "docProps/core.xml" to """<coreProperties xmlns:dc="urn:dc">$meta</coreProperties>""",
            "word/document.xml" to """<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>
                <w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>North &amp; South</w:t></w:r></w:p>
                <w:p><w:r><w:t xml:space="preserve">A field </w:t></w:r><w:r><w:t>guide.</w:t></w:r></w:p>
                <w:p><w:pPr><w:pStyle w:val="Heading2"/></w:pPr><w:r><w:t>Arrival</w:t></w:r></w:p>
                <w:p><w:del><w:r><w:t>secret</w:t></w:r></w:del><w:r><w:t>The amber lantern.</w:t></w:r></w:p>
                </w:body></w:document>""")
        val odt = archive("guide.odt",
            "meta.xml" to """<meta xmlns:dc="urn:dc">$meta</meta>""",
            "content.xml" to """<office:document-content xmlns:office="urn:office" xmlns:text="urn:text">
                <office:body><office:text><text:h>North &amp; South</text:h>
                <text:p>A <text:span>field</text:span><text:s/>guide.</text:p>
                <text:h>Arrival</text:h><text:p>The amber lantern.</text:p>
                </office:text></office:body></office:document-content>""")
        verify(word, "DOCX", "Jo")
        verify(odt, "ODT", "Jo")
    }

    private suspend fun verify(source: File, format: String, author: String) {
        val book = library.import(Uri.fromFile(source))
        assertEquals(format, book.format)
        assertEquals("North & South", book.title)
        assertEquals(author, book.author)
        assertArrayEquals(source.readBytes(), library.file(book).readBytes())
        assertTrue(source.delete())
        assertTrue(library.publicationFile(book).delete())
        val publication = library.open(book, forSpeech = true)
        try {
            assertEquals(listOf("North & South", "Arrival"), publication.tableOfContents.map { it.title })
            val spoken = requireNotNull(publication.content()?.text())
            assertTrue(spoken, spoken.contains("A field guide."))
            assertTrue(spoken, spoken.contains("The amber lantern."))
            assertFalse(spoken, spoken.contains("secret") || spoken.contains("https://"))
            val hit = searchPublication(publication, "amber lantern").toList().flatten().single()
            assertEquals("Arrival", hit.locator.title)
            assertEquals("part2.xhtml", hit.locator.href.toString())
        } finally {
            publication.close()
        }
        assertNotNull(library.covers.load(book))
    }

    @Test fun restoreKeepsOriginalFileEditedMetadataAndPosition() = runBlocking {
        val source = File(root, "book.md").apply { writeText("# Original\n\nA walk by the sea.") }
        val book = library.import(Uri.fromFile(source))
        library.updateBookMetadata(book.id, "Edited", "Reader")
        library.books.savePosition(book.id, "saved", 0.25)
        val backup = Uri.fromFile(File(root, "backup.zip"))
        LibraryBackup.exportBackup(context, library, backup, includeBookFiles = true)
        assertTrue(library.file(book).delete())
        db.clearAllTables()
        val result = LibraryBackup.restoreBackup(context, library, backup, restorePreferences = false)
        assertEquals(1, result.bookFilesRestored)
        val restored = requireNotNull(library.books.find(book.id))
        assertEquals("saved", restored.locator)
        assertArrayEquals(source.readBytes(), library.file(restored).readBytes())
        val publication = library.open(restored)
        try {
            assertEquals("Edited", publication.metadata.title)
            assertEquals("Reader", publication.metadata.authors.single().name)
        } finally {
            publication.close()
        }
    }

    @Test fun metadataOnlyRestoreReconnectsRenamedFileAndLongSections() = runBlocking {
        val source = File(root, "notes.md").apply {
            writeText("# First chapter\n\n" + "a".repeat(32_767) + "😀 end of the trail.")
        }
        val book = library.import(Uri.fromFile(source))
        val backup = Uri.fromFile(File(root, "metadata.zip"))
        library.books.savePosition(book.id, "saved", 0.75)
        LibraryBackup.exportBackup(context, library, backup, includeBookFiles = false)
        assertTrue(library.file(book).delete())
        db.clearAllTables()
        val result = LibraryBackup.restoreBackup(context, library, backup, restorePreferences = false)
        assertEquals(1, result.booksWaitingForFiles)
        val renamed = File(root, "renamed.txt")
        assertTrue(source.renameTo(renamed))
        val restored = library.import(Uri.fromFile(renamed))
        assertEquals("MD", restored.format)
        assertEquals("saved", restored.locator)
        val publication = library.open(restored)
        try {
            assertTrue(publication.readingOrder.size > 1)
            assertTrue(requireNotNull(publication.content()?.text()).contains("😀 end of the trail."))
        } finally {
            publication.close()
        }
    }

    @Test fun rejectsEmptyBinaryMalformedAndUnrelatedDocuments() {
        val files = listOf(
            File(root, "empty.html").apply { writeText("<script>secret()</script>") },
            File(root, "binary.md").apply { writeBytes(byteArrayOf(0, 1)) },
            File(root, "wrong.fb2").apply { writeText("<other><body><p>Text</p></body></other>") },
            File(root, "broken.fb2").apply { writeText("<FictionBook><body><p>Text</p>") },
            File(root, "entities.fb2").apply { writeText("<!DOCTYPE FictionBook><FictionBook><body><p>Text</p></body></FictionBook>") },
            archive("wrong.docx", "other.xml" to "<document/>"),
            archive("empty.odt", "content.xml" to "<document-content/>"),
        )
        for (file in files) {
            assertThrows(file.name, IOException::class.java) { runBlocking { library.import(Uri.fromFile(file)) } }
        }
        assertTrue(runBlocking { library.books.allActiveBooks().isEmpty() })
        assertTrue(root.listFiles().orEmpty().none { it.extension == "epub" || it.extension == "tmp" })
    }

    private fun fixture(name: String) = File(root, name).apply {
        InstrumentationRegistry.getInstrumentation().context.assets.open("formats/$name").use { input ->
            outputStream().use { input.copyTo(it) }
        }
    }

    @Test fun kindleAndPalmBooksExposeTextOffline() = runBlocking {
        for (ext in listOf("mobi", "azw3", "pdb", "prc", "azw")) {
            val source = if (ext == "prc" || ext == "azw") {
                // Change the Palm database name to give each alias a distinct content hash.
                File(root, "book.$ext").apply {
                    writeBytes(fixture("voyage.mobi").readBytes().also { it[0] = ext.first().code.toByte() })
                }
            } else fixture("voyage.$ext")
            val book = verifyVoyage(source, ext.uppercase())
            if (ext != "pdb") {
                assertEquals("Coastal Voyage", book.title)
                assertTrue(book.author, book.author.contains("Robin") && book.author.contains("Stone"))
            }
        }
    }

    @Test fun zippedTextFictionBookAndHtmlRestoreTheirOriginalBytes() = runBlocking {
        for ((suffix, format) in mapOf("txtz" to "TXTZ", "fb2.zip" to "FBZ", "htmlz" to "HTMLZ")) {
            verifyVoyage(fixture("voyage.$suffix"), format)
        }
        val backup = Uri.fromFile(File(root, "backup.zip"))
        LibraryBackup.exportBackup(context, library, backup, includeBookFiles = true)
        val books = library.books.allActiveBooks()
        val originals = books.associate { it.id to library.file(it).readBytes() }
        for (book in books) assertTrue(library.file(book).delete())
        db.clearAllTables()
        assertEquals(3, LibraryBackup.restoreBackup(context, library, backup, restorePreferences = false).bookFilesRestored)
        for (book in books) assertArrayEquals(originals[book.id], library.file(book).readBytes())
    }

    private suspend fun verifyVoyage(source: File, format: String): Book {
        val book = library.import(Uri.fromFile(source))
        assertEquals(format, book.format)
        assertArrayEquals(source.readBytes(), library.file(book).readBytes())
        assertTrue(source.delete())
        assertTrue(library.publicationFile(book).delete())
        val publication = library.open(book, forSpeech = true)
        try {
            val text = requireNotNull(publication.content()?.text())
            assertTrue("$format $text", text.contains("café") && text.contains("Open Sea"))
            assertTrue("$format $text", text.indexOf("Bay of Glass") in 0 until text.indexOf("Open Sea"))
            assertFalse(text.contains("font-size:") || text.contains("Times New Roman"))
            assertEquals(1, searchPublication(publication, "green lantern").toList().flatten().size)
        } finally {
            publication.close()
        }
        return book
    }

    @Test fun richTextHandlesEscapesUnicodeAndHiddenDestinations() = runBlocking {
        verifyVoyage(fixture("voyage.rtf"), "RTF")
        val source = File(root, "unicode.rtf").apply {
            writeText("""{\rtf1\ansi\ansicpg1252{\fonttbl hidden}{\*\custom hidden}
                Caf\'e9 \uc1\u937? \{words\}\par{\pict hidden}End.}""")
        }
        val publication = library.open(library.import(Uri.fromFile(source)), forSpeech = true)
        try {
            val text = requireNotNull(publication.content()?.text())
            assertTrue(text, text.contains("Café Ω {words}") && text.contains("End."))
            assertFalse(text.contains("hidden"))
        } finally {
            publication.close()
        }
    }

    @Test fun comicArchivesUseNaturalPageOrderAndFirstImageCover() = runBlocking {
        for (format in listOf("CBZ", "CBR", "CB7", "CBT")) {
            val source = fixture("pages.${format.lowercase()}")
            val book = library.import(Uri.fromFile(source))
            assertEquals(format, book.format)
            assertArrayEquals(source.readBytes(), library.file(book).readBytes())
            assertTrue(library.publicationFile(book).delete())
            val publication = library.open(book)
            try {
                assertEquals(EpubLayout.FIXED, publication.metadata.presentation.layout)
                assertEquals(listOf("Page 1", "Page 2"), publication.tableOfContents.map { it.title })
                assertEquals(2, publication.readingOrder.size)
                ZipFile(library.publicationFile(book)).use { zip ->
                    for ((index, expected) in listOf(Color.RED, Color.BLUE).withIndex()) {
                        val page = zip.getInputStream(zip.getEntry("part${index + 1}.xhtml")).bufferedReader().use { it.readText() }
                        val path = page.substringAfter("img src=\"").substringBefore('"')
                        val bitmap = zip.getInputStream(zip.getEntry(path)).use { BitmapFactory.decodeStream(it) }
                        assertEquals(format, expected, requireNotNull(bitmap).getPixel(32, 32))
                        bitmap.recycle()
                    }
                }
                val cover = requireNotNull(library.covers.load(book))
                assertEquals(format, Color.RED, cover.getPixel(cover.width / 2, cover.height / 2))
            } finally {
                publication.close()
            }
        }
    }

    @Test fun comicPagesStayByteExactAcrossTheMemoryThreshold() = runBlocking {
        val png = ZipFile(fixture("pages.cbz")).use { archive ->
            archive.getInputStream(archive.getEntry("issue/2.png")).use { it.readBytes() }
        }
        val pages = listOf(png, png.copyOf(1024 * 1024), png.copyOf(1024 * 1024 + 1), png)
        val source = File(root, "mixed.cbz")
        ZipOutputStream(source.outputStream()).use { zip ->
            pages.forEachIndexed { index, bytes ->
                zip.putNextEntry(ZipEntry("$index.png"))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        val book = library.import(Uri.fromFile(source))
        ZipFile(library.publicationFile(book)).use { zip ->
            pages.forEachIndexed { index, expected ->
                val entry = zip.getEntry("image$index.png")
                assertEquals(ZipEntry.STORED, entry.method)
                assertArrayEquals(expected, zip.getInputStream(entry).use { it.readBytes() })
            }
        }
        assertFalse(root.listFiles().orEmpty().any { it.extension == "tmp" })
    }

    @Test fun simultaneousDurationRequestsShareOneEstimateAndRecoverFromBadCache() = runBlocking {
        val source = File(root, "estimate.txt").apply { writeText("On the coast. ${System.nanoTime()}") }
        val book = library.import(Uri.fromFile(source))
        val saved = File(root, "length-v1-TXT-${book.id}").apply { writeBytes(ByteArray(12)) }
        val opened = library.open(book)
        try {
            val first = async { ListeningEstimate.measure(context, library, book, opened) }
            val second = async { ListeningEstimate.measure(context, library, book, opened) }
            val measured = requireNotNull(first.await())
            assertSame(measured, second.await())
            assertTrue(measured.totalUnits > 0)
            java.io.DataInputStream(saved.inputStream()).use { input ->
                assertEquals(1, input.readInt())
                assertEquals(measured.totalUnits, input.readDouble(), 0.0)
            }
        } finally {
            opened.close()
        }
    }

    @Test fun rejectsProtectedDamagedAndMislabeledBooks() {
        val bytes = fixture("voyage.mobi").readBytes()
        val header = java.nio.ByteBuffer.wrap(bytes).getInt(78)
        val files = listOf(
            File(root, "locked.azw").apply { writeBytes(bytes.clone().also { it[header + 13] = 2 }) },
            File(root, "broken.pdb").apply { writeBytes(bytes.copyOf(90)) },
            File(root, "broken.rtf").apply { writeText("""{\rtf1 Incomplete""") },
            archive("wrong.fbz", "document.txt" to "Unrelated file"),
            archive("ambiguous.txtz", "one.txt" to "Book 1", "two.txt" to "Book 2"),
            archive("no-pages.cbz", "notes.txt" to "No artwork"),
            archive("invalid.cbz", "cover.jpg" to "Invalid image"),
        )
        for (file in files) {
            assertThrows(file.name, IOException::class.java) { runBlocking { library.import(Uri.fromFile(file)) } }
        }
        assertTrue(runBlocking { library.books.allActiveBooks().isEmpty() })
        assertTrue(root.listFiles().orEmpty().none { it.extension == "epub" || it.extension == "tmp" })
    }

    private fun archive(name: String, vararg entries: Pair<String, String>) = File(root, name).apply {
        ZipOutputStream(outputStream()).use { zip ->
            for ((path, xml) in entries) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(xml.toByteArray())
                zip.closeEntry()
            }
        }
    }
}
