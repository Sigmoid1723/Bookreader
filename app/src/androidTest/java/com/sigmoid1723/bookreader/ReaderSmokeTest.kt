package com.sigmoid1723.bookreader

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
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

@RunWith(AndroidJUnit4::class)
class ReaderSmokeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as BookreaderApp
    private val library = app.library

    @Test fun importAndRenderEpub() {
        val originalAppearance = Appearance.load(app)
        try {
            originalAppearance.copy(textMode = ReadingMode.PAGED).save(app)
            verifyPagedEpubImport()
        } finally {
            originalAppearance.save(app)
        }
    }

    private fun verifyPagedEpubImport() {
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
            val followedLink = AtomicBoolean(false)
            eventually {
                scene.onActivity { activity ->
                    activity.window.decorView.descendants().filterIsInstance<WebView>().filter { it.isShown }.forEach {
                        it.evaluateJavascript("""(() => {
                            if (!document.body?.innerText.includes('Rain on the station roof')) return false;
                            const link = document.querySelector('a[href="two.xhtml"]');
                            if (!link || link.textContent.trim() !== 'Continue to Sun') return false;
                            link.click();
                            return true;
                        })()""") { result ->
                            if (result == "true") followedLink.set(true)
                        }
                    }
                }
                followedLink.get()
            }
            val device = UiDevice.getInstance(instrumentation)
            eventually {
                val saved = runBlocking { library.books.find(book.id) }
                saved?.locator?.let { JSONObject(it).getString("href") } == "two.xhtml" && saved.progress == 1.0
            }
            revealReaderControls(device)
            assertTrue(device.wait(Until.hasObject(By.text("100% read")), 10_000))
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
        val originalAppearance = Appearance.load(app)
        try {
            originalAppearance.copy(pdfMode = ReadingMode.CONTINUOUS).save(app)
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
                assertFalse(device.hasObject(By.desc("Read aloud")))
                fun tapPage() = requireNotNull(device.wait(Until.findObject(By.desc("PDF page 2 of 3")), 10_000)).click()
                tapPage()
                requireNotNull(device.wait(Until.findObject(By.text("2 / 3")), 10_000)).click()
                requireNotNull(device.wait(Until.findObject(By.text("Cancel")), 10_000)).click()
                assertEquals(originalViewport, viewport())
                val baseAppearance = Appearance.load(app)
                val theme = if (baseAppearance.theme == DisplayMode.DARK) DisplayMode.LIGHT else DisplayMode.DARK
                val choice = baseAppearance.copy(theme = theme)
                requireNotNull(device.wait(Until.findObject(By.text("Appearance")), 10_000)).click()
                assertFalse(device.hasObject(By.text("Font size")))
                requireNotNull(device.findObject(By.text(theme.label))).click()
                requireNotNull(device.findObject(By.text("Apply"))).click()
                eventually { Appearance.load(app) == choice }
                scene.onActivity {
                    assertEquals(choice.colors(app.resources.configuration).background.toArgb(), (viewer.background as ColorDrawable).color)
                }
                assertEquals(originalViewport, viewport())
                tapPage()
                assertTrue(device.wait(Until.gone(By.desc("Read aloud")), 5_000))
                assertEquals(originalViewport, viewport())

                scene.onActivity { viewer.jumpTo(2, false) }
                eventually {
                    val saved = runBlocking { library.books.find(book.id) }
                    saved?.locator == "3" && saved.progress == 1.0
                }
                revealReaderControls(device)
                assertTrue(device.wait(Until.hasObject(By.text("100% read")), 10_000))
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
        } finally {
            originalAppearance.save(app)
        }
    }

    @Test fun pdfPageInversionPreservesViewportAndRestoresOriginalColors() {
        val file = File(app.cacheDir, "color-swatch.pdf")
        val document = PdfDocument()
        try {
            val page = document.startPage(PdfDocument.PageInfo.Builder(360, 480, 1).create())
            page.canvas.drawColor(Color.BLUE)
            document.finishPage(page)
            file.outputStream().use(document::writeTo)
        } finally {
            document.close()
        }
        val book = runBlocking { library.import(Uri.fromFile(file)) }
        val device = UiDevice.getInstance(instrumentation)

        fun toggleInversion(action: String) {
            revealReaderControls(device)
            requireNotNull(device.wait(Until.findObject(By.text("Appearance")), 10_000)).click()
            assertFalse(device.hasObject(By.text("Font")))
            requireNotNull(device.wait(Until.findObject(By.text("Invert page colors")), 10_000)).click()
            requireNotNull(device.findObject(By.text(action))).click()
        }

        fun awaitPageColor(scene: ActivityScenario<ReaderActivity>, expected: Int) = eventually {
            var color: Int? = null
            scene.onActivity { activity ->
                val viewer = activity.window.decorView.descendants().filterIsInstance<PDFView>().firstOrNull()
                if (viewer != null && viewer.pageCount == 1 && viewer.width > 0) {
                    val sample = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
                    try {
                        val canvas = Canvas(sample)
                        canvas.translate(-(viewer.width / 2f), -(viewer.height / 2f))
                        viewer.draw(canvas)
                        color = sample.getPixel(0, 0)
                    } finally {
                        sample.recycle()
                    }
                }
            }
            color == expected
        }

        val originalAppearance = Appearance.load(app)
        val darkTheme = originalAppearance.copy(theme = DisplayMode.DARK, invertPdfColors = false)
        darkTheme.save(app)
        try {
            launch(book).use { scene ->
                awaitPageColor(scene, Color.BLUE)
                revealReaderControls(device)
                lateinit var viewer: PDFView
                scene.onActivity { activity ->
                    viewer = activity.window.decorView.descendants().filterIsInstance<PDFView>().single()
                    viewer.zoomTo(1.5f)
                }
                fun viewport() = listOf(viewer.currentPage, viewer.zoom, viewer.currentXOffset, viewer.currentYOffset)
                lateinit var before: List<Number>
                scene.onActivity { before = viewport() }
                toggleInversion("Cancel")
                awaitPageColor(scene, Color.BLUE)
                assertEquals(darkTheme, Appearance.load(app))
                toggleInversion("Apply")
                awaitPageColor(scene, Color.YELLOW)
                scene.onActivity { assertEquals(before, viewport()) }
                assertEquals(darkTheme.copy(invertPdfColors = true), Appearance.load(app))
            }
            launch(book).use { scene ->
                awaitPageColor(scene, Color.YELLOW)
                toggleInversion("Apply")
                awaitPageColor(scene, Color.BLUE)
                assertEquals(darkTheme, Appearance.load(app))
            }
        } finally {
            originalAppearance.save(app)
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
