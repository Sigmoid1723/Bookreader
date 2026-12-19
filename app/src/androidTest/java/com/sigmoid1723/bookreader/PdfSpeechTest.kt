package com.sigmoid1723.bookreader

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Point
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import android.view.ViewGroup
import androidx.core.view.descendants
import com.github.barteksc.pdfviewer.PDFView
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.services.content.Content
import org.readium.r2.shared.publication.services.content.content

@OptIn(ExperimentalReadiumApi::class)
@RunWith(AndroidJUnit4::class)
class PdfSpeechTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as BookreaderApp
    private val device = UiDevice.getInstance(instrumentation)
    private val prefs = ReadAloudService.settings(app)

    private fun fixture(name: String): Book {
        val file = File(app.cacheDir, name)
        instrumentation.context.assets.open(name).use { source -> file.outputStream().use { source.copyTo(it) } }
        return runBlocking { app.library.import(Uri.fromFile(file)) }
    }

    private fun readerIntent(book: Book) =
        Intent(app, ReaderActivity::class.java).putExtra(ReaderActivity.BOOK_ID, book.id)

    private fun open(book: Book) = ActivityScenario.launch<ReaderActivity>(readerIntent(book))

    private fun withReader(book: Book, action: () -> Unit) {
        // Android 8 can leave instrumentation waiting for an idle callback after WebView has opened.
        val monitor = ActivityLifecycleMonitorRegistry.getInstance()
        val resumed = CompletableFuture<ReaderActivity>()
        val destroyed = CountDownLatch(1)
        val callback = ActivityLifecycleCallback { activity, stage ->
            if (activity is ReaderActivity && activity.intent.getStringExtra(ReaderActivity.BOOK_ID) == book.id) {
                if (stage == Stage.RESUMED) resumed.complete(activity)
                if (stage == Stage.DESTROYED && activity === resumed.getNow(null)) destroyed.countDown()
            }
        }
        monitor.addLifecycleCallback(callback)
        try {
            app.startActivity(readerIntent(book).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            val activity = resumed.get(15, TimeUnit.SECONDS)
            try {
                action()
            } finally {
                activity.runOnUiThread { activity.finish() }
                assertTrue("Reader did not close for ${book.title}", destroyed.await(15, TimeUnit.SECONDS))
            }
        } finally {
            monitor.removeLifecycleCallback(callback)
        }
    }

    private fun tap(label: String) = tap(By.text(label))

    private fun tap(selector: BySelector) =
        requireNotNull(device.wait(Until.findObject(selector), 15_000)) { "Missing $selector" }.click()

    private fun await(description: String, check: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + 25_000
        while (SystemClock.elapsedRealtime() < end) {
            if (check()) return
            SystemClock.sleep(100)
        }
        fail("$description. Playback: ${ReadAloudService.state.value}")
    }

    private fun stopReadAloud() {
        ReadAloudService.state.value.bookId?.let { ReadAloudService.send(app, it, SpeechCommand.STOP) }
        val deadline = SystemClock.elapsedRealtime() + 5_000
        while (ReadAloudService.state.value.status != SpeechStatus.IDLE && SystemClock.elapsedRealtime() < deadline) {
            SystemClock.sleep(50)
        }
        app.stopService(Intent(app, ReadAloudService::class.java))
    }

    @Test fun speechFollowsColumnsAndResumesInsideThePage() {
        val book = fixture("river-survey.pdf")
        val publication = PdfSpeech.open(app, app.library.file(book), book)
        try {
            runBlocking {
                val elements = publication.content()!!.elements().filterIsInstance<Content.TextElement>()
                val byPage = elements.groupBy { it.locator.href.toString() }
                assertEquals(listOf("page-1.html", "page-3.html"), byPage.keys.toList())
                val singleColumn = byPage.getValue("page-1.html").joinToString(" ") { it.text }
                assertTrue(singleColumn, singleColumn.contains("A < B & C"))
                val page = byPage.getValue("page-3.html")
                val text = page.joinToString(" ") { it.text }
                val phrases = listOf("Notes from both banks", "Upstream", "The last reed bed", "Downstream", "The final marker")
                val indices = phrases.map { text.indexOf(it) }
                assertTrue("Wrong reading order: $text", indices.all { it >= 0 } && indices.zipWithNext().all { it.first < it.second })
                val downstream = page.first { "Downstream" in it.text }
                val resumed = publication.content(downstream.locator)!!.text().orEmpty()
                assertTrue(resumed, resumed.contains("Downstream") && !resumed.contains("Upstream"))
                val start = downstream.locator.copy(text = org.readium.r2.shared.publication.Locator.Text(highlight = "current quickens."))
                val cursorText = publication.content(start)!!.text().orEmpty()
                assertTrue(cursorText, cursorText.startsWith("current"))
                val bounds = PdfSpeech.layout(app, app.library.file(book), 3).rectangles(start)
                assertTrue("No page-space glyphs for selected words", bounds.isNotEmpty())
                assertTrue("Wrong column", bounds.all { it.left > .5f && it.top in 0f..1f })
            }
        } finally {
            publication.close()
        }
    }

    @Test fun switchingPdfReadingModeKeepsCurrentPageAndSupportsPageJumps() {
        val original = Appearance.load(app)
        Appearance().save(app)
        val book = fixture("river-survey.pdf")
        fun goToPage(page: Int) {
            requireNotNull(device.wait(Until.findObject(By.text(java.util.regex.Pattern.compile("\\d+ / 3"))), 5_000)).click()
            requireNotNull(device.wait(Until.findObject(By.clazz("android.widget.EditText")), 5_000)).text = "$page"
            tap("Go")
        }
        try {
            open(book).use { scene ->
                revealReaderControls(device)
                goToPage(2)
                assertTrue(device.wait(Until.hasObject(By.text("2 / 3")), 5_000))
                tap("Appearance")
                tap("Paged")
                tap("Apply")
                await("Paged PDF did not restore page two") {
                    var restored = false
                    scene.onActivity { activity ->
                        val viewer = (activity.window.decorView as ViewGroup).descendants.filterIsInstance<PDFView>().firstOrNull()
                        restored = viewer != null && !viewer.isSwipeVertical && viewer.currentPage == 1
                    }
                    restored
                }
                goToPage(3)
                assertTrue(device.wait(Until.hasObject(By.text("3 / 3")), 5_000))
                tap("Appearance")
                tap("Continuous scroll")
                tap("Apply")
                await("Continuous PDF did not restore page three") {
                    var restored = false
                    scene.onActivity { activity ->
                        val viewer = (activity.window.decorView as ViewGroup).descendants.filterIsInstance<PDFView>().firstOrNull()
                        restored = viewer != null && viewer.isSwipeVertical && viewer.currentPage == 2
                    }
                    restored
                }
            }
        } finally {
            original.save(app)
        }
    }

    @Test fun tapInsideSecondPdfSentenceStartsAtItsBeginning() =
        checkPdfSentenceTap(ReadingMode.CONTINUOUS)

    @Test fun tapInsideSecondPdfSentenceInPagedModeStartsAtItsBeginning() =
        checkPdfSentenceTap(ReadingMode.PAGED)

    private fun checkPdfSentenceTap(mode: ReadingMode) {
        val original = Appearance.load(app)
        val settings = Appearance(pdfMode = mode, secondary = Accent.BLUE)
        settings.save(app)
        val highlightColor = highlightOnWhite(settings)
        val file = File(app.cacheDir, "Sentence taps.pdf")
        val line = "The first lamp shines. The second lamp lights the path."
        PDFBoxResourceLoader.init(app)
        val font = PDType1Font.HELVETICA
        val sheet = PDPage(PDRectangle.LETTER)
        PDDocument().use { document ->
            document.addPage(sheet)
            PDPageContentStream(document, sheet).use { stream ->
                stream.beginText()
                stream.setFont(font, 16f)
                stream.newLineAtOffset(24f, 720f)
                stream.showText("A long introduction keeps speaking until the reader chooses a sentence.")
                stream.newLineAtOffset(0f, -72f)
                stream.showText(line)
                stream.newLineAtOffset(0f, -72f)
                stream.showText("More lights appear across the water.")
                stream.endText()
            }
            document.save(file)
        }
        // Locate the printed word from the fixture's font metrics, independently of the reader's hit test.
        val wordX = 24f + font.getStringWidth(line.substringBefore("lights") + "li") * 16f / 1000
        val relativeX = wordX / sheet.mediaBox.width
        val relativeY = (sheet.mediaBox.height - 648f - 4f) / sheet.mediaBox.height
        val book = runBlocking { app.library.import(Uri.fromFile(file)) }
        val speed = prefs.getFloat("speed", 1f)
        try {
            prefs.edit().putFloat("speed", .5f).remove(book.id).apply()
            open(book).use { scene ->
                revealReaderControls(device)
                tap(By.desc("Read aloud"))
                await("First sentence did not start") {
                    val state = ReadAloudService.state.value
                    state.bookId == book.id && state.status == SpeechStatus.PLAYING && state.passage != null
                }
                val point = Point()
                scene.onActivity { activity ->
                    val view = (activity.window.decorView as ViewGroup).descendants.filterIsInstance<PDFView>().single()
                    val origin = IntArray(2).also(view::getLocationOnScreen)
                    val size = view.getPageSize(0)
                    val left = if (mode == ReadingMode.PAGED) (view.width - size.width) / 2 else 0f
                    point.set((origin[0] + view.currentXOffset + (left + relativeX * size.width) * view.zoom).toInt(),
                        (origin[1] + view.currentYOffset + relativeY * size.height * view.zoom).toInt())
                }
                device.click(point.x, point.y)
                await("Tapped PDF sentence was not spoken") {
                    ReadAloudService.state.value.passage?.text?.highlight?.trim() == "The second lamp lights the path."
                }
                await("The tapped sentence was not highlighted in ${mode.label}") {
                    val screen = instrumentation.uiAutomation.takeScreenshot() ?: return@await false
                    try {
                        (-4..4).any { dy ->
                            (-10..10).any { dx ->
                                matchesHighlight(screen.getPixel(point.x + dx, point.y + dy), highlightColor)
                            }
                        }
                    } finally { screen.recycle() }
                }
            }
        } finally {
            stopReadAloud()
            prefs.edit().putFloat("speed", speed).apply()
            original.save(app)
            file.delete()
        }
    }

    private fun highlightOnWhite(appearance: Appearance): Int = ColorUtils.compositeColors(
        ColorUtils.setAlphaComponent(appearance.secondary.highlight.toArgb(), SPEECH_HIGHLIGHT_ALPHA),
        Color.WHITE,
    )

    private fun matchesHighlight(pixel: Int, expected: Int): Boolean =
        kotlin.math.abs(Color.red(pixel) - Color.red(expected)) <= 2 &&
            kotlin.math.abs(Color.green(pixel) - Color.green(expected)) <= 2 &&
            kotlin.math.abs(Color.blue(pixel) - Color.blue(expected)) <= 2

    @Test fun readFromPdfPageContinuesInBackgroundAndResumesSeparately() {
        val book = fixture("river-survey.pdf")
        val speed = prefs.getFloat("speed", 1f)
        val original = Appearance.load(app)
        val settings = original.copy(
            invertPdfColors = false,
            secondary = Accent.GREEN,
            pdfMode = ReadingMode.CONTINUOUS,
        )
        settings.save(app)
        val highlightColor = highlightOnWhite(settings)
        prefs.edit().remove(book.id).putFloat("speed", .5f).apply()
        runBlocking { app.library.books.savePosition(book.id, "2", 2.0 / 3) }
        fun saved() = prefs.getString(book.id, null)
        fun onThirdPage() = saved()?.let { JSONObject(it).optString("href") == "page-3.html" } == true
        try {
            open(book).use { scene ->
                revealReaderControls(device)
                tap(By.desc("Read aloud"))
                await("Did not skip the illustration and start the following page") {
                    onThirdPage() && ReadAloudService.state.value.status == SpeechStatus.PLAYING
                }
                assertTrue(device.wait(Until.hasObject(By.desc("PDF page 3 of 3")), 10_000))
                await("The PDF viewer did not paint the spoken text") {
                    val shot = instrumentation.uiAutomation.takeScreenshot() ?: return@await false
                    try {
                        (0 until shot.height step 3).any { y ->
                            (0 until shot.width step 3).count { x ->
                                matchesHighlight(shot.getPixel(x, y), highlightColor)
                            } > 8
                        }
                    } finally { shot.recycle() }
                }
                val downstream = PdfSpeech.open(app, app.library.file(book), book)
                val glyph = try {
                    val passage = runBlocking { downstream.content(PdfSpeech.locator(3))!!.elements()
                        .filterIsInstance<Content.TextElement>().first { it.text.startsWith("Downstream") } }
                    PdfSpeech.layout(app, app.library.file(book), 3).rectangles(passage.locator).first()
                } finally { downstream.close() }
                val point = Point()
                scene.onActivity { activity ->
                    val viewer = (activity.window.decorView as ViewGroup).descendants.filterIsInstance<PDFView>().single()
                    val origin = IntArray(2).also(viewer::getLocationOnScreen)
                    val size = viewer.getPageSize(2)
                    val top = viewer.getPageSize(0).height + viewer.getPageSize(1).height + 2 * viewer.spacingPx
                    point.set((origin[0] + viewer.currentXOffset + viewer.zoom * ((viewer.width - size.width) / 2 + glyph.centerX() * size.width)).toInt(),
                        (origin[1] + viewer.currentYOffset + viewer.zoom * (top + glyph.centerY() * size.height)).toInt())
                }
                device.click(point.x, point.y)
                val deadline = SystemClock.elapsedRealtime() + 4_000
                while (ReadAloudService.state.value.passage?.text?.highlight?.startsWith("Downstream") != true) {
                    assertTrue("Tap did not start the right column: ${ReadAloudService.state.value}", SystemClock.elapsedRealtime() < deadline)
                    SystemClock.sleep(50)
                }
            }
            val first = saved()
            await("Listening position did not advance after the reader closed") { onThirdPage() && saved() != first }
            ReadAloudService.send(app, book.id, SpeechCommand.STOP)
            await("Playback did not stop") { ReadAloudService.state.value.status == SpeechStatus.IDLE }
            assertEquals("3", runBlocking { app.library.books.find(book.id)?.locator })
            runBlocking { app.library.books.savePosition(book.id, "1", 1.0 / 3) }
            open(book).use {
                revealReaderControls(device)
                val previous = saved()
                tap(By.desc("Resume read aloud from Page 3"))
                await("Did not resume the saved listening page") {
                    ReadAloudService.state.value.status == SpeechStatus.PLAYING && onThirdPage() && saved() != previous
                }
                revealReaderControls(device)
                tap(By.desc("Read aloud"))
                await("Could not stop PDF narration") { ReadAloudService.state.value.status == SpeechStatus.IDLE }
            }
        } finally {
            original.save(app)
            stopReadAloud()
            prefs.edit().putFloat("speed", speed).apply()
        }
    }

    @Test fun narrationCrossesIllustrationWithTheReaderClosed() {
        val book = fixture("river-survey.pdf")
        val oldSpeed = prefs.getFloat("speed", 1f)
        val screenOff = InstrumentationRegistry.getArguments().getString("screenOff") == "true"
        prefs.edit().putFloat("speed", .75f).apply()
        try {
            open(book).use { scene ->
                scene.onActivity { ReadAloudService.send(it, book.id, SpeechCommand.START, PdfSpeech.locator(1)) }
                await("Page one did not start") {
                    ReadAloudService.state.value.passage?.href.toString() == "page-1.html"
                }
            }
            if (screenOff) device.sleep()
            await("Speech did not cross the illustration with the reader closed") {
                ReadAloudService.state.value.passage?.href.toString() == "page-3.html" &&
                    ReadAloudService.state.value.status == SpeechStatus.PLAYING
            }
            val first = ReadAloudService.state.value.passage
            await("Speech stalled on the following page") {
                ReadAloudService.state.value.passage?.let { it.href == first?.href && it != first } == true
            }
        } finally {
            stopReadAloud()
            if (screenOff) device.wakeUp()
            prefs.edit().putFloat("speed", oldSpeed).apply()
        }
    }

    @Test fun mediaNotificationShowsBookCompletionEstimateAndUpdatesWithSpeed() {
        val book = fixture("river-survey.pdf")
        val oldSpeed = prefs.getFloat("speed", 1f)
        prefs.edit().putFloat("speed", .5f).apply()
        val manager = app.getSystemService(NotificationManager::class.java)
        fun notificationText() = manager.activeNotifications
            .firstOrNull()?.notification?.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        val estimateRegex = Regex("""^(\d{1,3})% · (<1m|\d+s|\d+h \d+m|\d+h|\d+m) left(?: · ([0-9.]+×))?$""")
        fun parseSeconds(token: String): Long = when {
            token == "<1m" -> 30L
            token.endsWith("s") -> token.removeSuffix("s").toLong()
            else -> {
                val hours = Regex("""(\d+)h""").find(token)?.groupValues?.get(1)?.toLong() ?: 0L
                val minutes = Regex("""(\d+)m""").find(token)?.groupValues?.get(1)?.toLong() ?: 0L
                hours * 3600L + minutes * 60L
            }
        }
        var controller: MediaController? = null
        try {
            open(book).use { scene ->
                scene.onActivity { ReadAloudService.send(it, book.id, SpeechCommand.START, PdfSpeech.locator(3)) }
                await("Narration did not start") { ReadAloudService.state.value.status == SpeechStatus.PLAYING }
            }
            val token = SessionToken(app, ComponentName(app, ReadAloudService::class.java))
            val media = MediaController.Builder(app, token).buildAsync().get(15, TimeUnit.SECONDS)
            controller = media
            fun mediaText(): String? {
                var details: String? = null
                instrumentation.runOnMainSync { details = media.mediaMetadata.artist?.toString() }
                return details
            }
            var slowRemaining = 0L
            var sessionDuration = -1L
            var initialPosition = -1L
            await("Notification did not show progress and completion time estimate") {
                val details = mediaText() ?: return@await false
                val match = estimateRegex.matchEntire(details) ?: return@await false
                val percent = match.groupValues[1].toInt()
                val remaining = parseSeconds(match.groupValues[2])
                val speedSuffix = match.groupValues[3]
                slowRemaining = remaining
                instrumentation.runOnMainSync {
                    sessionDuration = media.duration
                    initialPosition = media.currentPosition
                }
                percent in 1..99 && remaining > 0L && speedSuffix == "0.5×" && sessionDuration > 0L &&
                    initialPosition in 1L..sessionDuration && notificationText() == details
            }
            await("Media session progress position did not advance during PDF playback") {
                var current = 0L
                instrumentation.runOnMainSync { current = media.currentPosition }
                current > initialPosition && current <= sessionDuration
            }
            var artwork: ByteArray? = null
            await("Media session did not publish the PDF cover") {
                instrumentation.runOnMainSync { artwork = media.mediaMetadata.artworkData }
                artwork != null
            }
            val bytes = requireNotNull(artwork)
            val cover = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
            try {
                assertEquals(cover.width, cover.height)
                // The nearly square fixture has white page margins near all four corners.
                val inset = cover.width / 12
                for (x in listOf(inset, cover.width - 1 - inset)) {
                    for (y in listOf(inset, cover.height - 1 - inset)) {
                        assertEquals("PDF should fill the thumbnail at ($x, $y)", Color.WHITE, cover.getPixel(x, y))
                    }
                }
            } finally {
                cover.recycle()
            }
            instrumentation.runOnMainSync { media.pause() }
            await("Narration did not pause") {
                var isPlaying = true
                instrumentation.runOnMainSync { isPlaying = media.isPlaying }
                !isPlaying && ReadAloudService.state.value.status == SpeechStatus.PAUSED
            }
            SystemClock.sleep(1500)
            val paused = requireNotNull(mediaText())
            var pausedPosition = 0L
            instrumentation.runOnMainSync { pausedPosition = media.currentPosition }
            SystemClock.sleep(1250)
            var pausedPositionAfter = 0L
            instrumentation.runOnMainSync { pausedPositionAfter = media.currentPosition }
            assertEquals(paused, mediaText())
            assertEquals(paused, notificationText())
            assertEquals(pausedPosition, pausedPositionAfter)

            prefs.edit().putFloat("speed", 2f).apply()
            ReadAloudService.send(app, book.id, SpeechCommand.SPEED)
            await("Notification estimate did not shorten at 2x speed") {
                val details = mediaText() ?: return@await false
                val match = estimateRegex.matchEntire(details) ?: return@await false
                val fastRemaining = parseSeconds(match.groupValues[2])
                val speedSuffix = match.groupValues[3]
                fastRemaining in 1 until slowRemaining && speedSuffix == "2×" && notificationText() == details
            }
        } finally {
            instrumentation.runOnMainSync { controller?.release() }
            stopReadAloud()
            prefs.edit().putFloat("speed", oldSpeed).apply()
        }
    }

    @Test fun manualPdfPageTurnStaysUntilNarrationReachesTheNextTextPage() {
        val book = fixture("river-survey.pdf")
        val oldSpeed = prefs.getFloat("speed", 1f)
        prefs.edit().putFloat("speed", .5f).remove(book.id).apply()
        runBlocking { app.library.books.savePosition(book.id, "1", 1.0 / 3) }
        try {
            open(book).use { scene ->
                revealReaderControls(device)
                tap(By.desc("Read aloud"))
                await("PDF narration did not start on page one") {
                    ReadAloudService.state.value.passage?.href.toString() == "page-1.html"
                }
                lateinit var viewer: PDFView
                scene.onActivity { activity ->
                    viewer = (activity.window.decorView as ViewGroup).descendants.filterIsInstance<PDFView>().single()
                    viewer.jumpTo(1, false)
                }
                val before = ReadAloudService.state.value
                await("Speech did not advance within page one") {
                    val state = ReadAloudService.state.value
                    state.passage?.href.toString() == "page-1.html" && state != before
                }
                scene.onActivity { assertEquals("Narration pulled the reader back to page one", 1, viewer.currentPage) }
                await("The reader did not follow speech to page three") {
                    ReadAloudService.state.value.passage?.href.toString() == "page-3.html" &&
                        device.hasObject(By.desc("PDF page 3 of 3"))
                }
            }
        } finally {
            stopReadAloud()
            prefs.edit().putFloat("speed", oldSpeed).apply()
        }
    }

    @Test fun scanTextHasSpeechLocatorsAndWordBounds() {
        val book = fixture("scan.pdf")
        val file = app.library.file(book)
        val publication = PdfSpeech.open(app, file, book)
        try {
            val element = runBlocking {
                publication.content(PdfSpeech.locator(2))!!.elements()
                    .filterIsInstance<Content.TextElement>().first()
            }
            assertEquals("page-2.html", element.locator.href.toString())
            assertTrue(element.text, element.text.contains("Scanned sample, page 2", ignoreCase = true))
            val layout = PdfSpeech.layout(app, file, 2)
            val words = layout.rectangles(element.locator)
            assertTrue("OCR did not locate the printed words", words.size >= 3)
            assertTrue("OCR did not map to the top of the page", words.all { it.top in 0.06f..0.12f })
            val word = words.last()
            val sentence = requireNotNull(layout.sentenceAt(2, word.centerX(), word.centerY()))
            assertEquals(element.text.trim(), sentence.text.highlight?.trim())
            val resumed = runBlocking { publication.content(sentence)!!.text().orEmpty() }
            assertTrue(resumed, resumed.startsWith(element.text.trim()))
        } finally {
            publication.close()
        }
    }

    @Test fun scannedPdfReadAloudStartsAtTheVisiblePageAndContinuesInBackground() {
        val book = fixture("scan.pdf")
        val oldSpeed = prefs.getFloat("speed", 1f)
        prefs.edit().remove(book.id).putFloat("speed", .5f).apply()
        runBlocking { app.library.books.savePosition(book.id, "2", 2.0 / 3) }
        fun isReading(page: Int) = ReadAloudService.state.value.let { state ->
            state.bookId == book.id && state.passage?.href.toString() == "page-$page.html" &&
                !state.passage?.text?.highlight.isNullOrBlank()
        }
        try {
            open(book).use {
                revealReaderControls(device)
                tap(By.desc("Read aloud"))
                await("Narration did not recognize text on the visible scan") { isReading(2) }
            }
            await("Narration did not continue to the next scan in the background") { isReading(3) }
        } finally {
            stopReadAloud()
            prefs.edit().putFloat("speed", oldSpeed).apply()
        }
    }

    @Test fun resumingAfterSwitchingBooksUsesTheOpenBookAndItsOwnBookmark() {
        val harbour = fixture("harbour.epub")
        val river = fixture("river-survey.pdf")
        val riverBookmark = PdfSpeech.locator(3).toJSON().toString()
        prefs.edit().putString(river.id, riverBookmark).apply()
        runBlocking { app.library.books.savePosition(river.id, "1", 1.0 / 3) }
        fun playing(book: Book) = ReadAloudService.state.value.let { it.bookId == book.id && it.status == SpeechStatus.PLAYING }
        var controller: MediaController? = null
        try {
            withReader(harbour) {
                revealReaderControls(device)
                tap(By.desc("Read aloud"))
                await("Harbour did not start") { playing(harbour) && prefs.contains(harbour.id) }
            }
            val token = SessionToken(app, ComponentName(app, ReadAloudService::class.java))
            val media = MediaController.Builder(app, token).buildAsync().get(15, TimeUnit.SECONDS)
            controller = media
            instrumentation.runOnMainSync { media.pause() }
            await("Harbour did not pause") { ReadAloudService.state.value.status == SpeechStatus.PAUSED }
            val harbourBookmark = prefs.getString(harbour.id, null)
            runBlocking {
                val firstRiverStatus = CompletableFuture<SpeechStatus>()
                launch(Dispatchers.Unconfined) {
                    firstRiverStatus.complete(ReadAloudService.state.first { it.bookId == river.id }.status)
                }
                withReader(river) {
                    await("The PDF did not prepare for system playback") {
                        ReadAloudService.state.value.let { it.bookId == river.id && it.status == SpeechStatus.READY }
                    }
                    assertEquals("Opening another book should prepare playback silently",
                        SpeechStatus.PREPARING, firstRiverStatus.get(5, TimeUnit.SECONDS))
                    assertTrue(device.wait(Until.hasObject(By.desc("PDF page 1 of 3")), 10_000))
                    assertFalse(device.hasObject(By.desc("Playback controls")))
                    revealReaderControls(device)
                    assertFalse(playing(river))
                    assertEquals(riverBookmark, prefs.getString(river.id, null))
                    // The system's existing controller must switch books without reconnecting.
                    instrumentation.runOnMainSync { media.play() }
                    await("System Play did not start narration") { ReadAloudService.state.value.status == SpeechStatus.PLAYING }
                    assertEquals("System Play resumed the wrong book", river.id, ReadAloudService.state.value.bookId)
                    await("System Play did not resume the PDF's saved listening page") {
                        val saved = prefs.getString(river.id, null)
                        playing(river) && saved != null && saved != riverBookmark &&
                            JSONObject(saved).getString("href") == "page-3.html"
                    }
                    assertEquals(harbourBookmark, prefs.getString(harbour.id, null))
                }
            }
            withReader(harbour) {
                revealReaderControls(device)
                tap(By.desc("Read aloud").checked(false))
                await("Resume listening did not switch back to the EPUB") { playing(harbour) }
                assertEquals("page-3.html", JSONObject(prefs.getString(river.id, null)!!).getString("href"))
                revealReaderControls(device)
                tap(By.desc("Read aloud"))
                await("Playback did not stop") { ReadAloudService.state.value.status == SpeechStatus.IDLE }
            }
        } finally {
            instrumentation.runOnMainSync { controller?.release() }
            stopReadAloud()
        }
    }
}
