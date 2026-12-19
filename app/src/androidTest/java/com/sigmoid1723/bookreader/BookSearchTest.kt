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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BookSearchTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as BookreaderApp
    private val device = UiDevice.getInstance(instrumentation)

    @Test fun epubResultOpensPassageInBothReadingModes() {
        val original = Appearance.load(app)
        try {
            val book = fixture("harbour.epub")
            val start = runBlocking {
                val publication = app.library.open(book)
                try {
                    requireNotNull(publication.locatorFromLink(publication.readingOrder.first()))
                } finally {
                    publication.close()
                }
            }
            for (mode in ReadingMode.entries) {
                Appearance(textMode = mode).save(app)
                runBlocking { app.library.books.savePosition(book.id, start.toJSON().toString(), 0.0) }
                open(book).use { reader ->
                    try {
                        revealReaderControls(device)
                        reader.onActivity {
                            ReadAloudService.send(it, book.id, SpeechCommand.START, start)
                        }
                        awaitSpeech(book, SpeechStatus.PLAYING)
                        find("berth 29,")
                        clickSnippet("At berth 29, the tide")
                        assertTrue("Matching paragraph and highlight are visible in $mode", awaitVisibleBerth(reader))
                        assertTrue(ReadAloudService.state.value.status == SpeechStatus.PLAYING)
                    } finally {
                        reader.onActivity { ReadAloudService.send(it, book.id, SpeechCommand.STOP) }
                    }
                }
            }
        } finally {
            original.save(app)
        }
    }

    @Test fun plainTextSearchIsCaseInsensitiveAndJumpsToTheMatchingSection() {
        val file = File(app.cacheDir, "search-fixture.txt")
        file.writeText("These are field notes. ".repeat(1_500) + "\nThe AMBER LANTERN marks the trail.")
        val book = runBlocking { app.library.import(Uri.fromFile(file)) }
        val start = runBlocking {
            val publication = app.library.open(book)
            try { requireNotNull(publication.locatorFromLink(publication.readingOrder.first())) }
            finally { publication.close() }
        }
        val original = Appearance.load(app)
        try {
            for (mode in ReadingMode.entries) {
                original.copy(textMode = mode).save(app)
                runBlocking { app.library.books.savePosition(book.id, start.toJSON().toString(), 0.0) }
                open(book).use {
                    find("amber lantern")
                    clickSnippet("AMBER LANTERN")
                    val deadline = SystemClock.elapsedRealtime() + 15_000
                    var section = false
                    while (SystemClock.elapsedRealtime() < deadline && !section) {
                        section = runBlocking {
                            app.library.books.find(book.id)?.locator?.contains("part2.xhtml") == true
                        }
                        if (!section) SystemClock.sleep(100)
                    }
                    assertTrue("The saved position is in the matching section in $mode", section)
                }
            }
        } finally {
            original.save(app)
        }
    }

    @Test fun pdfResultOpensItsPageAndScansHaveNoSelectableMatches() {
        val pdf = fixture("river-survey.pdf")
        val original = Appearance.load(app)
        try {
            for (mode in ReadingMode.entries) {
                original.copy(pdfMode = mode).save(app)
                runBlocking { app.library.books.savePosition(pdf.id, "1", 1.0 / 3) }
                open(pdf).use { reader ->
                    try {
                        revealReaderControls(device)
                        reader.onActivity { ReadAloudService.send(it, pdf.id, SpeechCommand.START, PdfSpeech.locator(1)) }
                        awaitSpeech(pdf, SpeechStatus.PLAYING)
                        control(By.desc("Pause")).click()
                        val passage = awaitSpeech(pdf, SpeechStatus.PAUSED).passage
                        find("final marker")
                        clickSnippet("The final marker")
                        control(By.text("3 / 3"))
                        control(By.desc("Close search")).click()
                        control(By.text("1 / 3"))
                        assertTrue(ReadAloudService.state.value.status == SpeechStatus.PAUSED)
                        assertTrue(ReadAloudService.state.value.passage == passage)
                    } finally {
                        reader.onActivity { ReadAloudService.send(it, pdf.id, SpeechCommand.STOP) }
                    }
                }
            }
        } finally {
            original.save(app)
        }
        open(fixture("scan.pdf")).use {
            find("river")
            assertTrue(device.wait(Until.hasObject(By.text("No matches in selectable text.")), 15_000))
        }
    }

    @Test fun searchBrowsingKeepsPlayingAndPausedNarrationAtItsPassage() {
        val file = File(app.cacheDir, "search-and-listen.txt")
        file.writeText((1..80).joinToString("") { "Listen to the river outside station $it.\n" } +
            "Listen to the river and the wind. ".repeat(1000) +
            "\nFirst amber lantern.\n" + "An intervening page of field notes.\n".repeat(180) + "Second amber lantern.")
        val book = runBlocking { app.library.import(Uri.fromFile(file)) }
        val first = runBlocking {
            val publication = app.library.open(book)
            try { requireNotNull(publication.locatorFromLink(publication.readingOrder.first())) }
            finally { publication.close() }
        }
        open(book).use { reader ->
            try {
                revealReaderControls(device)
                reader.onActivity { ReadAloudService.send(it, book.id, SpeechCommand.START, first) }
                awaitSpeech(book, SpeechStatus.PLAYING)
                find("amber lantern")
                clickSnippet("First amber lantern")
                control(By.text("1 of 2"))
                assertTxtMatchVisible(reader, "First amber lantern.")
                control(By.desc("Next match")).click()
                control(By.text("2 of 2"))
                assertTxtMatchVisible(reader, "Second amber lantern.")
                val playing = awaitSpeech(book, SpeechStatus.PLAYING)
                assertTrue(playing.passage?.href == first.href)
                val advanced = runBlocking {
                    kotlinx.coroutines.withTimeoutOrNull(18_000) {
                        ReadAloudService.state.first {
                            it.bookId == book.id && it.status == SpeechStatus.PLAYING &&
                                it.passage?.href == first.href &&
                                (it.passage != playing.passage || it.wordOffset != playing.wordOffset)
                        }
                    }
                }
                assertTrue("Narration advances with the second search match open", advanced != null)
                assertTxtMatchVisible(reader, "Second amber lantern.")
                control(By.desc("Close search")).click()
                awaitSavedHref(book, first.href.toString())
                assertTrue(ReadAloudService.state.value.status == SpeechStatus.PLAYING)
                control(By.desc("Pause")).click()
                val paused = awaitSpeech(book, SpeechStatus.PAUSED)
                find("amber lantern")
                clickSnippet("Second amber lantern")
                control(By.desc("Previous match")).click()
                control(By.text("1 of 2"))
                assertTxtMatchVisible(reader, "First amber lantern.")
                control(By.text("Results")).click()
                control(By.text("Current match"))
                assertTrue(control(By.clazz("android.widget.EditText")).text.contains("amber lantern"))
                clickSnippet("Second amber lantern")
                assertTxtMatchVisible(reader, "Second amber lantern.")
                control(By.desc("Close search")).click()
                assertTrue(ReadAloudService.state.value.status == SpeechStatus.PAUSED)
                assertTrue(ReadAloudService.state.value.passage == paused.passage)
                awaitSavedHref(book, first.href.toString())
            } finally {
                reader.onActivity { ReadAloudService.send(it, book.id, SpeechCommand.STOP) }
            }
        }
    }

    @Test fun tappingResultHighlightsTheChosenOccurrenceWithinOneParagraph() {
        val text = "The watchman lit an amber lantern. The sailor doused an amber lantern."
        val file = File(app.cacheDir, "adjacent-search-results.txt").apply { writeText(text) }
        val book = runBlocking { app.library.import(Uri.fromFile(file)) }
        open(book).use { reader ->
            find("amber lantern")
            val snippets = By.text(Pattern.compile(".*amber lantern.*", Pattern.DOTALL)).clazz("android.widget.TextView")
            assertTrue(device.wait(Until.hasObject(snippets), 15_000))
            val results = device.findObjects(snippets)
            assertTrue("Both result snippets are visible", results.size == 2)
            results.first().click()
            control(By.text("1 of 2"))
            assertTxtMatchVisible(reader, text, text.indexOf("amber lantern"))
            control(By.text("Results")).click()
            control(By.text("Current match"))
            device.findObjects(snippets).last().click()
            control(By.text("2 of 2"))
            assertTxtMatchVisible(reader, text, text.lastIndexOf("amber lantern"))
        }
    }

    private fun awaitSpeech(book: Book, status: SpeechStatus) = runBlocking {
        withTimeout(20_000) { ReadAloudService.state.first { it.bookId == book.id && it.status == status && it.passage != null } }
    }

    private fun fixture(name: String): Book {
        val local = File(app.cacheDir, name)
        instrumentation.context.assets.open(name).use { input -> local.outputStream().use { input.copyTo(it) } }
        return runBlocking { app.library.import(Uri.fromFile(local)) }
    }

    private fun open(book: Book): ActivityScenario<ReaderActivity> =
        ActivityScenario.launch(Intent(app, ReaderActivity::class.java).putExtra(ReaderActivity.BOOK_ID, book.id))

    private fun control(selector: BySelector) =
        requireNotNull(device.wait(Until.findObject(selector), 15_000)) { "Missing $selector" }

    private fun find(query: String) {
        revealReaderControls(device)
        control(By.desc("Find in book")).click()
        control(By.clazz("android.widget.EditText")).text = query
    }

    private fun clickSnippet(quote: String) {
        val selector = By.text(Pattern.compile(".*${Pattern.quote(quote)}.*", Pattern.DOTALL))
        repeat(3) { attempt ->
            device.waitForIdle(1_000)
            control(selector).click()
            if (device.wait(Until.gone(By.text("Find in book")), 3_000)) return
            if (attempt == 0 && device.hasObject(By.text("Find in book"))) {
                device.pressBack()
                device.waitForIdle(500)
            }
        }
    }

    private fun awaitSavedHref(book: Book, href: String) {
        val returned = runBlocking {
            kotlinx.coroutines.withTimeoutOrNull(12_000) {
                while (app.library.books.find(book.id)?.locator?.contains(href) != true)
                    kotlinx.coroutines.delay(100)
                true
            }
        }
        assertTrue("Closing search returns to $href", returned == true)
    }

    private fun assertTxtMatchVisible(
        reader: ActivityScenario<ReaderActivity>, phrase: String, offset: Int = phrase.indexOf("amber lantern"),
    ) {
        val script = """
            (() => {
                const matches = (doc, layer, selector, left = 0, top = 0) => {
                    const p = [...(doc?.querySelectorAll('p') || [])].find(el => el.textContent === ${org.json.JSONObject.quote(phrase)});
                    if (!p) return false;
                    const range = doc.createRange();
                    range.setStart(p.firstChild, $offset);
                    range.setEnd(p.firstChild, $offset + 'amber lantern'.length);
                    const r = range.getClientRects()[0];
                    if (!r || r.width <= 0) return false;
                    const x = left + r.left + r.width / 2, y = top + r.top + r.height / 2;
                    return x >= 0 && x < innerWidth && y >= 0 && y < innerHeight &&
                        [...layer.querySelectorAll(selector)].some(el => {
                            const highlight = el.getBoundingClientRect();
                            return x >= highlight.left && x <= highlight.right && y >= highlight.top && y <= highlight.bottom;
                        });
                };
                if (document.querySelector('[data-group=speech] [data-writing-mode], .speech div')) return false;
                return matches(document, document, '[data-group=search] [data-writing-mode]') ||
                    [...document.querySelectorAll('section iframe')].some(frame => {
                        const rect = frame.getBoundingClientRect();
                        return matches(frame.contentDocument, frame.parentElement, '.search-match div', rect.left, rect.top);
                    });
            })()
        """.trimIndent()
        val shown = AtomicBoolean(false)
        val deadline = SystemClock.elapsedRealtime() + 10_000
        while (!shown.get() && SystemClock.elapsedRealtime() < deadline) {
            reader.onActivity { activity ->
                val host = activity.findViewById<ViewGroup>(android.R.id.content)
                host.descendants.filterIsInstance<WebView>().filter { it.isShown }.forEach { view ->
                    view.evaluateJavascript(script) { if (it == "true") shown.set(true) }
                }
            }
            if (!shown.get()) SystemClock.sleep(100)
        }
        assertTrue("Highlighted occurrence at offset $offset in $phrase", shown.get())
    }

    private fun awaitVisibleBerth(reader: ActivityScenario<ReaderActivity>): Boolean {
        val found = AtomicBoolean(false)
        val deadline = SystemClock.elapsedRealtime() + 15_000
        val visible = """
            (() => {
                const frames = [...document.querySelectorAll('iframe')];
                const inView = (doc, frame) => {
                    const match = doc?.getElementById('berth29');
                    if (!match) return false;
                    const range = doc.createRange();
                    range.setStart(match.firstChild, 3);
                    range.setEnd(match.firstChild, 12);
                    const rect = range.getBoundingClientRect();
                    const x = rect.left + (frame?.left || 0);
                    const y = rect.top + (frame?.top || 0);
                    return rect.width > 0 && x >= 0 && x < innerWidth && y >= 0 && y < innerHeight;
                };
                return (inView(document) && !!document.querySelector('[data-group=search] [data-writing-mode]')) ||
                    frames.some(frame => inView(frame.contentDocument, frame.getBoundingClientRect()) &&
                        !!frame.parentElement.querySelector('.search-match div'));
            })()
        """.trimIndent()
        while (SystemClock.elapsedRealtime() < deadline && !found.get()) {
            reader.onActivity { activity ->
                val readerContent = activity.findViewById<ViewGroup>(android.R.id.content)
                readerContent.descendants.filterIsInstance<WebView>().filter { it.isShown }.forEach { web ->
                    web.evaluateJavascript(visible) { if (it == "true") found.set(true) }
                }
            }
            if (!found.get()) SystemClock.sleep(100)
        }
        return found.get()
    }
}
