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
import com.github.barteksc.pdfviewer.PDFView
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import java.util.regex.Pattern
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.navigator.epub.EpubNavigatorFragment

@RunWith(AndroidJUnit4::class)
class SpeechCenteringTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as BookreaderApp
    private val device = UiDevice.getInstance(instrumentation)
    private val prefs = ReadAloudService.settings(app)

    private fun open(book: Book): ActivityScenario<ReaderActivity> =
        ActivityScenario.launch(Intent(app, ReaderActivity::class.java).putExtra(ReaderActivity.BOOK_ID, book.id))

    private fun control(selector: BySelector) =
        requireNotNull(device.wait(Until.findObject(selector), 15_000)) { "Missing $selector" }

    private fun await(description: String, timeoutMs: Long = 25_000L, check: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < end) {
            if (check()) return
            SystemClock.sleep(100)
        }
        throw AssertionError("$description. Playback: ${ReadAloudService.state.value}")
    }

    private fun findInBook(query: String) {
        revealReaderControls(device)
        control(By.desc("Find in book")).click()
        control(By.clazz("android.widget.EditText")).text = query
    }

    private fun clickSnippet(quote: String) {
        val selector = By.text(Pattern.compile(".*${Pattern.quote(quote)}.*", Pattern.DOTALL))
        repeat(3) {
            device.waitForIdle(1_000)
            val visible = device.wait(Until.findObject(selector), 2_000)
            if (visible != null) {
                visible.click()
                if (device.wait(Until.gone(By.text("Find in book")), 3_000)) return
            }
            // In landscape, the soft keyboard can cover or intercept clicks on the dialog's result list.
            if (device.hasObject(By.text("Find in book"))) {
                device.pressBack()
                device.waitForIdle(500)
            }
            if (!device.hasObject(By.text("Find in book"))) return
            control(selector).click()
            if (device.wait(Until.gone(By.text("Find in book")), 3_000)) return
        }
    }

    @Test fun defaultBrowseIdleTimeoutIsInComfortableRange() {
        assertEquals(7_000L, ReaderActivity.DEFAULT_SPEECH_BROWSE_IDLE_MS)
        assertTrue(ReaderActivity.DEFAULT_SPEECH_BROWSE_IDLE_MS in 5_000L..10_000L)
    }

    @Test fun landscapePdfCentersSpokenSentenceAndRespectsBrowseTimeoutAndSearch() {
        val original = Appearance.load(app)
        val oldSpeed = prefs.getFloat("speed", 1f)
        val oldTimeout = ReaderActivity.speechBrowseIdleTimeoutMs
        val file = File(app.cacheDir, "landscape-centering.pdf")
        PDFBoxResourceLoader.init(app)
        val font = PDType1Font.HELVETICA
        PDDocument().use { document ->
            val page1 = PDPage(PDRectangle.LETTER)
            val page2 = PDPage(PDRectangle.LETTER)
            document.addPage(page1)
            document.addPage(page2)
            PDPageContentStream(document, page1).use { stream ->
                stream.beginText()
                stream.setFont(font, 14f)
                stream.newLineAtOffset(48f, 700f)
                stream.showText("Opening paragraph near the top of the first tall page for testing.")
                stream.newLineAtOffset(0f, -260f)
                stream.showText("Middle target sentence sits halfway down the page and stays centered while speaking slowly across the calm harbor.")
                stream.newLineAtOffset(0f, -24f)
                stream.showText("Another long middle sentence keeps narration steadily on page one while the reader tests browsing and search behavior.")
                stream.newLineAtOffset(0f, -24f)
                stream.showText("A third long middle sentence ensures plenty of time remains on page one during the idle timeout and search checks.")
                stream.newLineAtOffset(0f, -200f)
                stream.showText("Lower harbor sentence waits near the bottom edge of page one before crossing over.")
                stream.endText()
            }
            PDPageContentStream(document, page2).use { stream ->
                stream.beginText()
                stream.setFont(font, 14f)
                stream.newLineAtOffset(48f, 700f)
                stream.showText("Distant emerald lighthouse marker appears only on page two.")
                stream.endText()
            }
            document.save(file)
        }
        val book = runBlocking { app.library.import(Uri.fromFile(file)) }
        try {
            Appearance(pdfMode = ReadingMode.CONTINUOUS).save(app)
            prefs.edit().putFloat("speed", 0.5f).remove(book.id).apply()
            ReaderActivity.speechBrowseIdleTimeoutMs = 2_500L
            device.setOrientationLeft()
            SystemClock.sleep(500)
            val page1Layout = PdfSpeech.layout(app, app.library.file(book), 1)
            val middleSentence = requireNotNull(
                page1Layout.sentenceAt(1, 0.25f, (792f - 440f) / 792f)
            ) { "Could not locate middle sentence on page 1" }
            val middleRects = page1Layout.rectangles(middleSentence)
            assertTrue("Middle sentence bounds missing", middleRects.isNotEmpty())
            val middleNormCenterY = (middleRects.minOf { it.top } + middleRects.maxOf { it.bottom }) / 2f

            open(book).use { scene ->
                await("Landscape PDF viewer did not load") {
                    var loaded = false
                    scene.onActivity { activity ->
                        val viewer = (activity.window.decorView as ViewGroup).descendants
                            .filterIsInstance<PdfReadingView>().firstOrNull()
                        loaded = viewer != null && viewer.pageCount == 2 && viewer.width > viewer.height
                    }
                    loaded
                }
                scene.onActivity {
                    ReadAloudService.send(it, book.id, SpeechCommand.START, middleSentence)
                }
                await("Middle sentence did not start playing") {
                    val state = ReadAloudService.state.value
                    state.bookId == book.id && state.status == SpeechStatus.PLAYING &&
                        state.passage?.text?.highlight?.contains("Middle target sentence") == true
                }

                fun middleScreenDelta(): Float {
                    var delta = Float.MAX_VALUE
                    scene.onActivity { activity ->
                        val viewer = (activity.window.decorView as ViewGroup).descendants
                            .filterIsInstance<PdfReadingView>().single()
                        val size = viewer.getPageSize(0)
                        val screenY = viewer.currentYOffset + middleNormCenterY * size.height * viewer.zoom
                        delta = abs(screenY - viewer.height / 2f)
                    }
                    return delta
                }

                await("Highlighted PDF sentence was not vertically centered in landscape") {
                    middleScreenDelta() <= 60f
                }

                // Manually turn to page 2 while TTS is playing on page 1.
                scene.onActivity { activity ->
                    val viewer = (activity.window.decorView as ViewGroup).descendants
                        .filterIsInstance<PDFView>().single()
                    viewer.jumpTo(1, false)
                }
                await("Manual page jump to page 2 did not apply") {
                    var onPage2 = false
                    scene.onActivity { activity ->
                        val viewer = (activity.window.decorView as ViewGroup).descendants
                            .filterIsInstance<PDFView>().single()
                        onPage2 = viewer.currentPage == 1
                    }
                    onPage2
                }
                // Wait less than the browse idle timeout — must NOT interrupt the user.
                SystemClock.sleep(1_000)
                scene.onActivity { activity ->
                    val viewer = (activity.window.decorView as ViewGroup).descendants
                        .filterIsInstance<PDFView>().single()
                    assertEquals("TTS interrupted manual browsing before idle timeout", 1, viewer.currentPage)
                }
                // After the idle timeout expires, it jumps back to page 1 and centers the highlight.
                await("Reader did not return to highlighted PDF page after browse idle timeout") {
                    var returned = false
                    scene.onActivity { activity ->
                        val viewer = (activity.window.decorView as ViewGroup).descendants
                            .filterIsInstance<PdfReadingView>().single()
                        returned = viewer.currentPage == 0
                    }
                    returned
                }

                // Enter search mode and jump to page 2 — must NEVER jump back while searching.
                scene.onActivity {
                    ReadAloudService.send(it, book.id, SpeechCommand.START, middleSentence)
                }
                await("Restarted middle sentence") {
                    ReadAloudService.state.value.passage?.text?.highlight?.contains("Middle target sentence") == true
                }
                findInBook("emerald lighthouse")
                clickSnippet("Distant emerald lighthouse")
                await("Search match did not open page 2") {
                    var onPage2 = false
                    scene.onActivity { activity ->
                        val viewer = (activity.window.decorView as ViewGroup).descendants
                            .filterIsInstance<PDFView>().single()
                        onPage2 = viewer.currentPage == 1
                    }
                    onPage2
                }
                // Wait well past the browse idle timeout while in search mode.
                SystemClock.sleep(3_500)
                scene.onActivity { activity ->
                    val viewer = (activity.window.decorView as ViewGroup).descendants
                        .filterIsInstance<PDFView>().single()
                    assertEquals("TTS jumped away from search result during search mode", 1, viewer.currentPage)
                }
                // Exit search mode -> immediately jumps back to highlighted TTS page!
                control(By.desc("Close search")).click()
                await("Exiting search did not return to highlighted PDF page") {
                    var onPage1 = false
                    scene.onActivity { activity ->
                        val viewer = (activity.window.decorView as ViewGroup).descendants
                            .filterIsInstance<PDFView>().single()
                        onPage1 = viewer.currentPage == 0
                    }
                    onPage1
                }
            }
        } finally {
            app.stopService(Intent(app, ReadAloudService::class.java))
            ReaderActivity.speechBrowseIdleTimeoutMs = oldTimeout
            prefs.edit().putFloat("speed", oldSpeed).apply()
            original.save(app)
            device.setOrientationNatural()
            device.unfreezeRotation()
            file.delete()
        }
    }

    @Test fun landscapeEpubScrollCentersSpokenSentenceAndRespectsBrowseTimeoutAndSearch() {
        val original = Appearance.load(app)
        val oldSpeed = prefs.getFloat("speed", 1f)
        val oldTimeout = ReaderActivity.speechBrowseIdleTimeoutMs
        val txt = File(app.cacheDir, "landscape-epub-center.txt")
        val paragraphs = (1..40).map { i ->
            if (i == 20) {
                "Center lantern sentence twenty glows calmly across the wide landscape screen while speech continues slowly along the quiet water."
            } else if (i == 21) {
                "Following sentence twenty one keeps read aloud steadily near the middle of the chapter while browsing and search checks run."
            } else if (i == 38) {
                "Distant sapphire beacon thirty eight waits far down the chapter for search verification."
            } else {
                "Paragraph $i describes the harbor path along the stone wall under quiet clouds."
            }
        }
        txt.writeText(paragraphs.joinToString("\n"))
        val epubFile = File(app.cacheDir, "landscape-epub-center.epub")
        PlainText.writePublication(txt, epubFile, Book("center", "Landscape Center", "", "EPUB", 0))
        val book = runBlocking { app.library.import(Uri.fromFile(epubFile)) }
        try {
            Appearance(textMode = ReadingMode.CONTINUOUS).save(app)
            prefs.edit().putFloat("speed", 0.5f).remove(book.id).apply()
            ReaderActivity.speechBrowseIdleTimeoutMs = 2_500L
            device.setOrientationLeft()
            SystemClock.sleep(500)
            val firstHref = runBlocking {
                val pub = app.library.open(book)
                try { requireNotNull(pub.locatorFromLink(pub.readingOrder.first())) }
                finally { pub.close() }
            }
            val p20Locator = requireNotNull(
                SpeechPassage.sentenceAt(
                    firstHref.copyWithLocations(otherLocations = mapOf("cssSelector" to "body > p:nth-of-type(20)")),
                    paragraphs[19],
                    0,
                    "en",
                )
            )
            open(book).use { scene ->
                fun evalScroll(script: String): String? {
                    val out = AtomicReference<String?>(null)
                    scene.onActivity { activity ->
                        val web = (activity.window.decorView as ViewGroup).descendants
                            .filterIsInstance<WebView>().firstOrNull { it.isShown }
                        web?.evaluateJavascript(script) { out.set(it) }
                    }
                    val end = SystemClock.elapsedRealtime() + 2_000
                    while (out.get() == null && SystemClock.elapsedRealtime() < end) SystemClock.sleep(30)
                    return out.get()
                }

                await("Continuous EPUB did not load in landscape") {
                    evalScroll("window.innerWidth > window.innerHeight && document.querySelectorAll('section iframe').length > 0") == "true"
                }
                scene.onActivity {
                    ReadAloudService.send(it, book.id, SpeechCommand.START, p20Locator)
                }
                await("Paragraph 20 did not start playing") {
                    val state = ReadAloudService.state.value
                    state.bookId == book.id && state.status == SpeechStatus.PLAYING &&
                        state.passage?.text?.highlight?.contains("Center lantern sentence twenty") == true
                }

                fun speechCenterMetrics(): Pair<Double, Double>? {
                    val raw = evalScroll("""(() => {
                        const boxes = Array.from(document.querySelectorAll('.speech div')).map(el => el.getBoundingClientRect())
                            .filter(r => r.width > 0 && r.height > 0);
                        if (!boxes.length) return null;
                        const top = Math.min(...boxes.map(r => r.top));
                        const bottom = Math.max(...boxes.map(r => r.bottom));
                        return [(top + bottom) / 2, innerHeight / 2];
                    })()""") ?: return null
                    if (!raw.startsWith("[")) return null
                    val arr = JSONArray(raw)
                    return arr.getDouble(0) to arr.getDouble(1)
                }

                await("Spoken EPUB highlight was not centered vertically in landscape") {
                    val metrics = speechCenterMetrics() ?: return@await false
                    abs(metrics.first - metrics.second) <= 45.0
                }

                // Manually scroll back to the top of the document while TTS plays around paragraph 20.
                val startY = evalScroll("Math.round(scrollY)")?.toIntOrNull() ?: 0
                assertTrue("Expected positive scrollY when centered on paragraph 20: $startY", startY > 100)
                device.swipe(
                    device.displayWidth / 2,
                    device.displayHeight / 4,
                    device.displayWidth / 2,
                    device.displayHeight * 3 / 4,
                    12,
                )
                await("Manual scroll did not move viewport away from centered sentence") {
                    val currentY = evalScroll("Math.round(scrollY)")?.toIntOrNull() ?: startY
                    abs(currentY - startY) > 80
                }
                val scrolledY = evalScroll("Math.round(scrollY)")?.toIntOrNull() ?: startY
                // Stay within the idle timeout -> must NOT jump back yet.
                SystemClock.sleep(1_000)
                val stillY = evalScroll("Math.round(scrollY)")?.toIntOrNull() ?: startY
                assertTrue("TTS interrupted manual scrolling before idle timeout (was $scrolledY, now $stillY)",
                    abs(stillY - scrolledY) <= 40)

                // After idle timeout expires -> jumps back and re-centers the active spoken highlight!
                await("Reader did not re-center on spoken EPUB highlight after idle timeout") {
                    val metrics = speechCenterMetrics() ?: return@await false
                    abs(metrics.first - metrics.second) <= 45.0
                }

                // Search for paragraph 38 -> no TTS jump during search mode, even past idle timeout.
                findInBook("sapphire beacon")
                clickSnippet("Distant sapphire beacon")
                await("Search result highlight did not become visible") {
                    evalScroll("Array.from(document.querySelectorAll('.search-match div')).some(el => { const r = el.getBoundingClientRect(); return r.width > 0 && r.bottom > 0 && r.top < innerHeight; })") == "true"
                }
                SystemClock.sleep(3_500)
                assertEquals(
                    "TTS jumped away from search match during search mode",
                    "true",
                    evalScroll("Array.from(document.querySelectorAll('.search-match div')).some(el => { const r = el.getBoundingClientRect(); return r.width > 0 && r.bottom > 0 && r.top < innerHeight; })"),
                )
                // Exit search mode -> immediately returns to & centers highlighted TTS text.
                control(By.desc("Close search")).click()
                await("Exiting search did not re-center on highlighted TTS text") {
                    val metrics = speechCenterMetrics() ?: return@await false
                    abs(metrics.first - metrics.second) <= 45.0
                }
            }
        } finally {
            app.stopService(Intent(app, ReadAloudService::class.java))
            ReaderActivity.speechBrowseIdleTimeoutMs = oldTimeout
            prefs.edit().putFloat("speed", oldSpeed).apply()
            original.save(app)
            device.setOrientationNatural()
            device.unfreezeRotation()
            txt.delete()
            epubFile.delete()
        }
    }

    @Test fun pagedEpubManualTurnDefersFollowUntilIdleTimeout() {
        val original = Appearance.load(app)
        val oldSpeed = prefs.getFloat("speed", 1f)
        val oldTimeout = ReaderActivity.speechBrowseIdleTimeoutMs
        val local = File(app.cacheDir, "harbour.epub")
        instrumentation.context.assets.open("harbour.epub").use { input ->
            local.outputStream().use { input.copyTo(it) }
        }
        val book = runBlocking { app.library.import(Uri.fromFile(local)) }
        try {
            Appearance(textMode = ReadingMode.PAGED).save(app)
            prefs.edit().putFloat("speed", 0.5f).remove(book.id).apply()
            ReaderActivity.speechBrowseIdleTimeoutMs = 2_500L
            val quay = runBlocking {
                val pub = app.library.open(book)
                try { requireNotNull(pub.locatorFromLink(pub.readingOrder[1])) }
                finally { pub.close() }
            }
            runBlocking { app.library.books.savePosition(book.id, quay.toJSON().toString(), null) }
            open(book).use { scene ->
                lateinit var reader: EpubNavigatorFragment
                await("Paged EPUB did not attach") {
                    var ready = false
                    scene.onActivity { activity ->
                        val nav = activity.supportFragmentManager.fragments
                            .filterIsInstance<EpubNavigatorFragment>().firstOrNull()
                        if (nav != null && nav.currentLocator.value.href == quay.href) {
                            reader = nav
                            ready = true
                        }
                    }
                    ready
                }
                scene.onActivity {
                    ReadAloudService.send(it, book.id, SpeechCommand.START, quay)
                }
                await("Paged EPUB narration did not start on quay.xhtml") {
                    val state = ReadAloudService.state.value
                    state.bookId == book.id && state.status == SpeechStatus.PLAYING &&
                        state.passage?.href == quay.href
                }
                fun currentPage(): Int? = runBlocking(Dispatchers.Main) {
                    reader.evaluateJavascript("Math.round(scrollX / innerWidth)")?.toIntOrNull()
                }
                val startPage = requireNotNull(currentPage())
                // Manually turn forward two pages.
                scene.onActivity {
                    assertTrue(reader.goForward(animated = false))
                    assertTrue(reader.goForward(animated = false))
                }
                await("Manual forward page turn did not move off spoken page") {
                    val p = currentPage()
                    p != null && p > startPage
                }
                val browsedPage = requireNotNull(currentPage())
                // Wait less than idle timeout -> stays on browsedPage.
                SystemClock.sleep(1_000)
                assertEquals("TTS interrupted manual page turn before idle timeout", browsedPage, currentPage())
                // After idle timeout -> returns to the spoken sentence's page with speech highlight visible.
                await("Paged EPUB did not return to highlighted spoken page after idle timeout") {
                    val visible = runBlocking(Dispatchers.Main) {
                        reader.evaluateJavascript("""Array.from(document.querySelectorAll('[data-group=speech] [data-writing-mode]')).some(el => {
                            const r = el.getBoundingClientRect();
                            return r.width > 0 && r.right > 0 && r.left < innerWidth && r.bottom > 0 && r.top < innerHeight;
                        })""")
                    }
                    visible == "true"
                }
                assertNotNull(ReadAloudService.state.value.passage)
            }
        } finally {
            app.stopService(Intent(app, ReadAloudService::class.java))
            ReaderActivity.speechBrowseIdleTimeoutMs = oldTimeout
            prefs.edit().putFloat("speed", oldSpeed).apply()
            original.save(app)
        }
    }
}
