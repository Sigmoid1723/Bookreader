package com.sigmoid1723.bookreader

import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.io.File
import java.util.concurrent.TimeUnit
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

    private fun open(book: Book) = ActivityScenario.launch<ReaderActivity>(
        Intent(app, ReaderActivity::class.java).putExtra(ReaderActivity.BOOK_ID, book.id))

    private fun tap(label: String) =
        requireNotNull(device.wait(Until.findObject(By.text(label)), 15_000)) { "Missing $label" }.click()

    private fun await(description: String, check: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + 25_000
        while (SystemClock.elapsedRealtime() < end) {
            if (check()) return
            SystemClock.sleep(100)
        }
        fail("$description. Playback: ${ReadAloudService.state.value}")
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
            }
        } finally {
            publication.close()
        }
    }

    @Test fun readFromPdfPageContinuesInBackgroundAndResumesSeparately() {
        val book = fixture("river-survey.pdf")
        prefs.edit().remove(book.id).apply()
        runBlocking { app.library.books.savePosition(book.id, "2", 2.0 / 3) }
        fun saved() = prefs.getString(book.id, null)
        fun onThirdPage() = saved()?.let { JSONObject(it).optString("href") == "page-3.html" } == true
        try {
            open(book).use {
                revealReaderControls(device)
                tap("Read aloud")
                tap("Read from this page")
                await("Did not skip the illustration and start the following page") {
                    onThirdPage() && ReadAloudService.state.value.status == SpeechStatus.PLAYING
                }
            }
            val first = saved()
            await("Listening position did not advance after the reader closed") { onThirdPage() && saved() != first }
            ReadAloudService.send(app, book.id, SpeechCommand.STOP)
            await("Playback did not stop") { ReadAloudService.state.value.status == SpeechStatus.IDLE }
            assertEquals("2", runBlocking { app.library.books.find(book.id)?.locator })
            runBlocking { app.library.books.savePosition(book.id, "1", 1.0 / 3) }
            open(book).use {
                revealReaderControls(device)
                tap("Read aloud")
                tap("Resume listening")
                val previous = saved()
                await("Did not resume the saved listening page") {
                    ReadAloudService.state.value.status == SpeechStatus.PLAYING && onThirdPage() && saved() != previous
                }
                tap("Stop listening")
                await("Could not stop PDF narration") { ReadAloudService.state.value.status == SpeechStatus.IDLE }
            }
        } finally {
            app.stopService(Intent(app, ReadAloudService::class.java))
        }
    }

    @Test fun imageOnlyPdfExplainsWhySpeechIsUnavailable() {
        val book = fixture("scan.pdf")
        open(book).use {
            revealReaderControls(device)
            tap("Read aloud")
            tap("Read from this page")
            assertTrue(device.wait(Until.hasObject(By.textContains("Scanned pages need a text layer")), 20_000))
            assertEquals(SpeechStatus.ERROR, ReadAloudService.state.value.status)
            tap("Close")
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
            open(harbour).use {
                revealReaderControls(device)
                tap("Read aloud")
                tap("Read from this page")
                await("Harbour did not start") { playing(harbour) && prefs.contains(harbour.id) }
            }
            val token = SessionToken(app, ComponentName(app, ReadAloudService::class.java))
            val media = MediaController.Builder(app, token).buildAsync().get(15, TimeUnit.SECONDS)
            controller = media
            instrumentation.runOnMainSync { media.pause() }
            await("Harbour did not pause") { ReadAloudService.state.value.status == SpeechStatus.PAUSED }
            val harbourBookmark = prefs.getString(harbour.id, null)
            open(river).use {
                revealReaderControls(device)
                tap("Read aloud")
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
            open(harbour).use {
                revealReaderControls(device)
                tap("Read aloud")
                tap("Resume listening")
                await("Resume listening did not switch back to the EPUB") { playing(harbour) }
                assertEquals("page-3.html", JSONObject(prefs.getString(river.id, null)!!).getString("href"))
                tap("Stop listening")
                await("Playback did not stop") { ReadAloudService.state.value.status == SpeechStatus.IDLE }
            }
        } finally {
            instrumentation.runOnMainSync { controller?.release() }
            app.stopService(Intent(app, ReadAloudService::class.java))
        }
    }
}
