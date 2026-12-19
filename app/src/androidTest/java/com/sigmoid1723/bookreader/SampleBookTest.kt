package com.sigmoid1723.bookreader

import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.shared.ExperimentalReadiumApi

@RunWith(AndroidJUnit4::class)
class SampleBookTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as BookreaderApp
    private val library = app.library
    private val device = UiDevice.getInstance(instrumentation)

    @Test fun opensTheSampleAndReadsItAloudWithoutAddingItToTheShelf() {
        val shelf = runBlocking { library.books.observeBooks().first() }
        if (InstrumentationRegistry.getArguments().getString("requireEmptySampleShelf") == "true") {
            assertTrue("Run this check first on the fresh emulator", shelf.isEmpty())
        }
        val prefs = ReadAloudService.settings(app)
        val savedSpeech = prefs.getString(SAMPLE_BOOK_ID, null)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { main ->
                if (shelf.isEmpty()) {
                    sampleButton().click()
                    exerciseSample()
                    control(By.desc("Back to library")).click()
                    sampleButton()
                    control(By.text("Recently opened")).click()
                    control(By.text("Files you open from a file manager appear here."))
                    assertFalse(device.hasObject(By.text("The Lion and the Mouse")))
                } else {
                    control(By.text("Imported"))
                    assertFalse(device.hasObject(By.text("Try a sample book")))
                    main.onActivity { it.startActivity(readerIntent(SAMPLE_BOOK_ID)) }
                    exerciseSample()
                    control(By.desc("Back to library")).click()
                    control(By.text("Imported"))
                    assertFalse(device.hasObject(By.text("The Lion and the Mouse")))
                }
            }
            runBlocking {
                assertNotNull(library.books.find(SAMPLE_BOOK_ID)?.locator)
                assertEquals(shelf, library.books.observeBooks().first())
                assertNotNull(library.openSample().locator)
            }
        } finally {
            app.stopService(Intent(app, ReadAloudService::class.java))
            prefs.edit().putString(SAMPLE_BOOK_ID, savedSpeech).apply()
        }
    }

    @Test fun incompatibleVoiceOffersSettingsAndKeepsTheBookReadable() {
        if (InstrumentationRegistry.getArguments().getString("withoutSpeechEngine") == "true") {
            ActivityScenario.launch(MainActivity::class.java).use {
                sampleButton().click()
                checkVoiceSetup("English")
                control(By.desc("Back to library")).click()
            }
            return
        }
        val source = File.createTempFile("incompatible-voice-", ".epub", app.cacheDir)
        val book = try {
            val sample = runBlocking { library.openSample() }
            val fixtureId = "urn:bookreader:test:${System.nanoTime()}"
            ZipInputStream(library.file(sample).inputStream()).use { original ->
                ZipOutputStream(source.outputStream()).use { fixture ->
                    while (true) {
                        val entry = original.nextEntry ?: break
                        val bytes = original.readBytes()
                        fixture.putNextEntry(if (entry.name == "mimetype") ZipEntry(entry) else ZipEntry(entry.name))
                        fixture.write(if (entry.name.endsWith(".xhtml") || entry.name == "book.opf") {
                            bytes.toString(Charsets.UTF_8)
                                .replace("<dc:language>en</dc:language>", "<dc:language>tlh</dc:language>")
                                .replace("xml:lang=\"en\"", "xml:lang=\"tlh\"")
                                .replace("urn:bookreader:sample:lion-and-mouse", fixtureId)
                                .toByteArray()
                        } else bytes)
                        fixture.closeEntry()
                    }
                }
            }
            runBlocking { library.import(Uri.fromFile(source)) }
        } finally {
            source.delete()
        }
        try {
            ActivityScenario.launch<ReaderActivity>(readerIntent(book.id)).use {
                revealReaderControls(device)
                checkVoiceSetup(java.util.Locale.forLanguageTag("tlh").displayLanguage)
            }
        } finally {
            app.stopService(Intent(app, ReadAloudService::class.java))
            ReadAloudService.clearError()
            runBlocking { library.removeFromShelf(setOf(book.id)) }
            library.file(book).delete()
        }
    }

    private fun checkVoiceSetup(language: String) {
        control(By.desc("Read aloud")).click()
        control(By.textContains("Install voice data"))
        assertTrue(ReadAloudService.state.value.needsVoiceSetup)
        assertTrue(ReadAloudService.state.value.message.orEmpty().contains(language))
        control(By.text("Speech settings")).click()
        await("Android's speech settings or installer did not open") {
            device.currentPackageName in setOf("com.android.settings", "com.google.android.tts", "com.reecedunn.espeak")
        }
        device.pressBack()
        control(By.desc("Read aloud"))
        assertStoryText()
    }

    private fun exerciseSample() {
        val readAloud = control(By.desc("Read aloud"))
        assertFalse(readAloud.isChecked)
        assertFalse(device.hasObject(By.text("Read aloud")))
        assertStoryText()
        readAloud.click()
        await("No spoken sample passage") {
            val state = ReadAloudService.state.value
            state.bookId == SAMPLE_BOOK_ID && state.status == SpeechStatus.PLAYING && state.passage != null
        }
        revealReaderControls(device)
        control(By.desc("Read aloud")).click()
        await("Sample narration did not stop") { ReadAloudService.state.value.bookId == null }
    }

    @OptIn(ExperimentalReadiumApi::class)
    private fun assertStoryText() = await("The story and attribution did not render") {
        runBlocking(Dispatchers.Main) {
            val activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<ReaderActivity>().singleOrNull() ?: return@runBlocking false
            val reader = activity.supportFragmentManager.fragments.filterIsInstance<EpubNavigatorFragment>()
                .singleOrNull()
            val script = """(() => {
                const text = [document, ...document.querySelectorAll('section iframe')]
                    .map(node => (node.contentDocument || node).body?.textContent || '').join('\n');
                return text.includes('A lion slept in the shade') && text.includes('Library of Congress');
            })()"""
            val result = reader?.evaluateJavascript(script) ?: activity.window.decorView.descendants()
                .filterIsInstance<EpubScrollView>().firstOrNull()?.evaluateSpeechJavascript(script)
            result == "true"
        }
    }

    private fun View.descendants(): Sequence<View> = sequence {
        yield(this@descendants)
        if (this@descendants is ViewGroup) {
            for (index in 0 until childCount) yieldAll(getChildAt(index).descendants())
        }
    }

    private fun readerIntent(id: String) = Intent(app, ReaderActivity::class.java).putExtra(ReaderActivity.BOOK_ID, id)

    private fun sampleButton() = control(By.text("Try a sample book"))

    private fun control(selector: BySelector) = requireNotNull(device.wait(Until.findObject(selector), 15_000)) {
        "Missing control: $selector"
    }

    private fun await(message: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 20_000
        while (!condition()) {
            assertTrue("$message. Speech state: ${ReadAloudService.state.value}", SystemClock.elapsedRealtime() < deadline)
            SystemClock.sleep(100)
        }
    }
}
