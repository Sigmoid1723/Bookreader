package com.sigmoid1723.bookreader

import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.view.ViewGroup
import android.webkit.WebView
import androidx.core.view.descendants
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.readium.r2.shared.publication.Locator

class BookmarksTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as BookreaderApp
    private val device = UiDevice.getInstance(instrumentation)

    @Test fun pdfKeepsMultipleBookmarksAcrossReadingModesAndCanRemoveOne() {
        val source = File.createTempFile("bookmark-pdf-", ".pdf", app.cacheDir)
        instrumentation.context.assets.open("river-survey.pdf").use { input ->
            source.outputStream().use { output ->
                input.copyTo(output)
                output.write("\n% ${source.name}\n".toByteArray())
            }
        }
        val book = import(source)
        val original = Appearance.load(app)
        try {
            original.copy(pdfMode = ReadingMode.CONTINUOUS).save(app)
            for (page in listOf(1, 3)) {
                runBlocking { app.library.books.savePosition(book.id, page.toString(), page / 3.0) }
                open(book).use {
                    revealReaderControls(device)
                    control(By.text("$page / 3"))
                    saveBookmark()
                }
            }
            original.copy(pdfMode = ReadingMode.PAGED).save(app)
            open(book).use {
                showBookmarks()
                val tabs = control(By.text("Highlights")).visibleBounds
                repeat(2) {
                    control(By.text("Highlights")).click()
                    control(By.textStartsWith("No highlights yet"))
                    control(By.text("Bookmarks")).click()
                    control(By.text("Page 1"))
                    assertEquals(tabs, control(By.text("Highlights")).visibleBounds)
                }
                control(By.text("Page 1")).click()
                control(By.text("1 / 3"))
                showBookmarks()
                control(By.desc("Remove bookmark for Page 1")).click()
                assertTrue(device.wait(Until.gone(By.text("Page 1")), 10_000))
                control(By.text("Page 3")).click()
                control(By.text("3 / 3"))
            }
            assertEquals(listOf("3"), bookmarks(book).map { it.locator })
        } finally {
            original.save(app)
            source.delete()
        }
    }

    @Test fun txtBookmarkReopensTheSameCharacterAcrossFontSizesAndModes() {
        exerciseTextBookmark("TXT", ReadingMode.PAGED)
    }

    @Test fun epubBookmarkReopensTheSameCharacterAcrossFontSizesAndModes() {
        exerciseTextBookmark("EPUB", ReadingMode.CONTINUOUS)
    }

    private fun exerciseTextBookmark(format: String, initialMode: ReadingMode) {
        val source = File.createTempFile("bookmark-text-", ".txt", app.cacheDir)
        val opening = if (format == "EPUB") "The first chapter. ".repeat(2_000) + "\n" else ""
        source.writeText(opening + (1..950).joinToString(" ") {
            "At station $it the watchman checked the lantern."
        } + " End of ${source.name}.")
        val epub = if (format == "EPUB") File.createTempFile("bookmark-epub-", ".epub", app.cacheDir) else null
        epub?.let { PlainText.writePublication(source, it, Book(source.nameWithoutExtension, "Bookmarks", "", format, 0)) }
        val book = import(epub ?: source)
        val original = Appearance.load(app)
        try {
            val (start, chapter) = runBlocking {
                val publication = app.library.open(book)
                try {
                    requireNotNull(publication.locatorFromLink(publication.readingOrder.first())) to
                        requireNotNull(publication.locatorFromLink(publication.readingOrder.last()))
                } finally {
                    publication.close()
                }
            }
            Appearance(percent = 100, textMode = initialMode).save(app)
            val middle = chapter.copy(locations = Locator.Locations(progression = 0.5))
            runBlocking { app.library.books.savePosition(book.id, middle.toJSON().toString(), 0.5) }
            val bookmark = open(book).use { reader ->
                saveBookmark()
                val saved = bookmarks(book).single()
                selectReadingFont(device, ReadingFont.SANS_SERIF)
                assertCharacterVisible(reader, saved, ReadingFont.SANS_SERIF)
                saved
            }

            for (mode in ReadingMode.entries) {
                val font = if (mode == ReadingMode.PAGED) ReadingFont.SERIF else ReadingFont.SANS_SERIF
                Appearance(percent = 155, textMode = mode, font = font).save(app)
                runBlocking { app.library.books.savePosition(book.id, start.toJSON().toString(), 0.0) }
                open(book).use { reader ->
                    showBookmarks()
                    control(By.text(bookmark.label)).click()
                    assertCharacterVisible(reader, bookmark, font)
                }
            }
        } finally {
            original.save(app)
            source.delete()
            epub?.delete()
        }
    }

    private fun assertCharacterVisible(
        reader: ActivityScenario<ReaderActivity>, bookmark: Bookmark, font: ReadingFont,
    ) {
        val locator = requireNotNull(Locator.fromJSON(JSONObject(bookmark.locator)))
        val href = locator.href.toString()
        val selector = requireNotNull(locator.locations["cssSelector"] as? String)
        val offset = requireNotNull(locator.locations["bookmarkOffset"] as? Number).toInt()
        assertTrue("The bookmark must be inside the long paragraph", offset > 100)
        val script = """
            (() => {
                const visible = (doc, left = 0, top = 0) => {
                    if (!doc || !doc.location.pathname.endsWith(${JSONObject.quote(href)})) return false;
                    const node = doc.querySelector(${JSONObject.quote(selector)})?.firstChild;
                    if (!node || node.length <= $offset) return false;
                    if (!doc.defaultView.getComputedStyle(node.parentElement).fontFamily.includes(${JSONObject.quote(font.cssFamily)})) return false;
                    const range = doc.createRange();
                    range.setStart(node, $offset);
                    range.setEnd(node, $offset + 1);
                    const rect = range.getBoundingClientRect();
                    const x = rect.left + left + rect.width / 2, y = rect.top + top + rect.height / 2;
                    return rect.width > 0 && x >= 0 && x < innerWidth && y >= 0 && y < innerHeight;
                };
                return visible(document) || [...document.querySelectorAll('iframe')].some(frame => {
                    const rect = frame.getBoundingClientRect();
                    return visible(frame.contentDocument, rect.left, rect.top);
                });
            })()
        """.trimIndent()
        val shown = AtomicBoolean(false)
        val deadline = SystemClock.elapsedRealtime() + 10_000
        while (!shown.get() && SystemClock.elapsedRealtime() < deadline) {
            reader.onActivity { activity ->
                activity.findViewById<ViewGroup>(android.R.id.content).descendants.filterIsInstance<WebView>()
                    .filter { it.isShown }.forEach { web ->
                        web.evaluateJavascript(script) { if (it == "true") shown.set(true) }
                    }
            }
            if (!shown.get()) SystemClock.sleep(100)
        }
        assertTrue("Character $offset in $href is visible", shown.get())
    }

    private fun import(source: File) = runBlocking { app.library.import(Uri.fromFile(source)) }

    private fun bookmarks(book: Book) = runBlocking { app.library.books.observeBookmarks(book.id).first() }

    private fun open(book: Book): ActivityScenario<ReaderActivity> =
        ActivityScenario.launch(Intent(app, ReaderActivity::class.java).putExtra(ReaderActivity.BOOK_ID, book.id))

    private fun showBookmarks() {
        revealReaderControls(device)
        control(By.desc("Bookmarks")).click()
    }

    private fun saveBookmark() {
        showBookmarks()
        control(By.text("Save this spot")).click()
        control(By.text("Bookmark saved."))
        control(By.text("Close")).click()
    }

    private fun control(selector: BySelector) =
        requireNotNull(device.wait(Until.findObject(selector), 15_000)) { "Missing $selector" }
}
