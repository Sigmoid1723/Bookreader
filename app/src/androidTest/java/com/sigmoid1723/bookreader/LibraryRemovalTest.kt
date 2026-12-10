package com.sigmoid1723.bookreader

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiScrollable
import androidx.test.uiautomator.UiSelector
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
class LibraryRemovalTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as BookreaderApp
    private val library = app.library
    private val device = UiDevice.getInstance(instrumentation)

    @Test fun removeTwoBooksAndKeepTheSourcesAndProgress() {
        PDFBoxResourceLoader.init(app)
        val sources = mutableListOf<File>()
        val imported = mutableListOf<Book>()
        val prefs = app.getSharedPreferences("library", Context.MODE_PRIVATE)
        val previousSort = prefs.getString("sort", null)
        prefs.edit().putString("sort", LibrarySort.RECENTLY_ADDED.name).apply()
        try {
            for (label in listOf("Keep", "Second", "First")) {
                val source = File.createTempFile("$label-", ".pdf", app.cacheDir)
                sources += source
                PDDocument().use { document ->
                    document.documentInformation.title = source.nameWithoutExtension
                    document.addPage(PDPage())
                    document.save(source)
                }
                imported += runBlocking { library.import(Uri.fromFile(source)) }
            }
            val (keep, second, first) = imported
            runBlocking { library.books.savePosition(first.id, "1", 1.0) }
            val originalBytes = sources.map { it.readBytes() }
            runBlocking { library.books.setStarred(first.id, true) }

            ActivityScenario.launch(MainActivity::class.java).use { scene ->
                control("Select").click()
                control("0 selected")
                val shelfCount = runBlocking { library.books.observeBooks().first().count { it.imported } }
                assertFalse(device.hasObject(By.text("Deselect All")))
                control("Select All").click()
                control("$shelfCount selected")
                assertTrue(device.wait(Until.gone(By.text("Select All")), 10_000))
                control("Deselect All").click()
                control("0 selected")
                control("Select All")
                device.pressBack()
                control("Select")

                control(first.title).longClick()
                control("1 selected")
                control(second.title).click()
                control("2 selected")
                scene.recreate()
                control("2 selected")

                control("Remove").click()
                control("Keep books").click()
                control("2 selected")
                runBlocking {
                    assertNotNull(library.books.find(first.id))
                    assertNotNull(library.books.find(second.id))
                }

                control("Remove").click()
                control("Remove from library").click()
                control("Import book")
                assertTrue(device.wait(Until.gone(By.text(first.title)), 10_000))
                assertTrue(device.wait(Until.gone(By.text(second.title)), 10_000))
                control(keep.title)

                runBlocking {
                    assertEquals(setOf(keep.id), library.books.observeBooks().first().map { it.id }
                        .intersect(imported.map { it.id }.toSet()))
                    assertNull(library.books.find(first.id))
                    assertNull(library.books.find(second.id))
                    sources.forEachIndexed { index, source ->
                        assertArrayEquals(originalBytes[index], source.readBytes())
                        assertArrayEquals(originalBytes[index], library.file(imported[index]).readBytes())
                    }

                    val restored = library.import(Uri.fromFile(sources.last()))
                    assertEquals(first.id, restored.id)
                    assertTrue(restored.starred)
                    assertEquals("1", restored.locator)
                    assertEquals(1.0, requireNotNull(restored.progress), 0.0)
                    assertEquals(restored, library.books.find(first.id))
                }
                device.waitForIdle()
                val shelf = UiScrollable(UiSelector().scrollable(true))
                if (shelf.exists()) shelf.scrollToBeginning(10)
                control(first.title)
            }
        } finally {
            prefs.edit().putString("sort", previousSort).apply()
            runBlocking { library.removeFromShelf(imported.map { it.id }.toSet()) }
            imported.forEach { library.file(it).delete() }
            sources.forEach { it.delete() }
        }
    }

    @Test fun migratingAnExistingLibraryKeepsBooksOnTheShelf() {
        val name = "migration-${System.nanoTime()}.db"
        try {
            app.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { db ->
                db.execSQL("""
                    CREATE TABLE books (id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL,
                    author TEXT NOT NULL, format TEXT NOT NULL, added INTEGER NOT NULL, locator TEXT, progress REAL)
                """.trimIndent())
                db.execSQL("INSERT INTO books VALUES ('old', 'Existing book', '', 'PDF', 10, '3', 0.75)")
                db.version = 1
            }
            val migrated = Room.databaseBuilder(app, LibraryDatabase::class.java, name)
                .addMigrations(LibraryDatabase.MIGRATION_1_2, LibraryDatabase.MIGRATION_2_3,
                    LibraryDatabase.MIGRATION_3_4, LibraryDatabase.MIGRATION_4_5,
                    LibraryDatabase.MIGRATION_5_6, LibraryDatabase.MIGRATION_6_7,
                    LibraryDatabase.MIGRATION_7_8).build()
            try {
                runBlocking {
                    val book = migrated.books().observeBooks().first().single()
                    assertTrue(book.imported)
                    assertEquals("Existing book", book.title)
                    assertEquals("3", book.locator)
                    assertEquals(0.75, requireNotNull(book.progress), 0.0)
                    assertFalse(book.removed)
                    assertFalse(book.starred)
                    assertNull(book.lastReadAt)
                    migrated.books().insert(Book(SAMPLE_BOOK_ID, "Bundled sample", "Aesop", "EPUB", 0,
                        imported = false))
                    assertEquals(listOf(book), migrated.books().observeBooks().first())
                }
            } finally {
                migrated.close()
            }
        } finally {
            app.deleteDatabase(name)
        }
    }

    private fun control(label: String) =
        requireNotNull(device.wait(Until.findObject(By.text(label)), 15_000)) { "Missing '$label'." }
}
