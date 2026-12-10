package com.sigmoid1723.bookreader

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Point
import android.net.Uri
import android.os.SystemClock
import android.view.ViewGroup
import android.webkit.WebView
import androidx.core.view.descendants
import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator

@RunWith(AndroidJUnit4::class)
class HighlightsAndNotesTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as BookreaderApp
    private val device = UiDevice.getInstance(instrumentation)

    @Test
    fun exportFormattingFileWriteAndMigrationV6ToV7() {
        assertEquals("Harbour-Walks-notes.md", NotesExporter.suggestedFileName("Harbour: Walks?", ExportFormat.MARKDOWN))
        assertEquals("My-Book-2026-notes.txt", NotesExporter.suggestedFileName("  My   Book / 2026 ", ExportFormat.PLAIN_TEXT))

        val book = Book("book-1", "The Lion and the Mouse", "Aesop", "EPUB", 100L)
        val highlights = listOf(
            Highlight(
                bookId = book.id,
                anchor = "a1",
                href = "ch1.xhtml",
                locator = "{}",
                quote = "Little friends may prove great friends.",
                note = "Core moral of the fable.\nSecond line of note.",
                color = HighlightColor.GREEN.name,
                chapter = "Chapter 1",
                createdAt = 1000L,
                id = 1L,
            ),
            Highlight(
                bookId = book.id,
                anchor = "a2",
                href = "ch1.xhtml",
                locator = "{}",
                quote = "The Lion woke up.",
                note = "",
                color = HighlightColor.YELLOW.name,
                chapter = "Chapter 1",
                createdAt = 2000L,
                id = 2L,
            ),
        )
        val bookmarks = listOf(Bookmark(book.id, "bm1", "{}", "Opening scene", id = 1L))

        val md = NotesExporter.formatMarkdown(book, highlights, bookmarks, exportedAtMs = 1_765_324_800_000L)
        assertTrue(md.contains("# The Lion and the Mouse"))
        assertTrue(md.contains("*Aesop*"))
        assertTrue(md.contains("2 highlights (1 note) · 1 bookmark"))
        assertTrue(md.contains("## Highlights & Notes"))
        assertTrue(md.contains("### Chapter 1"))
        assertTrue(md.contains("> Little friends may prove great friends."))
        assertTrue(md.contains("- **Color:** Green"))
        assertTrue(md.contains("- **Note:** Core moral of the fable.\n  Second line of note."))
        assertTrue(md.contains("## Bookmarks"))
        assertTrue(md.contains("- Opening scene"))

        val txt = NotesExporter.formatPlainText(book, highlights, bookmarks, exportedAtMs = 1_765_324_800_000L)
        assertTrue(txt.contains("The Lion and the Mouse"))
        assertTrue(txt.contains("HIGHLIGHTS & NOTES"))
        assertTrue(txt.contains("[Chapter 1]"))
        assertTrue(txt.contains("\"Little friends may prove great friends.\""))
        assertTrue(txt.contains("Color: Green"))
        assertTrue(txt.contains("Note: Core moral of the fable."))
        assertTrue(txt.contains("BOOKMARKS"))
        assertTrue(txt.contains("- Opening scene"))

        val outFile = File.createTempFile("notes-export-", ".md", app.cacheDir)
        try {
            val writeResult = NotesExporter.writeToUri(app.contentResolver, Uri.fromFile(outFile), md)
            assertTrue("Expected writeToUri success", writeResult.isSuccess)
            assertEquals(md, outFile.readText(Charsets.UTF_8))
        } finally {
            outFile.delete()
        }

        // Verify Room v6 -> v7 migration preserves existing books and bookmarks and creates highlights table.
        val dbName = "migration-v6-v7-${System.nanoTime()}.db"
        try {
            app.openOrCreateDatabase(dbName, Context.MODE_PRIVATE, null).use { db ->
                db.execSQL("""
                    CREATE TABLE books (
                        id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL, author TEXT NOT NULL,
                        format TEXT NOT NULL, added INTEGER NOT NULL, locator TEXT, progress REAL,
                        removed INTEGER NOT NULL DEFAULT 0, starred INTEGER NOT NULL DEFAULT 0,
                        lastReadAt INTEGER, imported INTEGER NOT NULL DEFAULT 1
                    )
                """.trimIndent())
                db.execSQL("""
                    CREATE TABLE bookmarks (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, bookId TEXT NOT NULL,
                        anchor TEXT NOT NULL, locator TEXT NOT NULL, label TEXT NOT NULL,
                        FOREIGN KEY(bookId) REFERENCES books(id) ON DELETE CASCADE
                    )
                """.trimIndent())
                db.execSQL("CREATE UNIQUE INDEX index_bookmarks_bookId_anchor ON bookmarks (bookId, anchor)")
                db.execSQL("INSERT INTO books VALUES ('b1', 'Harbour', 'Author', 'EPUB', 10, NULL, 0.2, 0, 1, 20, 1)")
                db.execSQL("INSERT INTO bookmarks (bookId, anchor, locator, label) VALUES ('b1', 'a1', '{}', 'Saved spot')")
                db.version = 6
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
                    assertEquals("Harbour", migrated.books().find("b1")?.title)
                    assertEquals(listOf("Saved spot"), migrated.books().observeBookmarks("b1").first().map { it.label })
                    migrated.books().insertHighlight(
                        Highlight("b1", "h1", "ch1.xhtml", "{}", "Quoted line", "My note", HighlightColor.BLUE.name, "Ch 1")
                    )
                    val saved = migrated.books().observeHighlights("b1").first()
                    assertEquals(1, saved.size)
                    assertEquals("My note", saved.single().note)
                    assertEquals(HighlightColor.BLUE.name, saved.single().color)
                }
            } finally {
                migrated.close()
            }
        } finally {
            app.deleteDatabase(dbName)
        }
    }

    @Test
    fun epubPagedHighlightNoteEditAndTapInContinuousMode() {
        val original = Appearance.load(app)
        val book = uniqueEpub("hl-paged")
        try {
            original.copy(textMode = ReadingMode.PAGED, percent = 100).save(app)
            resetToFirstChapter(book)

            open(book).use { scene ->
                val wordPoint = findWebWordPoint(scene, "lantern")
                longPress(wordPoint)
                findActionMenuItem("Highlight").click()

                control(By.text("Highlight & note"))
                control(By.desc("Green highlight")).click()
                val noteField = control(By.clazz("android.widget.EditText"))
                noteField.text = "Watchman clue"
                control(By.text("Save")).click()

                val saved = awaitHighlights(book, expectedCount = 1).single()
                assertEquals(HighlightColor.GREEN.name, saved.color)
                assertEquals("Watchman clue", saved.note)
                assertTrue("Expected lantern in quote '${saved.quote}'", saved.quote.contains("lantern", ignoreCase = true))

                // Verify tapping the rendered Readium highlight in Paged mode opens Edit highlight directly.
                SystemClock.sleep(500)
                val highlightedWordPoint = findWebWordPoint(scene, "lantern")
                device.click(highlightedWordPoint.x, highlightedWordPoint.y)
                control(By.text("Edit highlight"))
                control(By.text("Watchman clue"))
                control(By.text("Cancel")).click()
                assertTrue(device.wait(Until.gone(By.text("Edit highlight")), 5_000))

                // Verify Bookmarks & notes dialog shows Highlights tab, note, filter, and Edit flow.
                revealReaderControls(device)
                control(By.desc("Bookmarks")).click()
                control(By.text("Highlights")).click()
                control(By.text("Watchman clue"))
                control(By.text("With notes (1)"))

                control(By.text("Edit")).click()
                control(By.text("Edit highlight"))
                control(By.desc("Blue highlight")).click()
                val editField = control(By.clazz("android.widget.EditText"))
                editField.text = "Updated clue"
                control(By.text("Save")).click()
                control(By.text("Updated clue"))
                control(By.text("Close")).click()

                val updated = awaitHighlightMatching(book) { it.note == "Updated clue" && it.color == HighlightColor.BLUE.name }
                assertEquals("Updated clue", updated.note)
            }

            // Reopen in Continuous scroll mode at larger font and verify highlight renders & is tappable on the page.
            original.copy(textMode = ReadingMode.CONTINUOUS, percent = 135).save(app)
            open(book).use { scene ->
                assertScrollHighlightRendered(scene)
                val highlightPoint = findScrollHighlightPoint(scene)
                device.click(highlightPoint.x, highlightPoint.y)

                control(By.text("Edit highlight"))
                control(By.text("Updated clue"))
                control(By.text("Delete")).click()

                awaitHighlights(book, expectedCount = 0)
            }
        } finally {
            clearBookAnnotations(book)
            original.save(app)
        }
    }

    @Test
    fun epubContinuousHighlightJumpsAcrossChaptersAndFontChangesWithBackPill() {
        val original = Appearance.load(app)
        val source = File.createTempFile("hl-jump-", ".txt", app.cacheDir)
        source.writeText(
            "Opening harbor paragraph. ".repeat(1_200) +
                "\nSecond section beacon paragraph. ".repeat(400) +
                "Unique lighthouse lantern phrase for jump verification. " +
                "Closing tide notes. ".repeat(300)
        )
        val epubFile = File.createTempFile("hl-jump-", ".epub", app.cacheDir)
        PlainText.writePublication(source, epubFile, Book(source.nameWithoutExtension, "Jump Highlights", "Tester", "EPUB", 0))
        val book = runBlocking { app.library.import(Uri.fromFile(epubFile)) }
        try {
            val (firstLoc, lastLoc) = runBlocking {
                val pub = app.library.open(book)
                try {
                    requireNotNull(pub.locatorFromLink(pub.readingOrder.first())) to
                        requireNotNull(pub.locatorFromLink(pub.readingOrder.last()))
                } finally {
                    pub.close()
                }
            }
            original.copy(textMode = ReadingMode.CONTINUOUS, percent = 100).save(app)
            runBlocking { app.library.books.savePosition(book.id, lastLoc.toJSON().toString(), 0.7) }

            open(book).use { scene ->
                // Scroll until "lighthouse" is visible if needed, or find a visible word in this section.
                val wordPoint = findWebWordPoint(scene, "beacon")
                longPress(wordPoint)
                findActionMenuItem("Highlight").click()
                control(By.desc("Pink highlight")).click()
                control(By.text("Save")).click()
                awaitHighlights(book, expectedCount = 1)
            }

            // Reopen in Paged mode at 150% font size from chapter 1, jump via Highlights tab, verify word visible & Back pill.
            original.copy(textMode = ReadingMode.PAGED, percent = 150).save(app)
            runBlocking { app.library.books.savePosition(book.id, firstLoc.toJSON().toString(), 0.0) }

            open(book).use { scene ->
                revealReaderControls(device)
                control(By.desc("Bookmarks")).click()
                control(By.text("Highlights")).click()
                val saved = runBlocking { app.library.books.observeHighlights(book.id).first().single() }
                control(By.text(saved.quote)).click()

                assertWordVisibleInWebView(scene, "beacon")
                assertNotNull(
                    "Expected Back return pill after jumping to highlight",
                    device.wait(Until.findObject(By.textStartsWith("Back to ")), 10_000),
                )
            }
        } finally {
            clearBookAnnotations(book)
            original.save(app)
            source.delete()
            epubFile.delete()
        }
    }

    @Test
    fun plainTextHighlightAndOfflineExportMarkdownAndPlainText() {
        val original = Appearance.load(app)
        val txtFile = File(app.cacheDir, "export-sample-${System.currentTimeMillis()}.txt")
        txtFile.writeText("Quiet harbor lantern glowing at dusk.\nSteady waves along the stone pier.\n")
        val book = runBlocking { app.library.import(Uri.fromFile(txtFile)) }
        val exportedMdFile = File(app.cacheDir, "verified-export-${System.currentTimeMillis()}.md")
        val exportedTxtFile = File(app.cacheDir, "verified-export-${System.currentTimeMillis()}.txt")
        try {
            original.copy(textMode = ReadingMode.PAGED, percent = 100).save(app)
            resetToFirstChapter(book)

            open(book).use { scene ->
                val wordPoint = findWebWordPoint(scene, "lantern")
                longPress(wordPoint)
                findActionMenuItem("Highlight").click()
                control(By.desc("Purple highlight")).click()
                val noteField = control(By.clazz("android.widget.EditText"))
                noteField.text = "Remember harbor dusk image"
                control(By.text("Save")).click()
                awaitHighlights(book, expectedCount = 1)

                revealReaderControls(device)
                control(By.desc("Bookmarks")).click()
                control(By.text("Save this spot")).click()
                control(By.text("Bookmark saved."))

                // Export as Markdown
                val capturedMd = AtomicReference<Pair<String, String>?>(null)
                NotesExporter.exportLauncherOverride = { format, fileName, content ->
                    assertEquals(ExportFormat.MARKDOWN, format)
                    assertTrue(fileName.endsWith(".md"))
                    assertTrue(NotesExporter.writeToUri(app.contentResolver, Uri.fromFile(exportedMdFile), content).isSuccess)
                    capturedMd.set(fileName to content)
                }
                control(By.text("Export")).click()
                control(By.text("Export notes"))
                control(By.text("Markdown (.md)")).click()
                control(By.text("Save file")).click()
                control(By.text("Exported to Markdown."))

                val (_, mdContent) = requireNotNull(capturedMd.get()) { "Markdown export was not triggered" }
                assertEquals(mdContent, exportedMdFile.readText(Charsets.UTF_8))
                assertTrue(mdContent.contains("# ${book.title}"))
                assertTrue(mdContent.contains("Purple"))
                assertTrue(mdContent.contains("Remember harbor dusk image"))
                assertTrue(mdContent.contains("## Bookmarks"))

                // Export as Plain text
                val capturedTxt = AtomicReference<Pair<String, String>?>(null)
                NotesExporter.exportLauncherOverride = { format, fileName, content ->
                    assertEquals(ExportFormat.PLAIN_TEXT, format)
                    assertTrue(fileName.endsWith(".txt"))
                    assertTrue(NotesExporter.writeToUri(app.contentResolver, Uri.fromFile(exportedTxtFile), content).isSuccess)
                    capturedTxt.set(fileName to content)
                }
                control(By.text("Export")).click()
                control(By.text("Plain text (.txt)")).click()
                control(By.text("Save file")).click()
                control(By.text("Exported to plain text."))

                val (_, txtContent) = requireNotNull(capturedTxt.get()) { "Plain text export was not triggered" }
                assertEquals(txtContent, exportedTxtFile.readText(Charsets.UTF_8))
                assertTrue(txtContent.contains("HIGHLIGHTS & NOTES"))
                assertTrue(txtContent.contains("Color: Purple"))
                assertTrue(txtContent.contains("Note: Remember harbor dusk image"))
                assertTrue(txtContent.contains("BOOKMARKS"))

                // Copy all as Markdown
                NotesExporter.exportLauncherOverride = null
                control(By.text("Export")).click()
                control(By.text("Copy all")).click()
                control(By.text("Copied notes as Markdown."))

                var clipboardText = ""
                scene.onActivity { activity ->
                    val cm = activity.getSystemService(ClipboardManager::class.java)
                    clipboardText = cm?.primaryClip?.getItemAt(0)?.coerceToText(activity)?.toString().orEmpty()
                }
                assertTrue(clipboardText.contains("Remember harbor dusk image"))
                control(By.text("Close")).click()
            }
        } finally {
            NotesExporter.exportLauncherOverride = null
            clearBookAnnotations(book)
            txtFile.delete()
            exportedMdFile.delete()
            exportedTxtFile.delete()
            original.save(app)
        }
    }

    private fun uniqueEpub(prefix: String): Book {
        val txt = File.createTempFile("$prefix-", ".txt", app.cacheDir)
        txt.writeText(
            "Bright lantern glowing beside the quiet stone harbour station. " +
                "The watchman logged every passing vessel before midnight. ".repeat(12) +
                "Ref ${System.nanoTime()}."
        )
        val epub = File.createTempFile("$prefix-", ".epub", app.cacheDir)
        try {
            PlainText.writePublication(txt, epub, Book(txt.nameWithoutExtension, "Harbour Notes", "Author", "EPUB", 0))
            return runBlocking { app.library.import(Uri.fromFile(epub)) }
        } finally {
            txt.delete()
            epub.delete()
        }
    }

    private fun clearBookAnnotations(book: Book) {
        runBlocking {
            app.library.books.observeHighlights(book.id).first().forEach { app.library.books.deleteHighlight(it) }
            app.library.books.observeBookmarks(book.id).first().forEach { app.library.books.deleteBookmark(it) }
            app.library.removeFromShelf(setOf(book.id))
        }
    }

    private fun resetToFirstChapter(book: Book) {
        runBlocking {
            val publication = app.library.open(book)
            try {
                val start = requireNotNull(publication.locatorFromLink(publication.readingOrder.first()))
                app.library.books.savePosition(book.id, start.toJSON().toString(), 0.0)
            } finally {
                publication.close()
            }
        }
    }

    private fun open(book: Book): ActivityScenario<ReaderActivity> =
        ActivityScenario.launch(Intent(app, ReaderActivity::class.java).putExtra(ReaderActivity.BOOK_ID, book.id))

    private fun longPress(point: Point) {
        device.swipe(point.x, point.y, point.x, point.y, 120)
    }

    private fun control(selector: BySelector, timeoutMs: Long = 15_000): UiObject2 =
        requireNotNull(device.wait(Until.findObject(selector), timeoutMs)) { "Missing $selector" }

    private fun findActionMenuItem(label: String, timeoutMs: Long = 10_000): UiObject2 {
        device.wait(Until.findObject(By.text(label)), minOf(timeoutMs, 3_000))?.let { return it }
        device.wait(Until.findObject(By.descContains("More")), 2_000)?.click()
        return requireNotNull(device.wait(Until.findObject(By.text(label)), timeoutMs)) {
            "Missing '$label' in selection menu"
        }
    }

    private fun awaitHighlights(book: Book, expectedCount: Int): List<Highlight> {
        val deadline = SystemClock.elapsedRealtime() + 10_000
        var latest = emptyList<Highlight>()
        while (SystemClock.elapsedRealtime() < deadline) {
            latest = runBlocking { app.library.books.observeHighlights(book.id).first() }
            if (latest.size == expectedCount) return latest
            SystemClock.sleep(100)
        }
        fail("Expected $expectedCount highlights, got ${latest.size}")
        error("Unreachable")
    }

    private fun awaitHighlightMatching(book: Book, predicate: (Highlight) -> Boolean): Highlight {
        val deadline = SystemClock.elapsedRealtime() + 10_000
        while (SystemClock.elapsedRealtime() < deadline) {
            val match = runBlocking { app.library.books.observeHighlights(book.id).first() }.firstOrNull(predicate)
            if (match != null) return match
            SystemClock.sleep(100)
        }
        fail("Timed out waiting for highlight update")
        error("Unreachable")
    }

    private fun assertScrollHighlightRendered(scene: ActivityScenario<ReaderActivity>) {
        val rendered = AtomicBoolean(false)
        val deadline = SystemClock.elapsedRealtime() + 15_000
        while (!rendered.get() && SystemClock.elapsedRealtime() < deadline) {
            scene.onActivity { activity ->
                (activity.window.decorView as ViewGroup).descendants.filterIsInstance<EpubScrollView>()
                    .firstOrNull { it.isShown }?.evaluateJavascript(
                        "document.querySelectorAll('.user-highlights > div').length > 0"
                    ) { if (it == "true") rendered.set(true) }
            }
            if (!rendered.get()) SystemClock.sleep(150)
        }
        assertTrue("Expected highlight overlay box in EpubScrollView", rendered.get())
    }

    private fun findScrollHighlightPoint(scene: ActivityScenario<ReaderActivity>): Point {
        val script = """
            (() => {
                const box = document.querySelector('.user-highlights > div');
                if (!box) return "";
                const r = box.getBoundingClientRect();
                if (r.width <= 0 || r.height <= 0) return "";
                return JSON.stringify({
                    xRatio: (r.left + r.width / 2) / window.innerWidth,
                    yRatio: (r.top + r.height / 2) / window.innerHeight
                });
            })()
        """.trimIndent()
        val deadline = SystemClock.elapsedRealtime() + 10_000
        while (SystemClock.elapsedRealtime() < deadline) {
            val found = AtomicReference<Point?>(null)
            val latch = CountDownLatch(1)
            scene.onActivity { activity ->
                val scroll = (activity.window.decorView as ViewGroup).descendants.filterIsInstance<EpubScrollView>()
                    .firstOrNull { it.isShown }
                if (scroll == null) {
                    latch.countDown()
                    return@onActivity
                }
                scroll.evaluateJavascript(script) { raw ->
                    val decoded = TextLookup.decodeJsString(raw)
                    if (decoded.startsWith("{")) {
                        val json = JSONObject(decoded)
                        val loc = IntArray(2)
                        scroll.getLocationOnScreen(loc)
                        found.set(
                            Point(
                                (loc[0] + json.getDouble("xRatio") * scroll.width).roundToInt(),
                                (loc[1] + json.getDouble("yRatio") * scroll.height).roundToInt(),
                            )
                        )
                    }
                    latch.countDown()
                }
            }
            latch.await(3, TimeUnit.SECONDS)
            found.get()?.let { return it }
            SystemClock.sleep(150)
        }
        fail("Could not find rendered highlight coordinates in EpubScrollView")
        error("Unreachable")
    }

    private fun assertWordVisibleInWebView(scene: ActivityScenario<ReaderActivity>, word: String) {
        val point = findWebWordPoint(scene, word)
        assertTrue(point.x > 0 && point.y > 0)
    }

    private fun findWebWordPoint(scene: ActivityScenario<ReaderActivity>, word: String): Point {
        val script = """
            (() => {
                const target = ${JSONObject.quote(word)};
                function locateInDoc(doc, offsetX, offsetY) {
                    if (!doc || !doc.body) return null;
                    const walker = doc.createTreeWalker(doc.body, NodeFilter.SHOW_TEXT);
                    let node;
                    while ((node = walker.nextNode())) {
                        const text = node.nodeValue || "";
                        const idx = text.toLowerCase().indexOf(target.toLowerCase());
                        if (idx < 0) continue;
                        const range = doc.createRange();
                        range.setStart(node, idx);
                        range.setEnd(node, idx + target.length);
                        const rect = range.getBoundingClientRect();
                        if (rect.width <= 0 || rect.height <= 0) continue;
                        const xRatio = (offsetX + rect.left + rect.width / 2) / window.innerWidth;
                        const yRatio = (offsetY + rect.top + rect.height / 2) / window.innerHeight;
                        if (xRatio > 0.01 && xRatio < 0.99 && yRatio > 0.01 && yRatio < 0.99) {
                            return JSON.stringify({xRatio, yRatio});
                        }
                    }
                    return null;
                }
                const direct = locateInDoc(document, 0, 0);
                if (direct) return direct;
                for (const frame of document.querySelectorAll('iframe')) {
                    try {
                        const fRect = frame.getBoundingClientRect();
                        const hit = locateInDoc(frame.contentDocument, fRect.left, fRect.top);
                        if (hit) return hit;
                    } catch (_) {}
                }
                return null;
            })()
        """.trimIndent()
        val deadline = SystemClock.elapsedRealtime() + 20_000
        while (SystemClock.elapsedRealtime() < deadline) {
            val found = AtomicReference<Point?>(null)
            val latch = CountDownLatch(1)
            scene.onActivity { activity ->
                val webViews = (activity.window.decorView as ViewGroup).descendants
                    .filterIsInstance<WebView>().filter { it.isShown }.toList()
                if (webViews.isEmpty()) {
                    latch.countDown()
                    return@onActivity
                }
                var remaining = webViews.size
                for (wv in webViews) {
                    wv.evaluateJavascript(script) { raw ->
                        val decoded = TextLookup.decodeJsString(raw)
                        if (decoded.startsWith("{")) {
                            val json = JSONObject(decoded)
                            val loc = IntArray(2)
                            wv.getLocationOnScreen(loc)
                            found.compareAndSet(
                                null,
                                Point(
                                    (loc[0] + json.getDouble("xRatio") * wv.width).roundToInt(),
                                    (loc[1] + json.getDouble("yRatio") * wv.height).roundToInt(),
                                )
                            )
                        }
                        remaining--
                        if (remaining == 0) latch.countDown()
                    }
                }
            }
            latch.await(3, TimeUnit.SECONDS)
            found.get()?.let { return it }
            SystemClock.sleep(200)
        }
        fail("Could not find visible WebView coordinates for word '$word'")
        error("Unreachable")
    }
}
