package com.sigmoid1723.bookreader

import android.content.Intent
import android.graphics.Point
import android.graphics.RectF
import android.net.Uri
import android.os.SystemClock
import android.view.ViewGroup
import androidx.core.view.descendants
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PdfHighlightsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as BookreaderApp
    private val device = UiDevice.getInstance(instrumentation)

    @Test
    fun pdfHighlightGeometryParsingHitTestingAndReadingOrderSort() {
        val sel = PdfTextSelection(
            page = 2,
            text = "River survey measurement",
            range = 14..37,
            rects = listOf(RectF(0.10f, 0.25f, 0.60f, 0.28f), RectF(0.10f, 0.29f, 0.40f, 0.32f)),
            isSentence = true,
        )
        val anchor = PdfHighlights.anchorFor(sel.page, sel.range)
        val locator = PdfHighlights.locatorJson(sel)
        val hPage2Late = Highlight(
            bookId = "pdf-1",
            anchor = anchor,
            href = PdfHighlights.hrefFor(2),
            locator = locator,
            quote = sel.text,
            note = "Key gauge note",
            color = HighlightColor.GREEN.name,
            chapter = PdfHighlights.chapterLabel(2),
            createdAt = 100L,
            id = 1L,
        )
        val parsed = requireNotNull(PdfHighlights.parse(hPage2Late))
        assertEquals(2, parsed.page)
        assertEquals(14, parsed.startOffset)
        assertEquals(2, parsed.rects.size)
        val bounds = requireNotNull(parsed.boundingRect())
        assertEquals(0.10f, bounds.left, 1e-4f)
        assertEquals(0.25f, bounds.top, 1e-4f)
        assertEquals(0.60f, bounds.right, 1e-4f)
        assertEquals(0.32f, bounds.bottom, 1e-4f)

        // Smaller overlapping highlight wins hit-test; outside points miss.
        val wordSel = PdfTextSelection(
            page = 2,
            text = "survey",
            range = 20..25,
            rects = listOf(RectF(0.20f, 0.25f, 0.32f, 0.28f)),
            isSentence = false,
        )
        val hWord = hPage2Late.copy(
            anchor = PdfHighlights.anchorFor(2, wordSel.range),
            locator = PdfHighlights.locatorJson(wordSel),
            quote = "survey",
            id = 2L,
        )
        val grouped = PdfHighlights.groupByPage(listOf(hPage2Late, hWord))
        assertEquals(hWord.id, PdfHighlights.hitTest(grouped[2].orEmpty(), 0.25f, 0.265f)?.id)
        assertEquals(hPage2Late.id, PdfHighlights.hitTest(grouped[2].orEmpty(), 0.50f, 0.265f)?.id)
        assertNull(PdfHighlights.hitTest(grouped[2].orEmpty(), 0.90f, 0.90f))

        // Reading order sorts by page number, then character offset.
        val hPage1 = hPage2Late.copy(
            anchor = PdfHighlights.anchorFor(1, 5..12),
            href = PdfHighlights.hrefFor(1),
            locator = PdfHighlights.locatorJson(
                PdfTextSelection(1, "Opening", 5..12, listOf(RectF(0.1f, 0.1f, 0.3f, 0.13f)))
            ),
            chapter = PdfHighlights.chapterLabel(1),
            createdAt = 500L,
            id = 3L,
        )
        val hPage2Early = hPage2Late.copy(
            anchor = PdfHighlights.anchorFor(2, 1..6),
            locator = PdfHighlights.locatorJson(
                PdfTextSelection(2, "First", 1..6, listOf(RectF(0.1f, 0.1f, 0.2f, 0.13f)))
            ),
            createdAt = 400L,
            id = 4L,
        )
        val sorted = NotesExporter.sortForReadingOrder(listOf(hPage2Late, hPage1, hPage2Early), publication = null)
        assertEquals(listOf(3L, 4L, 1L), sorted.map { it.id })
    }

    @Test
    fun pdfHighlightNoteTapEditJumpAndOfflineExportAcrossModes() {
        val original = Appearance.load(app)
        val pdf = fixture("river-survey.pdf")
        try {
            clearBookAnnotations(pdf.id)
            original.copy(pdfMode = ReadingMode.CONTINUOUS).save(app)
            runBlocking { app.library.books.savePosition(pdf.id, "1", 1.0 / 3) }

            val page1Text = PdfSpeech.layout(app, app.library.file(pdf), 1)
            val wordSelection = findSamplePdfWord(page1Text, page = 1)
            val sentenceSelection = requireNotNull(page1Text.sentenceSelectionAt(1, wordSelection.range))

            open(pdf).use { scene ->
                val targetPoint = findPdfSelectionPoint(scene, wordSelection)
                longPress(targetPoint)
                findActionMenuItem("Sentence").click()
                assertTrue(device.wait(Until.gone(By.text("Sentence")), 5_000))
                findActionMenuItem("Highlight").click()

                control(By.text("Highlight & note"))
                control(By.text("Page 1"))
                control(By.desc("Green highlight")).click()
                val noteField = control(By.clazz("android.widget.EditText"))
                noteField.text = "Continuous PDF highlight note"
                control(By.text("Save")).click()
                assertTrue(device.wait(Until.gone(By.text("Highlight & note")), 5_000))

                val saved = awaitHighlights(pdf.id, expectedCount = 1).single()
                assertEquals(HighlightColor.GREEN.name, saved.color)
                assertEquals("Continuous PDF highlight note", saved.note)
                assertEquals("Page 1", saved.chapter)
                assertEquals(sentenceSelection.text, saved.quote)
                assertTrue(PdfHighlights.parse(saved)?.rects.orEmpty().isNotEmpty())

                // Tap the highlighted passage while reading silently to open the editor directly.
                val tapPoint = findPdfSelectionPoint(scene, wordSelection)
                device.click(tapPoint.x, tapPoint.y)
                control(By.text("Edit highlight"))
                control(By.desc("Purple highlight")).click()
                val editNoteField = control(By.clazz("android.widget.EditText"))
                editNoteField.text = "Edited PDF note"
                control(By.text("Save")).click()
                assertTrue(device.wait(Until.gone(By.text("Edit highlight")), 5_000))

                val deadline = SystemClock.elapsedRealtime() + 5_000
                var updated = saved
                while (SystemClock.elapsedRealtime() < deadline) {
                    updated = runBlocking { app.library.books.observeHighlights(pdf.id).first() }.single()
                    if (updated.color == HighlightColor.PURPLE.name && updated.note == "Edited PDF note") break
                    SystemClock.sleep(100)
                }
                assertEquals(HighlightColor.PURPLE.name, updated.color)
                assertEquals("Edited PDF note", updated.note)

                // Switch to Paged mode and verify tap-to-edit still works cleanly.
                revealReaderControls(device)
                control(By.text("Appearance")).click()
                control(By.text("Paged")).click()
                control(By.text("Apply")).click()
                assertTrue(device.wait(Until.gone(By.text("Apply")), 5_000))
                assertTrue(device.wait(Until.hasObject(By.desc("PDF page 1 of 3")), 15_000))
                SystemClock.sleep(600)
                device.waitForIdle()

                val pagedTap = findPdfSelectionPoint(scene, wordSelection)
                device.click(pagedTap.x, pagedTap.y)
                control(By.text("Edit highlight"))
                control(By.text("Cancel")).click()
                assertTrue(device.wait(Until.gone(By.text("Edit highlight")), 5_000))

                // Jump to page 3, then use Bookmarks & notes -> Highlights to jump back to page 1 with Back pill.
                revealReaderControls(device)
                control(By.text("1 / 3")).click()
                val pageField = control(By.clazz("android.widget.EditText"))
                pageField.text = "3"
                control(By.text("Go")).click()
                control(By.text("3 / 3"))

                control(By.desc("Bookmarks")).click()
                control(By.text("Bookmarks & notes"))
                control(By.text("Highlights")).click()
                control(By.text("Page 1"))
                control(By.text("Edited PDF note"))
                control(By.text("With notes (1)")).click()
                control(By.text("Edited PDF note"))

                // Export PDF highlights as Markdown via offline exporter.
                val exportedMd = AtomicReference<Triple<ExportFormat, String, String>?>(null)
                NotesExporter.exportLauncherOverride = { format, fileName, content ->
                    exportedMd.set(Triple(format, fileName, content))
                }
                control(By.text("Export")).click()
                control(By.text("Save file")).click()
                val md = awaitRef(exportedMd, "PDF Markdown export")
                assertEquals(ExportFormat.MARKDOWN, md.first)
                assertTrue(md.third.contains("### Page 1"))
                assertTrue(md.third.contains(sentenceSelection.text))
                assertTrue(md.third.contains("Purple"))
                assertTrue(md.third.contains("Edited PDF note"))
                NotesExporter.exportLauncherOverride = null

                // Tap highlight card to jump to Page 1 with Back to Page 3 return pill.
                control(By.text("Edited PDF note")).click()
                assertTrue(device.wait(Until.gone(By.text("Bookmarks & notes")), 5_000))
                control(By.text("Back to Page 3"))
                revealReaderControls(device)
                control(By.text("1 / 3"))

                // Delete the highlight from the Highlights list and verify removal.
                control(By.desc("Bookmarks")).click()
                control(By.text("Highlights")).click()
                control(By.text("Remove")).click()
                val afterDelete = awaitHighlights(pdf.id, expectedCount = 0)
                assertTrue(afterDelete.isEmpty())
                control(By.text("Close")).click()
            }
        } finally {
            NotesExporter.exportLauncherOverride = null
            clearBookAnnotations(pdf.id)
            original.save(app)
        }
    }

    @Test
    fun scannedPdfOcrHighlightPersistsAcrossReopen() {
        val original = Appearance.load(app)
        val scan = fixture("scan.pdf")
        try {
            clearBookAnnotations(scan.id)
            original.copy(pdfMode = ReadingMode.CONTINUOUS).save(app)
            runBlocking { app.library.books.savePosition(scan.id, "1", 1.0 / 3) }

            val ocrText = PdfSpeech.layout(app, app.library.file(scan), 1)
            val wordSelection = findSamplePdfWord(ocrText, page = 1)

            open(scan).use { scene ->
                val targetPoint = findPdfSelectionPoint(scene, wordSelection)
                longPress(targetPoint)
                findActionMenuItem("Highlight").click()
                control(By.text("Highlight & note"))
                control(By.desc("Blue highlight")).click()
                val noteField = control(By.clazz("android.widget.EditText"))
                noteField.text = "Scanned OCR note"
                control(By.text("Save")).click()
                assertTrue(device.wait(Until.gone(By.text("Highlight & note")), 5_000))

                val saved = awaitHighlights(scan.id, expectedCount = 1).single()
                assertEquals(HighlightColor.BLUE.name, saved.color)
                assertEquals("Scanned OCR note", saved.note)
                assertEquals("Page 1", saved.chapter)
            }

            // Reopen the scanned PDF and confirm the highlight & note appear in Bookmarks & notes.
            open(scan).use {
                revealReaderControls(device)
                control(By.desc("Bookmarks")).click()
                control(By.text("Highlights")).click()
                control(By.text("Scanned OCR note"))
                control(By.text("Remove")).click()
                assertTrue(awaitHighlights(scan.id, expectedCount = 0).isEmpty())
                control(By.text("Close")).click()
            }
        } finally {
            clearBookAnnotations(scan.id)
            original.save(app)
        }
    }

    private fun fixture(asset: String): Book {
        val file = File(app.cacheDir, "pdf-hl-$asset")
        instrumentation.context.assets.open(asset).use { input ->
            file.outputStream().use { input.copyTo(it) }
        }
        return try {
            runBlocking { app.library.import(Uri.fromFile(file)) }
        } finally {
            file.delete()
        }
    }

    private fun open(book: Book): ActivityScenario<ReaderActivity> =
        ActivityScenario.launch<ReaderActivity>(
            Intent(app, ReaderActivity::class.java).putExtra(ReaderActivity.BOOK_ID, book.id)
        ).also {
            assertTrue(
                "PDF view did not become ready",
                device.wait(Until.hasObject(By.descStartsWith("PDF page ")), 15_000),
            )
            SystemClock.sleep(400)
        }

    private fun findSamplePdfWord(pageText: PdfPageText, page: Int): PdfTextSelection {
        for (yi in 5..95 step 3) {
            for (xi in 5..95 step 3) {
                val candidate = pageText.wordAt(page, xi / 100f, yi / 100f)
                if (candidate != null && candidate.text.length >= 4 && candidate.rects.isNotEmpty()) {
                    return candidate
                }
            }
        }
        throw AssertionError("Could not locate selectable word in PDF page $page")
    }

    private fun findPdfSelectionPoint(scene: ActivityScenario<ReaderActivity>, selection: PdfTextSelection): Point {
        val ref = AtomicReference<Point?>(null)
        val deadline = SystemClock.elapsedRealtime() + 10_000
        while (SystemClock.elapsedRealtime() < deadline) {
            scene.onActivity { activity ->
                val pdfView = (activity.window.decorView as ViewGroup).descendants
                    .filterIsInstance<PdfReadingView>().firstOrNull() ?: return@onActivity
                val viewRect = pdfView.selectionViewRect(selection.page, selection.rects) ?: return@onActivity
                if (viewRect.width() > 0 && viewRect.height() > 0) {
                    val loc = IntArray(2)
                    pdfView.getLocationOnScreen(loc)
                    ref.set(Point(loc[0] + viewRect.centerX(), loc[1] + viewRect.centerY()))
                }
            }
            ref.get()?.let { return it }
            SystemClock.sleep(150)
        }
        throw AssertionError("Could not compute screen coordinates for PDF selection '${selection.text}'")
    }

    private fun longPress(point: Point) {
        device.swipe(point.x, point.y, point.x, point.y, 45)
        device.waitForIdle()
    }

    private fun findActionMenuItem(label: String): UiObject2 {
        device.wait(Until.findObject(By.text(label)), 4_000)?.let { return it }
        val overflow = device.wait(Until.findObject(By.descContains("More")), 2_000)
        if (overflow != null) {
            overflow.click()
            device.wait(Until.findObject(By.text(label)), 4_000)?.let { return it }
        }
        throw AssertionError("Missing floating action menu item '$label'")
    }

    private fun clearBookAnnotations(bookId: String) {
        runBlocking {
            app.library.books.observeHighlights(bookId).first().forEach { app.library.books.deleteHighlight(it) }
            app.library.books.observeBookmarks(bookId).first().forEach { app.library.books.deleteBookmark(it) }
        }
    }

    private fun awaitHighlights(bookId: String, expectedCount: Int): List<Highlight> {
        val deadline = SystemClock.elapsedRealtime() + 8_000
        var latest = emptyList<Highlight>()
        while (SystemClock.elapsedRealtime() < deadline) {
            latest = runBlocking { app.library.books.observeHighlights(bookId).first() }
            if (latest.size == expectedCount) return latest
            SystemClock.sleep(100)
        }
        throw AssertionError("Expected $expectedCount highlights for $bookId, found ${latest.size}")
    }

    private fun <T> awaitRef(ref: AtomicReference<T?>, label: String): T {
        val deadline = SystemClock.elapsedRealtime() + 8_000
        while (SystemClock.elapsedRealtime() < deadline) {
            ref.get()?.let { return it }
            SystemClock.sleep(100)
        }
        throw AssertionError("Timed out waiting for $label")
    }

    private fun control(selector: BySelector, timeoutMs: Long = 10_000): UiObject2 =
        device.wait(Until.findObject(selector), timeoutMs)
            ?: throw AssertionError("Expected UI control matching $selector within ${timeoutMs}ms")
}
