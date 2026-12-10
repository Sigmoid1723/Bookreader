package com.sigmoid1723.bookreader

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CollectionsAndMetadataTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as BookreaderApp
    private val library = app.library
    private val device = UiDevice.getInstance(instrumentation)

    @Test fun migratingFromV7PreservesBooksBookmarksAndHighlightsAndAddsShelves() {
        val dbName = "migration-v7-v8-${System.nanoTime()}.db"
        try {
            app.openOrCreateDatabase(dbName, Context.MODE_PRIVATE, null).use { db ->
                db.execSQL("""
                    CREATE TABLE books (
                        id TEXT NOT NULL PRIMARY KEY,
                        title TEXT NOT NULL,
                        author TEXT NOT NULL,
                        format TEXT NOT NULL,
                        added INTEGER NOT NULL,
                        locator TEXT,
                        progress REAL,
                        removed INTEGER NOT NULL DEFAULT 0,
                        starred INTEGER NOT NULL DEFAULT 0,
                        lastReadAt INTEGER,
                        imported INTEGER NOT NULL DEFAULT 1
                    )
                """.trimIndent())
                db.execSQL("""
                    CREATE TABLE bookmarks (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        bookId TEXT NOT NULL,
                        anchor TEXT NOT NULL,
                        locator TEXT NOT NULL,
                        label TEXT NOT NULL,
                        FOREIGN KEY(bookId) REFERENCES books(id) ON DELETE CASCADE
                    )
                """.trimIndent())
                db.execSQL("CREATE UNIQUE INDEX index_bookmarks_bookId_anchor ON bookmarks (bookId, anchor)")
                db.execSQL("""
                    CREATE TABLE highlights (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        bookId TEXT NOT NULL,
                        anchor TEXT NOT NULL,
                        href TEXT NOT NULL,
                        locator TEXT NOT NULL,
                        quote TEXT NOT NULL,
                        note TEXT NOT NULL,
                        color TEXT NOT NULL,
                        chapter TEXT NOT NULL,
                        createdAt INTEGER NOT NULL,
                        updatedAt INTEGER NOT NULL,
                        FOREIGN KEY(bookId) REFERENCES books(id) ON DELETE CASCADE
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX index_highlights_bookId ON highlights (bookId)")
                db.execSQL("CREATE UNIQUE INDEX index_highlights_bookId_anchor ON highlights (bookId, anchor)")
                db.execSQL("INSERT INTO books VALUES ('b1', 'Old Book', 'A. Author', 'EPUB', 100, '{}', 0.4, 0, 1, 200, 1)")
                db.execSQL("INSERT INTO bookmarks (bookId, anchor, locator, label) VALUES ('b1', 'a1', '{}', 'Chapter 1')")
                db.execSQL("""
                    INSERT INTO highlights (bookId, anchor, href, locator, quote, note, color, chapter, createdAt, updatedAt)
                    VALUES ('b1', 'h1', 'ch1.xhtml', '{}', 'A quote', 'A note', 'YELLOW', 'Chapter 1', 10, 10)
                """.trimIndent())
                db.version = 7
            }

            val migrated = Room.databaseBuilder(app, LibraryDatabase::class.java, dbName)
                .addMigrations(
                    LibraryDatabase.MIGRATION_1_2, LibraryDatabase.MIGRATION_2_3,
                    LibraryDatabase.MIGRATION_3_4, LibraryDatabase.MIGRATION_4_5,
                    LibraryDatabase.MIGRATION_5_6, LibraryDatabase.MIGRATION_6_7,
                    LibraryDatabase.MIGRATION_7_8,
                ).build()
            try {
                runBlocking {
                    val dao = migrated.books()
                    val book = dao.observeBooks().first().single()
                    assertEquals("b1", book.id)
                    assertEquals("Old Book", book.title)
                    assertEquals("A. Author", book.author)
                    assertNull(book.readingStatus)
                    assertEquals(ReadingStatus.READING, ReadingStatus.of(book))
                    assertEquals(1, dao.observeBookmarks("b1").first().size)
                    assertEquals(1, dao.observeHighlights("b1").first().size)

                    val shelfId = dao.insertShelf(Shelf("Classics", createdAt = 500))
                    dao.addBookShelves(listOf(BookShelf("b1", shelfId, addedAt = 501)))
                    assertEquals(1, dao.observeShelves().first().size)
                    assertEquals(1, dao.observeBookShelves().first().size)

                    dao.setReadingStatus("b1", ReadingStatus.FINISHED.name)
                    assertEquals(ReadingStatus.FINISHED, ReadingStatus.of(requireNotNull(dao.find("b1"))))

                    // Deleting a shelf cascades only book_shelves, never the book itself.
                    dao.deleteShelf(shelfId)
                    assertTrue(dao.observeShelves().first().isEmpty())
                    assertTrue(dao.observeBookShelves().first().isEmpty())
                    assertNotNull(dao.find("b1"))
                }
            } finally {
                migrated.close()
            }
        } finally {
            app.deleteDatabase(dbName)
        }
    }

    @Test fun readingStatusFiltersAndManualOverridesWorkInLibrary() {
        val tag = "status-${System.nanoTime()}"
        val now = System.currentTimeMillis()
        val unread = Book("u-$tag", "Alpha Unread $tag", "Author $tag", "PDF", now)
        val reading = Book("r-$tag", "Beta Reading $tag", "Author $tag", "EPUB", now - 1, progress = 0.45, lastReadAt = now)
        val finished = Book("f-$tag", "Gamma Finished $tag", "Author $tag", "TXT", now - 2, progress = 1.0, lastReadAt = now - 5)
        try {
            runBlocking {
                library.books.insert(unread)
                library.books.insert(reading)
                library.books.insert(finished)
            }
            ActivityScenario.launch(MainActivity::class.java).use {
                filterSearch(tag)
                control(By.text(unread.title))
                control(By.text(reading.title))
                control(By.text(finished.title))

                tapChip("Unread")
                control(By.text(unread.title))
                assertTrue(device.wait(Until.gone(By.text(reading.title)), 5_000))
                assertTrue(device.wait(Until.gone(By.text(finished.title)), 5_000))

                tapChip("Reading")
                control(By.text(reading.title))
                assertTrue(device.wait(Until.gone(By.text(unread.title)), 5_000))
                assertTrue(device.wait(Until.gone(By.text(finished.title)), 5_000))

                // Manually mark the 45% reading book as Finished without losing its progress.
                control(By.desc("Options for ${reading.title}")).click()
                control(By.text("Mark as finished")).click()
                assertTrue(device.wait(Until.gone(By.text(reading.title)), 5_000))

                tapChip("Finished")
                control(By.text(finished.title))
                control(By.text(reading.title))
                control(By.text("45% read"))

                // Mark the 100% finished book as Unread, then restore automatic status.
                control(By.desc("Options for ${finished.title}")).click()
                control(By.text("Mark as unread")).click()
                assertTrue(device.wait(Until.gone(By.text(finished.title)), 5_000))

                tapChip("Unread")
                control(By.text(unread.title))
                control(By.text(finished.title))

                control(By.desc("Options for ${finished.title}")).click()
                control(By.text("Use automatic status")).click()
                assertTrue(device.wait(Until.gone(By.text(finished.title)), 5_000))

                tapChip("Finished")
                control(By.text(finished.title))
            }

            // Verify markRead clears a manual UNREAD override back to automatic status.
            runBlocking {
                library.setReadingStatus(reading.id, ReadingStatus.UNREAD)
                assertEquals(ReadingStatus.UNREAD, ReadingStatus.of(requireNotNull(library.books.find(reading.id))))
                library.books.markRead(reading.id, System.currentTimeMillis())
                val afterOpen = requireNotNull(library.books.find(reading.id))
                assertNull(afterOpen.readingStatus)
                assertEquals(ReadingStatus.READING, ReadingStatus.of(afterOpen))
            }
        } finally {
            runBlocking { library.removeFromShelf(setOf(unread.id, reading.id, finished.id)) }
        }
    }

    @Test fun customShelvesCreateAssignBulkFilterRenameAndDelete() {
        val tag = "shelf-${System.nanoTime()}"
        val now = System.currentTimeMillis()
        val book1 = Book("s1-$tag", "Dune Guide $tag", "Author $tag", "EPUB", now, progress = 0.25, lastReadAt = now)
        val book2 = Book("s2-$tag", "Orbit Notes $tag", "Author $tag", "PDF", now - 1)
        val book3 = Book("s3-$tag", "Harbour Map $tag", "Author $tag", "TXT", now - 2)
        val shortTag = (System.nanoTime() % 100_000L).toString()
        val scifi = "SciFi $shortTag"
        val favorites = "Fav $shortTag"
        val essays = "Essays $shortTag"
        val renamedEssays = "Short $shortTag"
        val createdShelfNames = mutableSetOf(scifi, favorites, essays, renamedEssays)
        try {
            runBlocking {
                library.books.insert(book1)
                library.books.insert(book2)
                library.books.insert(book3)
            }
            ActivityScenario.launch(MainActivity::class.java).use {
                filterSearch(tag)
                control(By.text(book1.title))
                control(By.text(book2.title))
                control(By.text(book3.title))

                // Create shelves via Manage Shelves dialog and verify case-insensitive duplicate guard.
                control(By.textContains("Shelves")).click()
                control(By.text("New shelf"))
                val input = control(By.clazz("android.widget.EditText"))
                input.text = scifi
                control(By.text("Create")).click()
                control(By.desc("Delete $scifi"))
                input.text = scifi.lowercase()
                control(By.text("Create")).click()
                control(By.textContains("already exists"))
                input.text = favorites
                control(By.text("Create")).click()
                control(By.desc("Delete $favorites"))
                control(By.text("Done")).click()
                assertTrue(device.wait(Until.gone(By.text("New shelf")), 5_000))

                // Assign book1 via options menu and create a third shelf inline.
                control(By.desc("Options for ${book1.title}")).click()
                control(By.text("Shelves…")).click()
                control(By.text(scifi)).click()
                control(By.clazz("android.widget.EditText")).text = essays
                control(By.desc("Create shelf")).click()
                assertTrue(device.wait(Until.gone(By.clazz("android.widget.EditText").text(essays)), 5_000))
                control(By.text(essays))
                control(By.text("Save")).click()
                assertTrue(device.wait(Until.gone(By.text("Add to shelves")), 5_000))

                // Filter by custom shelf and compose with status filter.
                tapShelfChip(scifi)
                control(By.text(book1.title))
                assertTrue(device.wait(Until.gone(By.text(book2.title)), 5_000))
                assertTrue(device.wait(Until.gone(By.text(book3.title)), 5_000))

                tapChip("Unread")
                control(By.text("No matching books")) // Search query is active
                tapChip("Reading")
                control(By.text(book1.title))
                tapChip("All")
                tapAllShelvesChip()
                control(By.text(book2.title))

                // Bulk assign book1 and book2 to Favorites in Select mode.
                control(By.text("Select")).click()
                control(By.text(book1.title)).click()
                control(By.text(book2.title)).click()
                control(By.text("2 selected"))
                control(By.text("Shelves")).click()
                control(By.text(favorites)).click()
                control(By.text("Save")).click()
                assertTrue(device.wait(Until.gone(By.text("2 selected")), 5_000))

                tapShelfChip(favorites)
                control(By.text(book1.title))
                control(By.text(book2.title))
                assertTrue(device.wait(Until.gone(By.text(book3.title)), 5_000))
                tapAllShelvesChip()

                // Rename essays shelf and delete scifi shelf via Manage Shelves.
                control(By.textContains("Shelves")).click()
                control(By.desc("Rename $essays")).click()
                control(By.text("Rename shelf"))
                val renameField = control(By.clazz("android.widget.EditText"))
                renameField.text = renamedEssays
                control(By.text("Save")).click()
                assertTrue(device.wait(Until.gone(By.text("Rename shelf")), 5_000))
                control(By.desc("Delete $renamedEssays"))

                control(By.desc("Delete $scifi")).click()
                control(By.text("Delete shelf")).click()
                assertTrue(device.wait(Until.gone(By.desc("Delete $scifi")), 5_000))
                control(By.text("Done")).click()
            }

            // Relaunch and confirm persistence of renamed shelf, memberships, and preserved books.
            ActivityScenario.launch(MainActivity::class.java).use {
                filterSearch(tag)
                control(By.text(book1.title))
                control(By.text(book2.title))
                control(By.text(book3.title))
                tapShelfChip(renamedEssays)
                control(By.text(book1.title))
                assertTrue(device.wait(Until.gone(By.text(book2.title)), 5_000))
            }
        } finally {
            runBlocking {
                val existing = library.books.observeShelves().first()
                existing.filter { it.name in createdShelfNames }.forEach { library.deleteShelf(it.id) }
                library.removeFromShelf(setOf(book1.id, book2.id, book3.id))
            }
        }
    }

    @Test fun editMetadataForImportedPdfAndTxtPersistsAndUpdatesTxtPublication() {
        PDFBoxResourceLoader.init(app)
        val tag = "meta-${System.nanoTime()}"
        val prefs = app.getSharedPreferences("library", Context.MODE_PRIVATE)
        val previousSort = prefs.getString("sort", null)
        val pdfSource = File.createTempFile("raw-pdf-$tag-", ".pdf", app.cacheDir)
        val txtSource = File.createTempFile("raw-txt-$tag-", ".txt", app.cacheDir)
        var importedPdf: Book? = null
        var importedTxt: Book? = null
        try {
            prefs.edit().putString("sort", LibrarySort.RECENTLY_ADDED.name).apply()
            PDDocument().use { document ->
                document.documentInformation.title = "Raw Scan $tag"
                document.addPage(PDPage())
                document.save(pdfSource)
            }
            txtSource.writeText("First paragraph of the coastal field journal ($tag).\nSecond paragraph with tide notes.")
            runBlocking {
                importedPdf = library.import(Uri.fromFile(pdfSource))
                importedTxt = library.import(Uri.fromFile(txtSource))
            }
            val pdf = requireNotNull(importedPdf)
            val txt = requireNotNull(importedTxt)
            val txtCache = File(app.cacheDir, "txt-${txt.id}.epub")
            assertTrue("Expected TXT publication cache before edit", txtCache.isFile)

            val editedPdfTitle = "Field Report $tag"
            val editedPdfAuthor = "A. Rivera $tag"
            val editedTxtTitle = "Coastal Journal $tag"
            val editedTxtAuthor = "Z. Vance $tag"

            ActivityScenario.launch(MainActivity::class.java).use {
                filterSearch(tag)
                // Edit PDF title & author.
                control(By.desc("Options for ${pdf.title}")).click()
                control(By.text("Edit details")).click()
                val pdfFields = waitForEditTexts(2)
                pdfFields[0].text = editedPdfTitle
                pdfFields[1].text = editedPdfAuthor
                control(By.text("Save")).click()
                control(By.text(editedPdfTitle))
                control(By.text(editedPdfAuthor))

                // Edit TXT title & author.
                control(By.desc("Options for ${txt.title}")).click()
                control(By.text("Edit details")).click()
                val txtFields = waitForEditTexts(2)
                txtFields[0].text = editedTxtTitle
                txtFields[1].text = editedTxtAuthor
                control(By.text("Save")).click()
                control(By.text(editedTxtTitle))
                control(By.text(editedTxtAuthor))
            }

            // Confirm TXT publication cache was invalidated and rebuilds with updated title & author.
            runBlocking {
                val updatedTxt = requireNotNull(library.books.find(txt.id))
                assertEquals(editedTxtTitle, updatedTxt.title)
                assertEquals(editedTxtAuthor, updatedTxt.author)
                assertFalse("TXT cache should be invalidated on metadata update", txtCache.exists())
                val pub = library.open(updatedTxt)
                try {
                    assertEquals(editedTxtTitle, pub.metadata.title)
                    assertTrue(pub.metadata.authors.any { it.name == editedTxtAuthor })
                } finally {
                    pub.close()
                }
            }

            // Relaunch and verify search by edited author and Author (A–Z) sorting.
            ActivityScenario.launch(MainActivity::class.java).use {
                filterSearch("Rivera $tag")
                control(By.text(editedPdfTitle))
                assertTrue(device.wait(Until.gone(By.text(editedTxtTitle)), 5_000))

                control(By.desc("Close search")).click()
                filterSearch(tag)
                control(By.text("Sort")).click()
                control(By.text("Author (A–Z)")).click()
                assertTrue("Expected A. Rivera above Z. Vance", device.wait({ ui ->
                    val a = ui.findObject(By.text(editedPdfTitle))?.visibleBounds
                    val b = ui.findObject(By.text(editedTxtTitle))?.visibleBounds
                    a != null && b != null && a.bottom <= b.top
                }, 10_000))
            }

            // Verify edited metadata survives library removal and re-import.
            runBlocking {
                library.removeFromShelf(setOf(pdf.id))
                val restored = library.import(Uri.fromFile(pdfSource))
                assertEquals(editedPdfTitle, restored.title)
                assertEquals(editedPdfAuthor, restored.author)
            }
        } finally {
            prefs.edit().putString("sort", previousSort).apply()
            val ids = listOfNotNull(importedPdf?.id, importedTxt?.id).toSet()
            runBlocking { library.removeFromShelf(ids) }
            importedPdf?.let { library.file(it).delete() }
            importedTxt?.let {
                library.file(it).delete()
                File(app.cacheDir, "txt-${it.id}.epub").delete()
            }
            pdfSource.delete()
            txtSource.delete()
        }
    }

    private fun control(selector: BySelector) =
        requireNotNull(device.wait(Until.findObject(selector), 10_000)) { "Missing $selector" }

    private fun waitForEditTexts(minCount: Int): List<androidx.test.uiautomator.UiObject2> {
        assertTrue("Expected at least $minCount EditText fields", device.wait({ ui ->
            ui.findObjects(By.clazz("android.widget.EditText")).size >= minCount
        }, 10_000))
        return device.findObjects(By.clazz("android.widget.EditText"))
            .sortedBy { it.visibleBounds.top }
    }

    private fun filterSearch(query: String) {
        control(By.desc("Search library")).click()
        control(By.clazz("android.widget.EditText")).text = query
        device.pressBack()
    }

    private fun tapChip(label: String) {
        control(By.text(label)).click()
    }

    private fun tapShelfChip(name: String) {
        val anchor = device.findObject(By.text("All shelves"))
            ?: device.findObject(By.descContains("Shelf "))
            ?: control(By.text("All shelves"))
        val stripTop = anchor.visibleBounds.top - 24
        val stripBottom = anchor.visibleBounds.bottom + 24
        val y = anchor.visibleBounds.centerY()
        val width = device.displayWidth
        val margin = (width * 0.08f).toInt()
        fun findInStrip() = (device.findObjects(By.desc("Shelf $name")) + device.findObjects(By.text(name)))
            .firstOrNull { obj ->
                val b = obj.visibleBounds
                b.centerY() in stripTop..stripBottom && b.left >= margin && b.right <= width - margin
            }
        findInStrip()?.let {
            it.click()
            return
        }
        repeat(6) {
            device.swipe((width * 0.78f).toInt(), y, (width * 0.22f).toInt(), y, 80)
            SystemClock.sleep(250)
            findInStrip()?.let {
                it.click()
                return
            }
        }
        repeat(6) {
            device.swipe((width * 0.22f).toInt(), y, (width * 0.78f).toInt(), y, 80)
            SystemClock.sleep(250)
            findInStrip()?.let {
                it.click()
                return
            }
        }
        val found = requireNotNull(findInStrip()) { "Missing fully visible shelf chip '$name' in strip y=$stripTop..$stripBottom" }
        found.click()
    }

    private fun tapAllShelvesChip() {
        val width = device.displayWidth
        val margin = (width * 0.08f).toInt()
        fun findAll() = device.findObject(By.text("All shelves"))?.takeIf {
            it.visibleBounds.left >= margin && it.visibleBounds.right <= width - margin
        }
        findAll()?.let {
            it.click()
            return
        }
        val anchor = device.findObject(By.descContains("Shelf ")) ?: control(By.text("All shelves"))
        val y = anchor.visibleBounds.centerY()
        repeat(6) {
            device.swipe((width * 0.22f).toInt(), y, (width * 0.78f).toInt(), y, 80)
            SystemClock.sleep(250)
            findAll()?.let {
                it.click()
                return
            }
        }
        control(By.text("All shelves")).click()
    }
}
