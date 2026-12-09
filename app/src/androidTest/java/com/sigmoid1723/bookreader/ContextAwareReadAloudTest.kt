package com.sigmoid1723.bookreader

import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.view.ViewGroup
import androidx.core.view.descendants
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.github.barteksc.pdfviewer.PDFView
import java.io.File
import java.util.regex.Pattern
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator

@OptIn(ExperimentalReadiumApi::class)
@RunWith(AndroidJUnit4::class)
class ContextAwareReadAloudTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as BookreaderApp
    private val device = UiDevice.getInstance(instrumentation)
    private val prefs = ReadAloudService.settings(app)

    @Test
    fun speechResumeLogicCoversPdfAndEpubFormattingAndReachability() {
        assertNull(SpeechResume.parseSavedLocator(null))
        assertNull(SpeechResume.parseSavedLocator(""))
        assertNull(SpeechResume.parseSavedLocator("{not-json"))

        val pdfLocator = PdfSpeech.locator(3).copyWithLocations(
            otherLocations = mapOf(SpeechResume.SLEEP_WORD_OFFSET to 14),
        )
        val parsedPdf = requireNotNull(SpeechResume.parseSavedLocator(pdfLocator.toJSON().toString()))
        assertEquals(3, SpeechResume.pdfPage(parsedPdf))
        assertEquals(14, SpeechResume.savedWordOffset(parsedPdf))
        assertTrue(SpeechResume.isPdfBookmarkReachable(parsedPdf, 5))
        assertFalse(SpeechResume.isPdfBookmarkReachable(parsedPdf, 2))
        assertTrue(SpeechResume.isPdfBookmarkOnPage(parsedPdf, 3, 5))
        assertFalse(SpeechResume.isPdfBookmarkOnPage(parsedPdf, 1, 5))
        assertEquals("Page 3", SpeechResume.locationLabel(null, parsedPdf, null, fixedLayout = false, pdfPages = 5))

        val target = SavedListeningTarget(parsedPdf, "Page 3")
        assertEquals("Resume · Page 3", target.buttonLabel)
        assertEquals("Resume read aloud from Page 3", target.contentDescription)

        val fallbackTarget = SavedListeningTarget(parsedPdf, "")
        assertEquals("Resume", fallbackTarget.buttonLabel)
        assertEquals("Resume read aloud", fallbackTarget.contentDescription)

        val file = File.createTempFile("speech-resume-", ".epub", app.cacheDir)
        try {
            copyAsset("harbour.epub", file)
            val book = runBlocking { app.library.import(Uri.fromFile(file)) }
            try {
                val publication = runBlocking { app.library.open(book) }
                try {
                    val startLoc = requireNotNull(publication.locatorFromLink(publication.readingOrder[0]))
                    val quayLoc = requireNotNull(publication.locatorFromLink(publication.readingOrder[1]))
                        .copy(locations = Locator.Locations(progression = 0.42, totalProgression = 0.65))
                    assertFalse(SpeechResume.isSameResource(quayLoc, startLoc))
                    assertTrue(SpeechResume.isSameResource(quayLoc, publication.locatorFromLink(publication.readingOrder[1])))

                    assertEquals(
                        "The quay",
                        SpeechResume.locationLabel(publication, quayLoc, startLoc, fixedLayout = false, pdfPages = 0),
                    )
                    assertEquals(
                        "The quay (65%)",
                        SpeechResume.locationLabel(publication, quayLoc, quayLoc, fixedLayout = false, pdfPages = 0),
                    )
                    assertEquals(
                        "The quay",
                        SpeechResume.locationLabel(publication, quayLoc, quayLoc, fixedLayout = true, pdfPages = 0),
                    )
                } finally {
                    publication.close()
                }
            } finally {
                runBlocking { app.library.removeFromShelf(setOf(book.id)) }
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun epubSwitchStartsAtCurrentChapterWhileResumeJumpsToSavedChapterInBothModes() =
        withBook("epub", { writeMultiScreenTwoChapterEpub(it) }) { book ->
            val original = Appearance.load(app)
            val oldSpeed = prefs.getFloat("speed", 1f)
            try {
                prefs.edit().putFloat("speed", 0.75f).apply()
                for (mode in ReadingMode.entries) {
                    original.copy(textMode = mode).save(app)
                    prefs.edit().remove(book.id).remove(ReadAloudPrefs.pausedAtKey(book.id)).apply()
                    setEpubChapter(book, 1) // Start visually on "The quay" (quay.xhtml)

                    open(book).use {
                        revealReaderControls(device)
                        assertFalse(
                            "No Resume chip should appear before any listening bookmark exists ($mode)",
                            device.hasObject(By.descStartsWith("Resume read aloud")),
                        )
                        control(By.desc("Read aloud")).click()
                        awaitSpeech("Narration did not start on The quay ($mode)") {
                            it.bookId == book.id && it.status == SpeechStatus.PLAYING &&
                                it.passage?.href?.toString() == "quay.xhtml"
                        }
                        // Stop while still on quay.xhtml
                        revealReaderControls(device)
                        control(By.desc("Read aloud")).click()
                        awaitSpeech("Narration did not stop ($mode)") { it.status == SpeechStatus.IDLE }

                        val savedQuay = requireNotNull(SpeechResume.parseSavedLocator(prefs.getString(book.id, null)))
                        assertEquals("quay.xhtml", savedQuay.href.toString())

                        // Same page as saved bookmark -> Resume chip is hidden, switch resumes exact sentence.
                        assertFalse(
                            "Resume chip should stay hidden on same visible screen ($mode)",
                            device.hasObject(By.descStartsWith("Resume read aloud")),
                        )
                        val switchOff = control(By.desc("Read aloud"))
                        assertFalse("Read aloud switch remained checked after stopping ($mode)", switchOff.isChecked)
                        switchOff.click()
                        awaitSpeech("Switch did not resume same-page saved sentence ($mode)") {
                            it.bookId == book.id && it.status == SpeechStatus.PLAYING &&
                                it.passage?.href == savedQuay.href &&
                                it.passage.text.highlight == savedQuay.text.highlight
                        }
                        revealReaderControls(device)
                        control(By.desc("Read aloud")).click()
                        awaitSpeech("Narration did not stop before chapter jump ($mode)") { it.status == SpeechStatus.IDLE }

                        val savedBeforeJump = requireNotNull(SpeechResume.parseSavedLocator(prefs.getString(book.id, null)))

                        // Move to "Departure" (start.xhtml) -> Resume chip for "The quay" appears.
                        tap("Chapters")
                        tap("Departure")
                        awaitSavedHref(book, "start.xhtml")
                        val resumeChip = control(By.desc("Resume read aloud from The quay"))
                        resumeChip.click()
                        awaitSpeech("Resume chip did not jump back to saved sentence in The quay ($mode)") {
                            it.bookId == book.id && it.status == SpeechStatus.PLAYING &&
                                it.passage?.href == savedBeforeJump.href &&
                                it.passage.text.highlight == savedBeforeJump.text.highlight
                        }

                        // Stop again, move back to "Departure", and toggle Read aloud switch ON -> starts at Departure.
                        revealReaderControls(device)
                        control(By.desc("Read aloud")).click()
                        awaitSpeech("Narration did not stop before testing switch start ($mode)") {
                            it.status == SpeechStatus.IDLE
                        }
                        tap("Chapters")
                        tap("Departure")
                        awaitSavedHref(book, "start.xhtml")
                        control(By.desc("Resume read aloud from The quay"))

                        control(By.desc("Read aloud").checked(false)).click()
                        awaitSpeech("Read aloud switch did not start from current chapter Departure ($mode)") {
                            it.bookId == book.id && it.status == SpeechStatus.PLAYING &&
                                it.passage?.href?.toString() == "start.xhtml" &&
                                it.passage.text.highlight?.contains("Departure paragraph") == true
                        }
                        await("Saved listening bookmark did not update to start.xhtml ($mode)") {
                            SpeechResume.parseSavedLocator(prefs.getString(book.id, null))?.href?.toString() == "start.xhtml"
                        }
                        revealReaderControls(device)
                        control(By.desc("Read aloud")).click()
                        awaitSpeech("Could not stop after chapter start ($mode)") { it.status == SpeechStatus.IDLE }
                    }
                }
            } finally {
                app.stopService(Intent(app, ReadAloudService::class.java))
                prefs.edit().putFloat("speed", oldSpeed).apply()
                original.save(app)
            }
        }

    @Test
    fun sameChapterScrolledAheadShowsResumeAndSwitchStartsOnVisibleScreen() {
        val paragraphs = (1..48).map { i ->
            when {
                i <= 15 -> "Paragraph $i opens at the stone pier beside the quiet morning water."
                i == 38 -> "Paragraph thirty eight marks the DISTANT EMERALD BEACON far down the chapter."
                else -> "Paragraph $i continues along the coastal lanterns near the outer breakwater."
            }
        }
        withBook("txt", { it.writeText(paragraphs.joinToString("\n\n")) }) { book ->
            val original = Appearance.load(app)
            val oldSpeed = prefs.getFloat("speed", 1f)
            try {
                prefs.edit().putFloat("speed", 0.5f).apply()
                for (mode in ReadingMode.entries) {
                    original.copy(textMode = mode).save(app)
                    prefs.edit().remove(book.id).remove(ReadAloudPrefs.pausedAtKey(book.id)).apply()
                    setEpubChapter(book, 0)

                    open(book).use {
                        revealReaderControls(device)
                        control(By.desc("Read aloud")).click()
                        awaitSpeech("Narration did not start at paragraph 1 ($mode)") {
                            it.bookId == book.id && it.status == SpeechStatus.PLAYING &&
                                it.passage?.text?.highlight?.contains("stone pier") == true
                        }
                        revealReaderControls(device)
                        control(By.desc("Read aloud")).click()
                        awaitSpeech("Narration did not stop ($mode)") { it.status == SpeechStatus.IDLE }

                        // Jump far ahead within the same single-chapter section using Find in book.
                        control(By.desc("Find in book")).click()
                        control(By.clazz("android.widget.EditText")).text = "distant emerald beacon"
                        control(By.text(Pattern.compile(".*DISTANT EMERALD BEACON.*", Pattern.DOTALL))).click()
                        await("Did not scroll to distant emerald beacon ($mode)") {
                            val loc = runBlocking { app.library.books.find(book.id)?.locator } ?: return@await false
                            (JSONObject(loc).optJSONObject("locations")?.optDouble("progression") ?: 0.0) > 0.5
                        }
                        control(By.desc("Close search")).click()

                        // Same chapter, off-screen saved spot -> Resume chip appears with percentage hint.
                        control(By.desc(Pattern.compile("^Resume read aloud from Section 1 \\(\\d+%\\)$")))

                        // Toggling Read aloud ON starts from the visible later passage, not paragraph 1.
                        control(By.desc("Read aloud").checked(false)).click()
                        awaitSpeech("Switch restarted from paragraph 1 instead of visible screen ($mode)") {
                            it.bookId == book.id && it.status == SpeechStatus.PLAYING &&
                                it.passage?.text?.highlight?.contains("stone pier") == false
                        }
                        val startedHighlight = ReadAloudService.state.value.passage?.text?.highlight.orEmpty()
                        assertTrue(
                            "Expected playback to start near the visible later paragraphs, got: $startedHighlight",
                            startedHighlight.contains("coastal lanterns") ||
                                startedHighlight.contains("outer breakwater") ||
                                startedHighlight.contains("DISTANT EMERALD BEACON"),
                        )
                        revealReaderControls(device)
                        control(By.desc("Read aloud")).click()
                        awaitSpeech("Could not stop narration ($mode)") { it.status == SpeechStatus.IDLE }
                    }
                }
            } finally {
                app.stopService(Intent(app, ReadAloudService::class.java))
                prefs.edit().putFloat("speed", oldSpeed).apply()
                original.save(app)
            }
        }
    }

    @Test
    fun pdfSwitchStartsAtCurrentPageWhileResumeJumpsToSavedPage() =
        withBook("pdf", { copyAsset("river-survey.pdf", it) }) { pdf ->
            val original = Appearance.load(app)
            val oldSpeed = prefs.getFloat("speed", 1f)
            try {
                original.copy(pdfMode = ReadingMode.PAGED).save(app)
                prefs.edit()
                    .putFloat("speed", 0.5f)
                    .putString(pdf.id, PdfSpeech.locator(3).toJSON().toString())
                    .remove(ReadAloudPrefs.pausedAtKey(pdf.id))
                    .apply()
                runBlocking { app.library.books.savePosition(pdf.id, "1", 1.0 / 3) }

                open(pdf).use { scene ->
                    revealReaderControls(device)
                    control(By.text("1 / 3"))
                    control(By.desc("Resume read aloud from Page 3"))

                    // Toggling Read aloud ON starts on current visual page 1 and updates bookmark to page 1.
                    control(By.desc("Read aloud").checked(false)).click()
                    awaitSpeech("PDF switch did not start at current visual page 1") {
                        it.bookId == pdf.id && it.status == SpeechStatus.PLAYING &&
                            it.passage?.href?.toString() == "page-1.html"
                    }
                    await("Saved PDF listening bookmark did not update to page-1.html") {
                        SpeechResume.parseSavedLocator(prefs.getString(pdf.id, null))?.href?.toString() == "page-1.html"
                    }
                    revealReaderControls(device)
                    control(By.desc("Read aloud")).click()
                    awaitSpeech("PDF narration did not stop") { it.status == SpeechStatus.IDLE }

                    // Still on page 1 -> Resume chip should be hidden.
                    assertFalse(device.hasObject(By.descStartsWith("Resume read aloud")))

                    // Move to page 3 -> Resume · Page 1 appears and resumes page 1 when tapped.
                    control(By.text("1 / 3")).click()
                    control(By.clazz("android.widget.EditText")).text = "3"
                    control(By.text("Go")).click()
                    control(By.text("3 / 3"))
                    control(By.desc("Resume read aloud from Page 1")).click()
                    awaitSpeech("Resume · Page 1 did not jump back and start page 1") {
                        it.bookId == pdf.id && it.status == SpeechStatus.PLAYING &&
                            it.passage?.href?.toString() == "page-1.html"
                    }
                    await("PDF viewer did not return to page 1") {
                        var current = -1
                        scene.onActivity { activity ->
                            current = (activity.window.decorView as ViewGroup).descendants
                                .filterIsInstance<PDFView>().single().currentPage
                        }
                        current == 0
                    }
                    revealReaderControls(device)
                    control(By.desc("Read aloud")).click()
                    awaitSpeech("Could not stop PDF narration") { it.status == SpeechStatus.IDLE }
                }
            } finally {
                app.stopService(Intent(app, ReadAloudService::class.java))
                prefs.edit().putFloat("speed", oldSpeed).apply()
                original.save(app)
            }
        }

    @Test
    fun browsingWhilePlayingShowsBackToPlayingPillAndReturnsImmediately() =
        withBook("epub", { copyAsset("harbour.epub", it) }) { book ->
            val original = Appearance.load(app)
            val oldSpeed = prefs.getFloat("speed", 1f)
            val oldTimeout = ReaderActivity.speechBrowseIdleTimeoutMs
            try {
                original.copy(textMode = ReadingMode.PAGED).save(app)
                prefs.edit().putFloat("speed", 0.5f).remove(book.id).remove(ReadAloudPrefs.pausedAtKey(book.id)).apply()
                setEpubChapter(book, 1) // quay.xhtml
                ReaderActivity.speechBrowseIdleTimeoutMs = 15_000L

                open(book).use {
                    revealReaderControls(device)
                    control(By.desc("Read aloud")).click()
                    awaitSpeech("Narration did not start on The quay") {
                        it.bookId == book.id && it.status == SpeechStatus.PLAYING &&
                            it.passage?.href?.toString() == "quay.xhtml"
                    }

                    // Exit full screen and jump to Departure while TTS keeps playing on quay.xhtml.
                    device.pressBack()
                    tap("Chapters")
                    tap("Departure")
                    awaitSavedHref(book, "start.xhtml")

                    assertEquals(SpeechStatus.PLAYING, ReadAloudService.state.value.status)
                    assertEquals("quay.xhtml", ReadAloudService.state.value.passage?.href?.toString())

                    val backPill = control(By.desc("Back to playing"))
                    backPill.click()

                    // Must return immediately (well before the 15s idle timeout) and dismiss the pill.
                    awaitSavedHref(book, "quay.xhtml")
                    await("Back to playing pill stayed visible after returning") {
                        !device.hasObject(By.desc("Back to playing"))
                    }
                    assertEquals(SpeechStatus.PLAYING, ReadAloudService.state.value.status)
                }
            } finally {
                app.stopService(Intent(app, ReadAloudService::class.java))
                ReaderActivity.speechBrowseIdleTimeoutMs = oldTimeout
                prefs.edit().putFloat("speed", oldSpeed).apply()
                original.save(app)
            }
        }

    private fun writeMultiScreenTwoChapterEpub(destination: File) {
        val departureBody = (1..24).joinToString("") { i ->
            "<p>Departure paragraph $i follows the early morning ferry out past the outer breakwater.</p>"
        }
        ZipInputStream(instrumentation.context.assets.open("harbour.epub")).use { original ->
            ZipOutputStream(destination.outputStream()).use { output ->
                while (true) {
                    val entry = original.nextEntry ?: break
                    val bytes = original.readBytes()
                    output.putNextEntry(ZipEntry(entry.name))
                    if (entry.name == "start.xhtml") {
                        output.write(
                            "<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>Departure</title></head><body>$departureBody</body></html>"
                                .toByteArray(),
                        )
                    } else {
                        output.write(bytes)
                    }
                    output.closeEntry()
                }
            }
        }
    }

    private fun copyAsset(name: String, destination: File) {
        instrumentation.context.assets.open(name).use { source ->
            destination.outputStream().use { source.copyTo(it) }
        }
    }

    private fun setEpubChapter(book: Book, index: Int) = runBlocking {
        val publication = app.library.open(book)
        try {
            val target = requireNotNull(publication.locatorFromLink(publication.readingOrder[index]))
            app.library.books.savePosition(book.id, target.toJSON().toString(), null)
        } finally {
            publication.close()
        }
    }

    private fun withBook(extension: String, prepare: (File) -> Unit, test: (Book) -> Unit) {
        val appearance = Appearance.load(app)
        val file = File.createTempFile("context-tts-", ".$extension", app.cacheDir)
        val book = try {
            prepare(file)
            runBlocking { app.library.import(Uri.fromFile(file)) }
        } finally {
            file.delete()
        }
        try {
            test(book)
        } finally {
            prefs.edit().remove(book.id).remove(ReadAloudPrefs.pausedAtKey(book.id)).apply()
            appearance.save(app)
            runBlocking { app.library.removeFromShelf(setOf(book.id)) }
        }
    }

    private fun open(book: Book): ActivityScenario<ReaderActivity> =
        ActivityScenario.launch(Intent(app, ReaderActivity::class.java).putExtra(ReaderActivity.BOOK_ID, book.id))

    private fun control(selector: BySelector) =
        requireNotNull(device.wait(Until.findObject(selector), 15_000)) { "Missing $selector" }

    private fun tap(text: String) = control(By.text(text)).click()

    private fun awaitSavedHref(book: Book, expectedHref: String) {
        await("Saved locator did not reach $expectedHref") {
            val locator = runBlocking { app.library.books.find(book.id)?.locator } ?: return@await false
            JSONObject(locator).optString("href") == expectedHref
        }
    }

    private fun awaitSpeech(description: String, condition: (SpeechState) -> Boolean) {
        await({ "$description. State: ${ReadAloudService.state.value}" }) {
            val state = ReadAloudService.state.value
            check(state.status != SpeechStatus.ERROR) { state.message.orEmpty() }
            condition(state)
        }
    }

    private fun await(message: String, condition: () -> Boolean) = await({ message }, condition)

    private fun await(message: () -> String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 20_000
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return
            SystemClock.sleep(80)
        }
        throw AssertionError(message())
    }
}
