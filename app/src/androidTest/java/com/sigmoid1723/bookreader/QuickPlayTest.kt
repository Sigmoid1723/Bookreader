package com.sigmoid1723.bookreader

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url

@OptIn(ExperimentalReadiumApi::class)
@RunWith(AndroidJUnit4::class)
class QuickPlayTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as BookreaderApp
    private val device = UiDevice.getInstance(instrumentation)

    @Test
    fun continueSubtitleLogicCoversActiveListeningReadingAndComics() {
        val prefs = ReadAloudService.settings(app)
        val tag = "qp-unit-${System.currentTimeMillis()}"
        val epub = Book("$tag-epub", "Harbour", "Ada", "EPUB", 10L)
        val pdf = Book("$tag-pdf", "River", "Ben", "PDF", 9L, locator = "3", progress = 0.5)
        val comic = Book("$tag-cbz", "Strip", "Cal", "CBZ", 8L)

        try {
            assertTrue(QuickPlayHelper.isQuickPlayable(epub))
            assertTrue(QuickPlayHelper.isQuickPlayable(pdf))
            assertFalse(QuickPlayHelper.isQuickPlayable(comic))

            assertEquals(
                "Start from beginning",
                QuickPlayHelper.continueSubtitle(epub, SpeechState(), prefs).text,
            )
            assertEquals(
                "Continue · Page 3",
                QuickPlayHelper.continueSubtitle(pdf, SpeechState(), prefs).text,
            )

            ReadAloudPrefs.setReadingSection(app, epub.id, "The quay")
            val readingEpub = epub.copy(locator = """{"href":"quay.xhtml","type":"application/xhtml+xml"}""", progress = 0.4)
            assertEquals(
                "Continue · The quay",
                QuickPlayHelper.continueSubtitle(readingEpub, SpeechState(), prefs).text,
            )

            val savedLocator = Locator(
                href = Url("chap2.xhtml")!!,
                mediaType = org.readium.r2.shared.util.mediatype.MediaType.XHTML,
                title = "Chapter 2",
                locations = Locator.Locations(totalProgression = 0.25),
            )
            prefs.edit().putString(epub.id, savedLocator.toJSON().toString()).apply()
            ReadAloudPrefs.setListeningSection(app, epub.id, "Chapter 2: Harbor")
            assertEquals(
                "Continue · Chapter 2: Harbor",
                QuickPlayHelper.continueSubtitle(readingEpub, SpeechState(), prefs).text,
            )

            val loadingSub = QuickPlayHelper.continueSubtitle(
                readingEpub,
                SpeechState(bookId = epub.id, status = SpeechStatus.LOADING),
                prefs,
            )
            assertTrue(loadingSub.isLoading)
            assertEquals("Starting read-aloud…", loadingSub.text)

            val playingSub = QuickPlayHelper.continueSubtitle(
                readingEpub,
                SpeechState(bookId = epub.id, status = SpeechStatus.PLAYING, sectionLabel = "Chapter 2: Harbor"),
                prefs,
            )
            assertTrue(playingSub.isPlaying)
            assertEquals("Playing · Chapter 2: Harbor", playingSub.text)

            val pausedSub = QuickPlayHelper.continueSubtitle(
                readingEpub,
                SpeechState(bookId = epub.id, status = SpeechStatus.PAUSED, sectionLabel = "Chapter 2: Harbor"),
                prefs,
            )
            assertTrue(pausedSub.isActive)
            assertFalse(pausedSub.isPlaying)
            assertEquals("Paused · Chapter 2: Harbor", pausedSub.text)

            val errorSub = QuickPlayHelper.continueSubtitle(
                readingEpub,
                SpeechState(bookId = epub.id, status = SpeechStatus.ERROR, message = "Voice missing"),
                prefs,
            )
            assertTrue(errorSub.isError)
            assertEquals("Voice missing", errorSub.text)
        } finally {
            prefs.edit()
                .remove(epub.id)
                .remove(ReadAloudPrefs.listeningSectionKey(epub.id))
                .remove(ReadAloudPrefs.readingSectionKey(epub.id))
                .apply()
        }
    }

    @Test
    fun quickPlayToggleFiltersComicsShowsContinueSectionsAndPersists() {
        val libraryPrefs = app.getSharedPreferences("library", Context.MODE_PRIVATE)
        val readAloudPrefs = ReadAloudService.settings(app)
        val prevQuickPlay = libraryPrefs.getBoolean("quick_play_mode", false)
        val prevSort = libraryPrefs.getString("sort", null)
        val tag = System.currentTimeMillis()
        val epub = Book("qp-epub-$tag", "01 Quick EPUB $tag", "Author", "EPUB", tag,
            locator = """{"href":"c1.xhtml","type":"application/xhtml+xml","title":"Chapter One"}""", progress = 0.35)
        val pdf = Book("qp-pdf-$tag", "02 Quick PDF $tag", "Author", "PDF", tag - 1,
            locator = "3", progress = 0.5)
        val comic = Book("qp-cbz-$tag", "03 Quick Comic $tag", "Author", "CBZ", tag - 2)

        try {
            libraryPrefs.edit().putBoolean("quick_play_mode", false).putString("sort", LibrarySort.TITLE.name).apply()
            ReadAloudPrefs.setListeningSection(app, epub.id, "Chapter One")
            readAloudPrefs.edit().putString(epub.id, """{"href":"c1.xhtml","type":"application/xhtml+xml"}""").apply()
            runBlocking {
                app.library.books.insert(epub)
                app.library.books.insert(pdf)
                app.library.books.insert(comic)
            }

            ActivityScenario.launch(MainActivity::class.java).use {
                filterShelf("Quick")
                control(By.text(epub.title))
                control(By.text(pdf.title))
                control(By.text(comic.title))
                control(By.desc("Star ${epub.title}"))

                control(By.desc("Quick play")).click()
                control(By.text("Quick play"))
                control(By.text("Continue · Chapter One"))
                control(By.text("Continue · Page 3"))
                control(By.desc("Play ${epub.title}"))
                control(By.desc("Play ${pdf.title}"))
                assertFalse("Comics should be hidden in Quick play", device.hasObject(By.text(comic.title)))
                assertFalse("Star icon should be replaced in Quick play", device.hasObject(By.desc("Star ${epub.title}")))
            }

            ActivityScenario.launch(MainActivity::class.java).use {
                filterShelf("Quick")
                control(By.text("Quick play"))
                control(By.desc("Play ${epub.title}"))
                assertFalse(device.hasObject(By.text(comic.title)))

                control(By.desc("Exit quick play")).click()
                control(By.text(comic.title))
                control(By.desc("Star ${epub.title}"))
            }
        } finally {
            if (prevSort == null) libraryPrefs.edit().remove("sort").apply()
            else libraryPrefs.edit().putString("sort", prevSort).apply()
            libraryPrefs.edit().putBoolean("quick_play_mode", prevQuickPlay).apply()
            readAloudPrefs.edit()
                .remove(epub.id)
                .remove(ReadAloudPrefs.listeningSectionKey(epub.id))
                .apply()
            runBlocking { app.library.removeFromShelf(setOf(epub.id, pdf.id, comic.id)) }
        }
    }

    @Test
    fun quickPlayStartsSwitchesBooksWithoutOpeningReaderAndOpensFromMiniBar() {
        val libraryPrefs = app.getSharedPreferences("library", Context.MODE_PRIVATE)
        val readAloudPrefs = ReadAloudService.settings(app)
        val prevQuickPlay = libraryPrefs.getBoolean("quick_play_mode", false)
        val tag = System.currentTimeMillis()
        val epubFile = File.createTempFile("qp-harbour-$tag-", ".epub", app.cacheDir)
        val pdfFile = File.createTempFile("qp-river-$tag-", ".pdf", app.cacheDir)
        var epubBook: Book? = null
        var pdfBook: Book? = null

        try {
            libraryPrefs.edit().putBoolean("quick_play_mode", false).apply()
            copyAsset("harbour.epub", epubFile)
            copyAsset("river-survey.pdf", pdfFile)
            runBlocking {
                epubBook = app.library.import(Uri.fromFile(epubFile))
                pdfBook = app.library.import(Uri.fromFile(pdfFile))
            }
            val bookA = requireNotNull(epubBook)
            val bookB = requireNotNull(pdfBook)

            ActivityScenario.launch(MainActivity::class.java).use {
                control(By.desc("Quick play")).click()
                control(By.text("Quick play"))

                val playA = scrollToControl(By.desc("Play ${bookA.title}"))
                playA.click()

                assertTrue(
                    "Book A should start playing without opening ReaderActivity",
                    device.wait({ _: UiDevice ->
                        val s = ReadAloudService.state.value
                        s.bookId == bookA.id && s.status == SpeechStatus.PLAYING
                    }, 30_000),
                )
                // Verify we are still on the Library screen with the Now Playing mini-bar.
                control(By.text("Library"))
                control(By.desc("Pause read aloud"))
                control(By.desc("Stop read aloud"))
                assertFalse(device.hasObject(By.desc("Read aloud")))

                // Pause Book A from its row button.
                scrollToControl(By.desc("Pause ${bookA.title}")).click()
                assertTrue(device.wait({ _: UiDevice ->
                    val s = ReadAloudService.state.value
                    s.bookId == bookA.id && s.status == SpeechStatus.PAUSED
                }, 15_000))

                // Switch directly to Book B from the Quick Play list.
                scrollToControl(By.desc("Play ${bookB.title}")).click()
                assertTrue(
                    "Book B should start playing when switched from Quick Play",
                    device.wait({ _: UiDevice ->
                        val s = ReadAloudService.state.value
                        s.bookId == bookB.id && s.status == SpeechStatus.PLAYING
                    }, 30_000),
                )
                control(By.desc("Pause read aloud"))

                // Tapping the Now Playing mini-bar opens ReaderActivity for Book B.
                val miniBarTitle = requireNotNull(device.findObjects(By.text(bookB.title)).lastOrNull()) {
                    "Missing Now Playing mini-bar title for ${bookB.title}"
                }
                miniBarTitle.click()
                assertTrue(
                    "ReaderActivity should open for active Book B",
                    device.wait(Until.hasObject(By.desc("Playback controls")), 20_000),
                )
                revealReaderControls(device)
                device.pressBack()
                control(By.text("Library"))

                // Stop playback from the Now Playing mini-bar.
                control(By.desc("Stop read aloud")).click()
                assertTrue(device.wait({ _: UiDevice ->
                    ReadAloudService.state.value.status == SpeechStatus.IDLE
                }, 15_000))
            }
        } finally {
            ReadAloudService.state.value.bookId?.let { activeId ->
                ReadAloudService.send(app, activeId, SpeechCommand.STOP)
            }
            ReadAloudService.clearError()
            libraryPrefs.edit().putBoolean("quick_play_mode", prevQuickPlay).apply()
            listOfNotNull(epubBook?.id, pdfBook?.id).forEach { id ->
                readAloudPrefs.edit()
                    .remove(id)
                    .remove(ReadAloudPrefs.pausedAtKey(id))
                    .remove(ReadAloudPrefs.listeningSectionKey(id))
                    .remove(ReadAloudPrefs.readingSectionKey(id))
                    .apply()
            }
            runBlocking {
                val ids = listOfNotNull(epubBook?.id, pdfBook?.id).toSet()
                if (ids.isNotEmpty()) app.library.removeFromShelf(ids)
            }
            epubFile.delete()
            pdfFile.delete()
        }
    }

    private fun copyAsset(name: String, destination: File) {
        instrumentation.context.assets.open(name).use { input ->
            destination.outputStream().use { output -> input.copyTo(output) }
        }
    }

    private fun filterShelf(query: String) {
        control(By.desc("Search library")).click()
        control(By.clazz("android.widget.EditText")).text = query
        device.pressBack() // Dismiss the keyboard, keeping the query.
        device.waitForIdle(2_000)
    }

    private fun control(selector: BySelector) =
        requireNotNull(device.wait(Until.findObject(selector), 15_000)) { "Missing $selector" }

    private fun scrollToControl(selector: BySelector): androidx.test.uiautomator.UiObject2 {
        device.findObject(selector)?.let { return it }
        val scroller = device.findObject(By.scrollable(true))
        if (scroller != null) {
            val bounds = scroller.visibleBounds
            val cx = bounds.centerX()
            val lowY = bounds.top + (bounds.height() * 0.78f).toInt()
            val highY = bounds.top + (bounds.height() * 0.25f).toInt()
            repeat(6) {
                device.drag(cx, lowY, cx, highY, 20)
                device.waitForIdle(1_500)
                device.findObject(selector)?.let { return it }
            }
            repeat(6) {
                device.drag(cx, highY, cx, lowY, 20)
                device.waitForIdle(1_500)
                device.findObject(selector)?.let { return it }
            }
        }
        return control(selector)
    }
}
