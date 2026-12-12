package com.sigmoid1723.bookreader

import android.content.ContextWrapper
import android.net.Uri
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.readium.r2.shared.ExperimentalReadiumApi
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
