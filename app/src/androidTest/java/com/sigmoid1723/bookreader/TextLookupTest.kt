package com.sigmoid1723.bookreader

import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Point
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.core.view.descendants
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.io.File
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TextLookupTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as BookreaderApp
    private val device = UiDevice.getInstance(instrumentation)

    private data class CapturedLookup(
        val action: TextLookupAction,
        val text: String,
        val intents: List<Intent>,
    )

    @Test
    fun lookupNormalizationAndUriFormatting() {
        assertEquals("hello world", TextLookup.normalizeForTranslate("  hello   \n  world \t "))
        val longText = "word ".repeat(400)
        val cappedTranslate = TextLookup.normalizeForTranslate(longText)
        assertTrue(cappedTranslate.length <= TextLookup.MAX_TRANSLATE_CHARS)
        assertFalse(cappedTranslate.endsWith(" "))

        assertEquals("umbrella", TextLookup.normalizeForDictionary("  “umbrella.”  "))
        assertEquals("hello", TextLookup.normalizeForDictionary(" 'hello!' "))
        assertEquals("well-known", TextLookup.normalizeForDictionary("—well-known—"))

        assertEquals("en", TextLookup.targetLanguageCode(Locale.ENGLISH))
        assertEquals("fr", TextLookup.targetLanguageCode(Locale.FRENCH))
        assertEquals("zh-CN", TextLookup.targetLanguageCode(Locale.SIMPLIFIED_CHINESE))
        assertEquals("zh-TW", TextLookup.targetLanguageCode(Locale.TRADITIONAL_CHINESE))
        assertEquals("zh-TW", TextLookup.targetLanguageCode(Locale.forLanguageTag("zh-Hant-SG")))
        assertEquals("en", TextLookup.targetLanguageCode(Locale.ROOT))

        val translateUri = TextLookup.googleTranslateUri("  hello   world  ", Locale.forLanguageTag("es-ES"))
        assertEquals("https", translateUri.scheme)
        assertEquals("translate.google.com", translateUri.host)
        assertEquals("auto", translateUri.getQueryParameter("sl"))
        assertEquals("es", translateUri.getQueryParameter("tl"))
        assertEquals("hello world", translateUri.getQueryParameter("text"))
        assertEquals("translate", translateUri.getQueryParameter("op"))

        val dictUri = TextLookup.googleDictionaryUri("“lantern.”")
        assertEquals("https", dictUri.scheme)
        assertEquals("www.google.com", dictUri.host)
        assertEquals("/search", dictUri.path)
        assertEquals("define lantern", dictUri.getQueryParameter("q"))

        val translateIntents = TextLookup.buildIntents(app, TextLookupAction.TRANSLATE, "rain", Locale.ENGLISH)
        assertTrue(translateIntents.isNotEmpty())
        val translateFallback = translateIntents.last()
        assertEquals(Intent.ACTION_VIEW, translateFallback.action)
        assertTrue(translateFallback.hasCategory(Intent.CATEGORY_BROWSABLE))
        assertEquals("translate.google.com", translateFallback.data?.host)

        val dictIntents = TextLookup.buildIntents(app, TextLookupAction.DICTIONARY, "rain", Locale.ENGLISH)
        assertTrue(dictIntents.isNotEmpty())
        val dictFallback = dictIntents.last()
        assertEquals(Intent.ACTION_VIEW, dictFallback.action)
        assertTrue(dictFallback.hasCategory(Intent.CATEGORY_BROWSABLE))
        assertEquals("www.google.com", dictFallback.data?.host)
        assertEquals("define rain", dictFallback.data?.getQueryParameter("q"))

        assertEquals("", TextLookup.decodeJsString(null))
        assertEquals("", TextLookup.decodeJsString("null"))
        assertEquals("hello \"world\"\nnext", TextLookup.decodeJsString("\"hello \\\"world\\\"\\nnext\""))
    }

    @Test
    fun epubPagedSelectionLaunchesTranslateAndDictionary() {
        verifyEpubSelection(ReadingMode.PAGED)
    }

    @Test
    fun epubContinuousSelectionLaunchesTranslateAndDictionary() {
        verifyEpubSelection(ReadingMode.CONTINUOUS)
    }

    private fun verifyEpubSelection(mode: ReadingMode) {
        val original = Appearance.load(app)
        try {
            original.copy(textMode = mode).save(app)
            val book = fixture("field-notes.epub")
            resetToFirstChapter(book)

            open(book).use { scene ->
                val targetPoint = findWebWordPoint(scene, "station")
                val captured = AtomicReference<CapturedLookup?>(null)
                TextLookup.launcherOverride = { _, action, text, intents ->
                    captured.set(CapturedLookup(action, text, intents))
                    true
                }

                longPress(targetPoint)
                findActionMenuItem("Translate").click()

                val translateResult = awaitResult(captured, "Translate result in $mode")
                assertEquals(TextLookupAction.TRANSLATE, translateResult.action)
                assertTrue(translateResult.text.isNotBlank())
                assertEquals("translate.google.com", translateResult.intents.last().data?.host)

                captured.set(null)
                longPress(targetPoint)
                findActionMenuItem("Dictionary").click()

                val dictResult = awaitResult(captured, "Dictionary result in $mode")
                assertEquals(TextLookupAction.DICTIONARY, dictResult.action)
                assertTrue(dictResult.text.isNotBlank())
                assertEquals("www.google.com", dictResult.intents.last().data?.host)
                assertTrue(dictResult.intents.last().data?.getQueryParameter("q").orEmpty().startsWith("define "))
            }
        } finally {
            TextLookup.launcherOverride = null
            original.save(app)
        }
    }

    @Test
    fun plainTextSelectionLaunchesLookup() {
        val original = Appearance.load(app)
        val file = File(app.cacheDir, "lookup-sample-${System.currentTimeMillis()}.txt")
        file.writeText("Bright lantern beside the quiet harbor.\nAnother line follows for reading.\n")
        try {
            original.copy(textMode = ReadingMode.PAGED).save(app)
            val book = runBlocking { app.library.import(Uri.fromFile(file)) }
            resetToFirstChapter(book)

            open(book).use { scene ->
                val targetPoint = findWebWordPoint(scene, "lantern")
                val captured = AtomicReference<CapturedLookup?>(null)
                TextLookup.launcherOverride = { _, action, text, intents ->
                    captured.set(CapturedLookup(action, text, intents))
                    true
                }

                longPress(targetPoint)
                findActionMenuItem("Translate").click()

                val translateResult = awaitResult(captured, "TXT Translate lookup")
                assertEquals(TextLookupAction.TRANSLATE, translateResult.action)
                assertTrue("Expected lantern in '${translateResult.text}'", translateResult.text.contains("lantern", ignoreCase = true))

                captured.set(null)
                longPress(targetPoint)
                findActionMenuItem("Dictionary").click()

                val dictResult = awaitResult(captured, "TXT Dictionary lookup")
                assertEquals(TextLookupAction.DICTIONARY, dictResult.action)
                assertTrue("Expected lantern in '${dictResult.text}'", dictResult.text.contains("lantern", ignoreCase = true))
            }
        } finally {
            TextLookup.launcherOverride = null
            file.delete()
            original.save(app)
        }
    }

    @Test
    fun pdfLongPressSelectionSupportsTranslateDictionaryCopyAndSentence() {
        val original = Appearance.load(app)
        try {
            original.copy(pdfMode = ReadingMode.CONTINUOUS).save(app)
            val pdf = fixture("river-survey.pdf")
            runBlocking { app.library.books.savePosition(pdf.id, "1", 1.0 / 3) }

            val pageText = PdfSpeech.layout(app, app.library.file(pdf), 1)
            val wordSelection = findSamplePdfWord(pageText)
            val expectedWord = wordSelection.text

            open(pdf).use { scene ->
                val targetPoint = findPdfSelectionPoint(scene, wordSelection)
                val captured = AtomicReference<CapturedLookup?>(null)
                TextLookup.launcherOverride = { _, action, text, intents ->
                    captured.set(CapturedLookup(action, text, intents))
                    true
                }

                longPress(targetPoint)
                assertNotNull("Missing Copy in PDF menu", device.wait(Until.findObject(By.text("Copy")), 10_000))
                assertNotNull("Missing Translate in PDF menu", device.wait(Until.findObject(By.text("Translate")), 5_000))
                assertNotNull("Missing Dictionary in PDF menu", device.wait(Until.findObject(By.text("Dictionary")), 5_000))
                findActionMenuItem("Sentence").click()
                assertTrue(
                    "Sentence button should hide after expanding to full sentence",
                    device.wait(Until.gone(By.text("Sentence")), 5_000),
                )
                findActionMenuItem("Translate").click()

                val sentenceResult = awaitResult(captured, "PDF Sentence Translate")
                assertEquals(TextLookupAction.TRANSLATE, sentenceResult.action)
                assertTrue(
                    "Expected full sentence containing '$expectedWord', got '${sentenceResult.text}'",
                    sentenceResult.text.contains(" ") && sentenceResult.text.contains(expectedWord, ignoreCase = true),
                )

                captured.set(null)
                longPress(targetPoint)
                requireNotNull(device.wait(Until.findObject(By.text("Dictionary")), 10_000)).click()

                val dictResult = awaitResult(captured, "PDF Dictionary")
                assertEquals(TextLookupAction.DICTIONARY, dictResult.action)
                assertEquals(TextLookup.normalizeForDictionary(expectedWord), dictResult.text)

                val clipboard = app.getSystemService(ClipboardManager::class.java)
                clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("clear", ""))
                longPress(targetPoint)
                requireNotNull(device.wait(Until.findObject(By.text("Copy")), 10_000)).click()

                var copied = ""
                val deadline = SystemClock.elapsedRealtime() + 5_000
                while (SystemClock.elapsedRealtime() < deadline) {
                    scene.onActivity { activity ->
                        val cm = activity.getSystemService(ClipboardManager::class.java)
                        copied = cm?.primaryClip?.getItemAt(0)?.coerceToText(activity)?.toString().orEmpty()
                    }
                    if (copied == expectedWord) break
                    SystemClock.sleep(100)
                }
                assertEquals(expectedWord, copied)
            }
        } finally {
            TextLookup.launcherOverride = null
            original.save(app)
        }
    }

    @Test
    fun realDictionaryRedirectReturnsCleanlyToReader() {
        val probe = Intent(Intent.ACTION_VIEW, TextLookup.googleDictionaryUri("station"))
            .addCategory(Intent.CATEGORY_BROWSABLE)
        val hasHandler = queryActivities(probe).isNotEmpty()
        if (!hasHandler) return

        val original = Appearance.load(app)
        try {
            original.copy(textMode = ReadingMode.PAGED).save(app)
            val book = fixture("field-notes.epub")
            resetToFirstChapter(book)

            open(book).use { scene ->
                val targetPoint = findWebWordPoint(scene, "station")
                longPress(targetPoint)
                val dictItem = requireNotNull(device.wait(Until.findObject(By.text("Dictionary")), 10_000)) {
                    "Missing Dictionary menu item for real redirect"
                }
                dictItem.click()

                assertTrue(
                    "External lookup activity did not open",
                    device.wait(Until.hasObject(By.pkg(Regex("^(?!${Regex.escape(app.packageName)}$).*").toPattern())), 10_000),
                )
                device.pressBack()
                if (device.currentPackageName != app.packageName) {
                    device.pressBack()
                }
                if (device.currentPackageName != app.packageName) {
                    app.startActivity(
                        Intent(app, ReaderActivity::class.java)
                            .putExtra(ReaderActivity.BOOK_ID, book.id)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    )
                }
                assertTrue(
                    "Reader did not return to foreground cleanly",
                    device.wait(Until.hasObject(By.pkg(app.packageName)), 10_000),
                )
                revealReaderControls(device)
                assertNotNull(device.wait(Until.findObject(By.text("Appearance")), 10_000))
            }
        } finally {
            original.save(app)
        }
    }

    private fun fixture(name: String): Book {
        val file = File(app.cacheDir, name)
        instrumentation.context.assets.open(name).use { input -> file.outputStream().use { input.copyTo(it) } }
        return runBlocking { app.library.import(Uri.fromFile(file)) }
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

    private fun findActionMenuItem(label: String, timeoutMs: Long = 10_000): UiObject2 {
        device.wait(Until.findObject(By.text(label)), minOf(timeoutMs, 3_000))?.let { return it }
        device.wait(Until.findObject(By.descContains("More")), 2_000)?.click()
        return requireNotNull(device.wait(Until.findObject(By.text(label)), timeoutMs)) {
            "Missing '$label' in selection menu"
        }
    }

    private fun awaitResult(ref: AtomicReference<CapturedLookup?>, description: String): CapturedLookup {
        val deadline = SystemClock.elapsedRealtime() + 10_000
        while (SystemClock.elapsedRealtime() < deadline) {
            ref.get()?.let { return it }
            SystemClock.sleep(100)
        }
        fail("Timed out waiting for $description")
        error("Unreachable")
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
                        return JSON.stringify({outOfView: true, xRatio, yRatio});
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

        val lastRaw = AtomicReference<String?>()
        val deadline = SystemClock.elapsedRealtime() + 20_000
        while (SystemClock.elapsedRealtime() < deadline) {
            val found = AtomicReference<Point?>(null)
            val latch = CountDownLatch(1)
            scene.onActivity { activity ->
                val webViews = (activity.window.decorView as ViewGroup).descendants.filterIsInstance<WebView>().filter { it.isShown }.toList()
                if (webViews.isEmpty()) {
                    latch.countDown()
                    return@onActivity
                }
                var remaining = webViews.size
                for (wv in webViews) {
                    wv.evaluateJavascript(script) { raw ->
                        lastRaw.set(raw)
                        val decoded = TextLookup.decodeJsString(raw)
                        if (decoded.startsWith("{")) {
                            val json = JSONObject(decoded)
                            if (json.has("xRatio") && !json.optBoolean("outOfView", false)) {
                                val loc = IntArray(2)
                                wv.getLocationOnScreen(loc)
                                val px = (loc[0] + json.getDouble("xRatio") * wv.width).roundToInt()
                                val py = (loc[1] + json.getDouble("yRatio") * wv.height).roundToInt()
                                found.compareAndSet(null, Point(px, py))
                            }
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
        fail("Could not find visible WebView coordinates for word '$word' (lastRaw=${lastRaw.get()})")
        error("Unreachable")
    }

    private fun findSamplePdfWord(pageText: PdfPageText): PdfTextSelection {
        for (yi in 5..95 step 2) {
            val y = yi / 100f
            for (xi in 5..95 step 2) {
                val x = xi / 100f
                val word = pageText.wordAt(1, x, y) ?: continue
                if (word.text.length >= 4 && word.rects.isNotEmpty()) {
                    val sentence = pageText.sentenceSelectionAt(1, word.range)
                    if (sentence != null && sentence.text.contains(" ")) {
                        return word
                    }
                }
            }
        }
        fail("Could not find a multi-word sentence with a 4+ char word on page 1 of PDF")
        error("Unreachable")
    }

    private fun findPdfSelectionPoint(scene: ActivityScenario<ReaderActivity>, selection: PdfTextSelection): Point {
        val deadline = SystemClock.elapsedRealtime() + 20_000
        while (SystemClock.elapsedRealtime() < deadline) {
            val found = AtomicReference<Point?>(null)
            scene.onActivity { activity ->
                val pdfView = (activity.window.decorView as ViewGroup).descendants.filterIsInstance<PdfReadingView>().firstOrNull {
                    it.isShown && it.pageCount > 0
                } ?: return@onActivity
                val viewRect = pdfView.selectionViewRect(selection.page, selection.rects) ?: return@onActivity
                if (viewRect.width() > 0 && viewRect.height() > 0) {
                    val loc = IntArray(2)
                    pdfView.getLocationOnScreen(loc)
                    found.set(Point(loc[0] + viewRect.centerX(), loc[1] + viewRect.centerY()))
                }
            }
            found.get()?.let { return it }
            SystemClock.sleep(150)
        }
        fail("Could not resolve screen coordinates for PDF word '${selection.text}'")
        error("Unreachable")
    }

    @Suppress("DEPRECATION")
    private fun queryActivities(intent: Intent) =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            app.packageManager.queryIntentActivities(
                intent,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()),
            )
        } else {
            app.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        }
}
