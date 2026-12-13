package com.sigmoid1723.bookreader

import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.view.ViewGroup
import android.webkit.WebView
import androidx.core.view.descendants
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.regex.Pattern
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProgressScrubberAndJumpHistoryTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as BookreaderApp
    private val device = UiDevice.getInstance(instrumentation)

    @Test
    fun sectionSearchPreservesTheFirstMatchingBoundary() {
        val length = BookReadingLength(doubleArrayOf(0.0, 4.0, 0.0, 6.0, 0.0))
        for (target in listOf(0.0, 1.0, 4.0, 4.01, 9.0, 10.0)) {
            val expected = length.sectionUnits.indices.first { length.prefixUnits[it + 1] >= target }
            assertEquals(expected, length.sectionForUnits(target))
        }
    }

    @Test
    fun scrubberMathAndJumpHistoryLogicCoverEdges() {
        val history = JumpHistory()
        assertFalse(history.canReturn)
        assertNull(history.current)
        assertNull(history.pop())

        val first = JumpOrigin(pdfPage = 1, label = "Page 1", progress = 0.1)
        history.push(first)
        assertTrue(history.canReturn)
        assertEquals(1, history.depth)
        // Duplicate consecutive pushes are ignored.
        history.push(JumpOrigin(pdfPage = 1, label = "Page 1", progress = 0.1))
        assertEquals(1, history.depth)

        for (i in 2..15) {
            history.push(JumpOrigin(pdfPage = i, label = "Page $i", progress = i / 15.0))
        }
        assertEquals(JumpHistory.MAX_ENTRIES, history.depth)
        assertEquals("Page 15", history.current?.label)

        val restored = JumpHistory()
        restored.restoreFromJson(history.toJsonString())
        assertEquals(JumpHistory.MAX_ENTRIES, restored.depth)
        assertEquals(15, restored.pop()?.pdfPage)
        assertEquals(14, restored.current?.pdfPage)
        restored.clear()
        assertFalse(restored.canReturn)

        // PDF slider mapping covers 1-page, 3-page, and large documents cleanly.
        assertEquals(1f, ReaderScrubberMath.pdfSliderValue(1, 1), 0.001f)
        assertEquals(1, ReaderScrubberMath.pdfPageForSlider(0.5f, 1))
        assertEquals(0f, ReaderScrubberMath.pdfSliderValue(1, 3), 0.001f)
        assertEquals(0.5f, ReaderScrubberMath.pdfSliderValue(2, 3), 0.001f)
        assertEquals(1f, ReaderScrubberMath.pdfSliderValue(3, 3), 0.001f)
        assertEquals(1, ReaderScrubberMath.pdfPageForSlider(0.05f, 3))
        assertEquals(2, ReaderScrubberMath.pdfPageForSlider(0.5f, 3))
        assertEquals(3, ReaderScrubberMath.pdfPageForSlider(0.95f, 3))
        assertEquals(100, ReaderScrubberMath.pdfPageForSlider(1f, 100))

        // Continuous section mapping clamps cleanly at start and end.
        assertEquals(0 to 0.0, ReaderScrubberMath.continuousSectionForFraction(0.0, 4))
        assertEquals(2 to 0.0, ReaderScrubberMath.continuousSectionForFraction(0.5, 4))
        assertEquals(3 to 1.0, ReaderScrubberMath.continuousSectionForFraction(1.0, 4))

        // Remaining time estimates scale with speed, show seconds for short texts, and return null when empty.
        val longBook = BookReadingLength(doubleArrayOf(18_600.0, 18_600.0)) // 37,200 units = 40m at 1x
        assertEquals("40m left", ReaderScrubberMath.estimatedRemaining(longBook, 0.0, 1.0))
        assertEquals("20m left", ReaderScrubberMath.estimatedRemaining(longBook, 18_600.0, 1.0))
        assertEquals("10m left", ReaderScrubberMath.estimatedRemaining(longBook, 18_600.0, 2.0))
        assertEquals("Done", ReaderScrubberMath.estimatedRemaining(longBook, 37_200.0, 1.0))

        val shortBook = BookReadingLength(doubleArrayOf(465.0)) // ~30s at 1x
        assertEquals("30s left", ReaderScrubberMath.estimatedRemaining(shortBook, 0.0, 1.0))

        val scannedBook = BookReadingLength(doubleArrayOf(0.0, 0.0))
        assertNull(ReaderScrubberMath.estimatedRemaining(scannedBook, 0.0, 1.0))
    }

    @Test
    fun epubScrubberUpdatesProgressTimeRemainingAndSupportsOneTapReturnInBothModes() = withBook("epub", { file ->
        copyAsset("harbour.epub", file)
    }) { book ->
        val original = Appearance.load(app)
        try {
            for (mode in ReadingMode.entries) {
                original.copy(textMode = mode).save(app)
                resetEpubPosition(book)
                open(book).use {
                    revealReaderControls(device)
                    val slider = control(By.desc("Reading progress"))
                    val timeView = control(By.desc(Pattern.compile("^Estimated time remaining: .+")))
                    val initialTimeText = timeView.text
                    assertTrue("Expected time remaining label in $mode, got $initialTimeText",
                        initialTimeText.endsWith("left"))

                    val bounds = slider.visibleBounds
                    val startX = bounds.left + (bounds.width() * 0.10f).toInt()
                    val endX = bounds.left + (bounds.width() * 0.82f).toInt()
                    device.drag(startX, bounds.centerY(), endX, bounds.centerY(), 25)

                    await("Scrubber did not advance reading progress in $mode") {
                        (runBlocking { app.library.books.find(book.id)?.progress } ?: 0.0) >= 0.45
                    }
                    val returnPill = control(By.desc(Pattern.compile("^Return to .+")))
                    returnPill.click()

                    await("One-tap return pill did not return near book start in $mode") {
                        (runBlocking { app.library.books.find(book.id)?.progress } ?: 1.0) < 0.35
                    }
                    await("Return pill stayed visible after returning in $mode") {
                        !device.hasObject(By.desc(Pattern.compile("^Return to .+")))
                    }
                }
            }
        } finally {
            original.save(app)
        }
    }

    @Test
    fun chaptersJumpAndMultiStepHistoryReturnToPreviousSpotsInBothModes() = withBook("epub", { file ->
        copyAsset("harbour.epub", file)
    }) { book ->
        val original = Appearance.load(app)
        try {
            for (mode in ReadingMode.entries) {
                original.copy(textMode = mode).save(app)
                resetEpubPosition(book)
                open(book).use {
                    revealReaderControls(device)
                    control(By.text("Chapters")).click()
                    control(By.text("The quay")).click()
                    awaitSavedHref(book, "quay.xhtml")
                    control(By.desc("Return to Departure"))

                    control(By.text("Chapters")).click()
                    control(By.text("East wharf")).click()
                    await({ "Jump to East wharf did not advance progress in $mode: ${runBlocking { app.library.books.find(book.id)?.locator }}" }) {
                        val saved = runBlocking { app.library.books.find(book.id) }
                        val json = saved?.locator?.let(::JSONObject)
                        val href = json?.optString("href")
                        val sectionProg = json?.optJSONObject("locations")?.optDouble("progression") ?: 0.0
                        href == "quay.xhtml" && sectionProg > 0.15
                    }
                    control(By.desc("Return to The quay")).click()
                    await({ "Return pill did not return to start of The quay in $mode: ${runBlocking { app.library.books.find(book.id)?.locator }}" }) {
                        val saved = runBlocking { app.library.books.find(book.id) }
                        val json = saved?.locator?.let(::JSONObject)
                        val href = json?.optString("href")
                        val sectionProg = json?.optJSONObject("locations")?.optDouble("progression") ?: 1.0
                        href == "quay.xhtml" && sectionProg < 0.1
                    }

                    control(By.desc("Return to Departure")).click()
                    awaitSavedHref(book, "start.xhtml")
                    await("Return pill stayed visible after exhausting history in $mode") {
                        !device.hasObject(By.desc(Pattern.compile("^Return to .+")))
                    }

                    // Dismiss button clears the pill without navigating away.
                    control(By.text("Chapters")).click()
                    control(By.text("The quay")).click()
                    awaitSavedHref(book, "quay.xhtml")
                    control(By.desc("Dismiss return button")).click()
                    await("Dismiss did not hide return pill in $mode") {
                        !device.hasObject(By.desc(Pattern.compile("^Return to .+")))
                    }
                    val href = runBlocking { app.library.books.find(book.id)?.locator }
                        ?.let { JSONObject(it).getString("href") }
                    assertEquals("quay.xhtml", href)
                }
            }
        } finally {
            original.save(app)
        }
    }

    @Test
    fun internalLinkJumpShowsReturnPillInFullScreenAndReturnsInBothModes() = withBook("epub", { file ->
        copyAsset("field-notes.epub", file)
    }) { book ->
        val original = Appearance.load(app)
        try {
            for (mode in ReadingMode.entries) {
                original.copy(textMode = mode).save(app)
                resetEpubPosition(book)
                open(book).use { scene ->
                    val followed = AtomicBoolean(false)
                    await("Could not click internal link in $mode") {
                        scene.onActivity { activity ->
                            activity.findViewById<ViewGroup>(android.R.id.content).descendants
                                .filterIsInstance<WebView>()
                                .filter { it.isShown }
                                .forEach { web ->
                                    web.evaluateJavascript(
                                        """(() => {
                                            const clickIn = (doc) => {
                                                if (!doc?.body?.innerText?.includes('Rain on the station roof')) return false;
                                                const link = doc.querySelector('a[href="two.xhtml"]');
                                                if (!link) return false;
                                                link.click();
                                                return true;
                                            };
                                            return clickIn(document) || [...document.querySelectorAll('iframe')]
                                                .some(f => clickIn(f.contentDocument));
                                        })()""",
                                    ) { result -> if (result == "true") followed.set(true) }
                                }
                        }
                        followed.get()
                    }
                    awaitSavedHref(book, "two.xhtml")

                    // Return pill appears even in full-screen reading and returns to chapter one.
                    val returnPill = control(By.desc(Pattern.compile("^Return to .+")))
                    returnPill.click()
                    awaitSavedHref(book, "one.xhtml")
                    await("Return pill stayed visible after returning from link in $mode") {
                        !device.hasObject(By.desc(Pattern.compile("^Return to .+")))
                    }
                }
            }
        } finally {
            original.save(app)
        }
    }

    @Test
    fun silentSearchJumpOffersOneTapReturnAfterClosingSearch() = withBook("txt", { file ->
        file.writeText(
            "Opening ridge trail notes. ".repeat(1_500) +
                "\nThe AMBER LANTERN marks the cabin fork.",
        )
    }) { book ->
        val original = Appearance.load(app)
        try {
            original.copy(textMode = ReadingMode.PAGED).save(app)
            resetEpubPosition(book)
            open(book).use {
                revealReaderControls(device)
                control(By.desc("Find in book")).click()
                control(By.clazz("android.widget.EditText")).text = "amber lantern"
                control(By.text(Pattern.compile(".*AMBER LANTERN.*", Pattern.DOTALL))).click()
                awaitSavedHref(book, "part2.xhtml")

                control(By.desc("Close search")).click()
                // Closing search while silent keeps the search match and shows the return pill.
                val returnPill = control(By.desc("Return to Section 1"))
                assertEquals(
                    "part2.xhtml",
                    runBlocking { app.library.books.find(book.id)?.locator }?.let { JSONObject(it).getString("href") },
                )
                returnPill.click()
                awaitSavedHref(book, "part1.xhtml")
                await("Return pill stayed visible after returning from search") {
                    !device.hasObject(By.desc(Pattern.compile("^Return to .+")))
                }
            }
        } finally {
            original.save(app)
        }
    }

    @Test
    fun pdfScrubberTimeRemainingGoToPageReturnAndScannedPdfFallback() {
        withBook("pdf", { file -> copyAsset("river-survey.pdf", file) }) { pdf ->
            val original = Appearance.load(app)
            try {
                original.copy(pdfMode = ReadingMode.PAGED).save(app)
                runBlocking { app.library.books.savePosition(pdf.id, "1", 1.0 / 3) }
                open(pdf).use {
                    revealReaderControls(device)
                    control(By.text("1 / 3"))
                    val timeView = control(By.desc(Pattern.compile("^Estimated time remaining: .+")))
                    assertTrue(timeView.text.endsWith("left"))

                    val slider = control(By.desc("Reading progress"))
                    val bounds = slider.visibleBounds
                    device.drag(
                        bounds.left + (bounds.width() * 0.08f).toInt(),
                        bounds.centerY(),
                        bounds.left + (bounds.width() * 0.92f).toInt(),
                        bounds.centerY(),
                        20,
                    )
                    control(By.text("3 / 3"))
                    control(By.desc("Return to Page 1")).click()
                    control(By.text("1 / 3"))
                    await("Return pill stayed visible after PDF scrubber return") {
                        !device.hasObject(By.desc(Pattern.compile("^Return to .+")))
                    }

                    // Go to page dialog jump also records origin in jump history.
                    control(By.text("1 / 3")).click()
                    control(By.clazz("android.widget.EditText")).text = "3"
                    control(By.text("Go")).click()
                    control(By.text("3 / 3"))
                    control(By.desc("Return to Page 1")).click()
                    control(By.text("1 / 3"))
                }
            } finally {
                original.save(app)
            }
        }

        withBook("pdf", { file -> copyAsset("scan.pdf", file) }) { scan ->
            val original = Appearance.load(app)
            try {
                original.copy(pdfMode = ReadingMode.PAGED).save(app)
                runBlocking { app.library.books.savePosition(scan.id, "1", 1.0 / 2) }
                open(scan).use {
                    revealReaderControls(device)
                    val firstCounter = control(By.text(Pattern.compile("^1 / [0-9]+$"))).text
                    val total = firstCounter.substringAfter("/ ").toInt()
                    assertFalse(
                        "Scanned PDF without embedded text should not show time remaining",
                        device.hasObject(By.desc(Pattern.compile("^Estimated time remaining: .+"))),
                    )
                    val slider = control(By.desc("Reading progress"))
                    val bounds = slider.visibleBounds
                    device.drag(
                        bounds.left + (bounds.width() * 0.08f).toInt(),
                        bounds.centerY(),
                        bounds.left + (bounds.width() * 0.92f).toInt(),
                        bounds.centerY(),
                        20,
                    )
                    control(By.text("$total / $total"))
                    control(By.desc("Return to Page 1")).click()
                    control(By.text(firstCounter))
                }
            } finally {
                original.save(app)
            }
        }
    }

    private fun copyAsset(name: String, destination: File) {
        instrumentation.context.assets.open(name).use { source ->
            destination.outputStream().use { source.copyTo(it) }
        }
    }

    private fun resetEpubPosition(book: Book) = runBlocking {
        val publication = app.library.open(book)
        try {
            val first = requireNotNull(publication.locatorFromLink(publication.readingOrder.first()))
            app.library.books.savePosition(book.id, first.toJSON().toString(), 0.0)
        } finally {
            publication.close()
        }
    }

    private fun withBook(extension: String, prepare: (File) -> Unit, test: (Book) -> Unit) {
        val appearance = Appearance.load(app)
        val file = File.createTempFile("scrubber-jump-", ".$extension", app.cacheDir)
        val book = try {
            prepare(file)
            runBlocking { app.library.import(Uri.fromFile(file)) }
        } finally {
            file.delete()
        }
        try {
            test(book)
        } finally {
            appearance.save(app)
            runBlocking { app.library.removeFromShelf(setOf(book.id)) }
        }
    }

    private fun open(book: Book): ActivityScenario<ReaderActivity> =
        ActivityScenario.launch(Intent(app, ReaderActivity::class.java).putExtra(ReaderActivity.BOOK_ID, book.id))

    private fun control(selector: BySelector) =
        requireNotNull(device.wait(Until.findObject(selector), 15_000)) { "Missing $selector" }

    private fun awaitSavedHref(book: Book, expectedHref: String) {
        await("Saved locator did not reach $expectedHref") {
            val locator = runBlocking { app.library.books.find(book.id)?.locator } ?: return@await false
            JSONObject(locator).optString("href") == expectedHref
        }
    }

    private fun await(message: String, condition: () -> Boolean) = await({ message }, condition)

    private fun await(message: () -> String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 20_000
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return
            SystemClock.sleep(100)
        }
        fail(message())
    }
}
