package com.sigmoid1723.bookreader

import android.content.Intent
import android.graphics.Paint
import android.graphics.drawable.ColorDrawable
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.ui.graphics.toArgb
import androidx.core.view.children
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.github.barteksc.pdfviewer.PDFView
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.json.JSONObject
import org.readium.r2.navigator.Navigator
import org.readium.r2.navigator.preferences.Theme

@RunWith(AndroidJUnit4::class)
class ReaderSmokeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as BookreaderApp
    private val library = app.library

    @Test fun importAndRenderEpub() {
        val file = File(app.cacheDir, "field-notes.epub")
        instrumentation.context.assets.open(file.name).use { source ->
            file.outputStream().use { source.copyTo(it) }
        }
        val book = runBlocking { library.import(Uri.fromFile(file)) }
        assertEquals("Field Notes", book.title)
        assertEquals("EPUB", book.format)
        runBlocking {
            assertEquals(book.id, library.import(Uri.fromFile(file)).id)
            assertEquals(1, library.books.observeBooks().first().count { it.id == book.id })
            // Start this fixture on chapter one even when repeating the suite on the same emulator.
            val publication = library.open(library.file(book))
            try {
                val start = requireNotNull(publication.locatorFromLink(publication.readingOrder.first()))
                library.books.savePosition(book.id, start.toJSON().toString(), 0.0)
            } finally {
                publication.close()
            }
        }
        launch(book).use { scene ->
            val foundText = AtomicBoolean(false)
            eventually {
                scene.onActivity { activity ->
                    activity.window.decorView.descendants().filterIsInstance<WebView>().forEach {
                        it.evaluateJavascript("document.body.innerText") { text ->
                            if (text.contains("Rain on the station roof")) foundText.set(true)
                        }
                    }
                }
                foundText.get()
            }
            val device = UiDevice.getInstance(instrumentation)
            device.wait(Until.findObject(By.text("Got it")), 2_000)?.click()
            requireNotNull(device.wait(Until.findObject(By.text("Continue to Sun")), 10_000)).click()
            eventually {
                runBlocking { library.books.find(book.id)?.locator }
                    ?.let { JSONObject(it).getString("href") } == "two.xhtml"
            }
            assertFalse(device.hasObject(By.text("Next")))
        }
        launch(book).use { scene ->
            eventually {
                var chapter: String? = null
                scene.onActivity {
                    val navigator = it.supportFragmentManager.fragments.filterIsInstance<Navigator>().firstOrNull()
                    chapter = navigator?.currentLocator?.value?.href?.toString()
                }
                chapter == "two.xhtml"
            }
        }
    }

    @Test fun pdfOpensAndRestoresPage() {
        val file = File(app.cacheDir, "platforms.pdf")
        val document = PdfDocument()
        try {
            for (i in 1..3) {
                val page = document.startPage(PdfDocument.PageInfo.Builder(360, 480, i).create())
                page.canvas.drawText("Platform $i", 20f, 40f, Paint().apply { textSize = 20f })
                document.finishPage(page)
            }
            file.outputStream().use(document::writeTo)
        } finally {
            document.close()
        }
        val book = runBlocking { library.import(Uri.fromFile(file)) }
        assertEquals("PDF", book.format)
        launch(book).use { scene ->
            lateinit var viewer: PDFView
            eventually {
                var loaded = false
                scene.onActivity {
                    val pdf = it.window.decorView.descendants().filterIsInstance<PDFView>().firstOrNull()
                    if (pdf?.pageCount == 3 && pdf.hasWindowFocus()) {
                        viewer = pdf
                        pdf.jumpTo(0, false)
                        loaded = true
                    }
                }
                loaded
            }
            val device = UiDevice.getInstance(instrumentation)
            device.wait(Until.findObject(By.text("Got it")), 2_000)?.click()
            val page = requireNotNull(device.wait(Until.findObject(By.desc("PDF page 1 of 3")), 10_000))
            page.pinchOpen(.8f, 500)
            eventually {
                var zoom = 1f
                scene.onActivity { zoom = viewer.zoom }
                zoom > 1.1f
            }
            scene.onActivity { viewer.resetZoom() }
            page.swipe(Direction.UP, .85f)
            eventually {
                var pageIndex = 0
                scene.onActivity { pageIndex = viewer.currentPage }
                pageIndex > 0
            }
            scene.onActivity { viewer.jumpTo(1, false) }
            fun viewport(): List<Number> {
                lateinit var bounds: List<Number>
                scene.onActivity {
                    val position = IntArray(2)
                    viewer.getLocationOnScreen(position)
                    bounds = listOf(position[0], position[1], viewer.width, viewer.height,
                        viewer.zoom, viewer.currentXOffset, viewer.currentYOffset, viewer.currentPage)
                }
                return bounds
            }
            val originalViewport = viewport()
            assertFalse(device.hasObject(By.text("Read aloud")))
            fun tapPage() = requireNotNull(device.wait(Until.findObject(By.desc("PDF page 2 of 3")), 10_000)).click()
            tapPage()
            requireNotNull(device.wait(Until.findObject(By.text("2 / 3")), 10_000)).click()
            requireNotNull(device.wait(Until.findObject(By.text("Cancel")), 10_000)).click()
            assertEquals(originalViewport, viewport())
            val originalAppearance = Appearance.load(app)
            try {
                val theme = if (originalAppearance.theme == Theme.DARK) Theme.SEPIA else Theme.DARK
                val choice = originalAppearance.copy(theme = theme)
                requireNotNull(device.wait(Until.findObject(By.text("Appearance")), 10_000)).click()
                assertFalse(device.hasObject(By.text("Font size")))
                requireNotNull(device.findObject(By.text(if (theme == Theme.DARK) "Dark" else "Sepia"))).click()
                requireNotNull(device.findObject(By.text("Apply"))).click()
                eventually { Appearance.load(app) == choice }
                scene.onActivity {
                    assertEquals(choice.colors.background.toArgb(), (viewer.background as ColorDrawable).color)
                }
                assertEquals(originalViewport, viewport())
            } finally {
                originalAppearance.save(app)
            }
            tapPage()
            assertTrue(device.wait(Until.gone(By.text("Read aloud")), 5_000))
            assertEquals(originalViewport, viewport())

            scene.onActivity { viewer.jumpTo(2, false) }
            eventually { runBlocking { library.books.find(book.id)?.locator == "3" } }
        }
        launch(book).use { scene ->
            eventually {
                var resumed = false
                scene.onActivity {
                    val viewer = it.window.decorView.descendants().filterIsInstance<PDFView>().firstOrNull()
                    resumed = viewer?.pageCount == 3 && viewer.currentPage == 2
                }
                resumed
            }
        }
    }

    @Test fun invalidBookLeavesLibraryUnchanged() {
        val file = File(app.cacheDir, "broken.epub").apply { writeText("unreadable") }
        runBlocking {
            val before = library.books.observeBooks().first()
            assertThrows(IOException::class.java) { runBlocking { library.import(Uri.fromFile(file)) } }
            assertEquals(before, library.books.observeBooks().first())
        }
    }

    private fun launch(book: Book): ActivityScenario<ReaderActivity> =
        ActivityScenario.launch(Intent(app, ReaderActivity::class.java).putExtra(ReaderActivity.BOOK_ID, book.id))

    private fun View.descendants(): Sequence<View> = sequence {
        yield(this@descendants)
        if (this@descendants is ViewGroup) children.forEach { yieldAll(it.descendants()) }
    }

    private fun eventually(check: () -> Boolean) {
        val end = android.os.SystemClock.elapsedRealtime() + 30_000
        while (android.os.SystemClock.elapsedRealtime() < end) {
            if (check()) return
            Thread.sleep(150)
        }
        fail("Reader did not reach the expected state within 30 seconds.")
    }
}
