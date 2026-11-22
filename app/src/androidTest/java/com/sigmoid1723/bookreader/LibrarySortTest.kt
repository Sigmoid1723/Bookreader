package com.sigmoid1723.bookreader

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LibrarySortTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as BookreaderApp
    private val device = UiDevice.getInstance(instrumentation)

    @Test fun everySortOrdersStarredAndUnstarredBooksSeparately() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(app, LibraryDatabase::class.java).build()
        try {
            val books = db.books()
            books.insert(Book("a", "Hills", "Zoe", "PDF", 4, progress = .75, starred = true))
            books.insert(Book("b", "forest", "ari", "EPUB", 1, progress = .5, starred = true))
            books.insert(Book("c", "Delta", "", "PDF", 5))
            books.insert(Book("d", "echo", "Blair", "PDF", 2, progress = .9))
            books.insert(Book("e", "Brook", "Casey", "PDF", 3, progress = 0.0))
            books.insert(Book("hidden", "A", "", "PDF", 6, removed = true, starred = true))

            suspend fun ids(sort: LibrarySort) = books.observeBooks(sort).first().map { it.id }
            assertEquals(listOf("a", "b", "c", "e", "d"), ids(LibrarySort.RECENTLY_ADDED))
            assertEquals(listOf("b", "a", "e", "c", "d"), ids(LibrarySort.TITLE))
            assertEquals(listOf("b", "a", "d", "e", "c"), ids(LibrarySort.AUTHOR))
            assertEquals(listOf("a", "b", "d", "e", "c"), ids(LibrarySort.PROGRESS))
        } finally {
            db.close()
        }
    }

    @Test fun starAndSortFromShelfAndRememberBothAfterRelaunch() {
        val prefs = app.getSharedPreferences("library", Context.MODE_PRIVATE)
        val previousSort = prefs.getString("sort", null)
        val now = System.currentTimeMillis()
        val newer = Book("sort-new-$now", "02 Shelf sample", "", "PDF", now)
        val older = Book("sort-old-$now", "01 Shelf sample", "", "EPUB", now - 1)
        try {
            prefs.edit().remove("sort").apply()
            runBlocking {
                app.library.books.insert(newer)
                app.library.books.insert(older)
            }
            ActivityScenario.launch(MainActivity::class.java).use {
                assertAbove(newer, older)
                control(By.desc("Star ${older.title}")).click()
                assertAbove(older, newer)
                control(By.text("Sort")).click()
                control(By.text("Title (A–Z)")).click()
            }
            ActivityScenario.launch(MainActivity::class.java).use {
                control(By.desc("Unstar ${older.title}")).click()
                control(By.desc("Star ${older.title}"))
                assertAbove(older, newer)
                control(By.text("Sort")).click()
                control(By.text("Recently added")).click()
                assertAbove(newer, older)
            }
        } finally {
            prefs.edit().putString("sort", previousSort).apply()
            runBlocking { app.library.removeFromShelf(setOf(newer.id, older.id)) }
        }
    }

    private fun control(selector: BySelector) =
        requireNotNull(device.wait(Until.findObject(selector), 10_000)) { "Missing $selector" }

    private fun assertAbove(first: Book, second: Book) {
        assertTrue("Expected ${first.title} above ${second.title}", device.wait({ ui ->
            val a = ui.findObject(By.text(first.title))?.visibleBounds
            val b = ui.findObject(By.text(second.title))?.visibleBounds
            a != null && b != null && a.bottom <= b.top
        }, 10_000))
    }
}
