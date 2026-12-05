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
                    requireNotNull(publication.locatorFromLink(publication.readingOrder.first())).toJSON().toString()
                } finally {
                    publication.close()
                }
            }
            for (mode in ReadingMode.entries) {
                Appearance(textMode = mode).save(app)
                runBlocking { app.library.books.savePosition(book.id, start, 0.0) }
                open(book).use { reader ->
                    find("berth 29,")
                    clickSnippet("At berth 29, the tide")
                    assertTrue("Matching paragraph is visible in $mode", awaitVisibleBerth(reader))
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
            assertTrue("The saved position is in the matching section", section)
        }
    }

    @Test fun pdfResultOpensItsPageAndScansHaveNoSelectableMatches() {
        open(fixture("river-survey.pdf")).use {
            find("final marker")
            clickSnippet("The final marker")
            assertTrue(device.wait(Until.hasObject(By.text("3 / 3")), 15_000))
        }
        open(fixture("scan.pdf")).use {
            find("river")
            assertTrue(device.wait(Until.hasObject(By.text("No matches in selectable text.")), 15_000))
        }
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

    private fun clickSnippet(quote: String) =
        control(By.text(Pattern.compile(".*${Pattern.quote(quote)}.*", Pattern.DOTALL))).click()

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
                return inView(document) || frames.some(frame => inView(frame.contentDocument, frame.getBoundingClientRect()));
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
