package com.sigmoid1723.bookreader

import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.io.File
import java.util.UUID
import java.util.regex.Pattern
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator

@RunWith(AndroidJUnit4::class)
class SleepTimerTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as BookreaderApp
    private val device = UiDevice.getInstance(instrumentation)
    private val prefs = ReadAloudService.settings(app)
    private val timerButton = By.desc("Sleep timer")
    // The existing emulator's eSpeak engine reports utterance progress without word ranges.
    private val requireWordRanges =
        Settings.Secure.getString(app.contentResolver, "tts_default_synth") != "com.reecedunn.espeak"

    @Test fun timedPauseWithScreenOffSavesTheWordAndResumesThere() = withTextBook { book, scene ->
        val selectedDurations = mutableListOf<Long>()
        useShortCountdowns {
            selectedDurations += it.minutes * 60_000L
            8_000L
        }
        start(book)
        awaitState {
            it.passage?.text?.highlight?.startsWith("Number") == true && (!requireWordRanges || it.wordOffset > 0)
        }
        openTimer()
        for (label in listOf("15 minutes", "30 minutes", "60 minutes")) {
            assertTrue("Missing $label", device.wait(Until.hasObject(By.text(label)), 10_000))
        }
        assertFalse(device.hasObject(By.text("End of chapter")))
        click(By.text("15 minutes"))
        awaitState { it.sleepTimer == SleepTimer.FIFTEEN }

        val power = app.getSystemService(PowerManager::class.java)
        try {
            device.sleep()
            assertFalse(power.isInteractive)
            assertEquals(SleepTimer.FIFTEEN, ReadAloudService.state.value.sleepTimer)
            val paused = awaitState { it.status == SpeechStatus.PAUSED && it.sleepTimer == SleepTimer.OFF }
            assertFalse(power.isInteractive)
            if (requireWordRanges) assertTrue("Expected a word inside the long utterance", paused.wordOffset > 0)
            val saved = Locator.fromJSON(JSONObject(requireNotNull(prefs.getString(book.id, null))))
            assertEquals(paused.passage?.text, saved?.text)
            assertEquals(paused.wordOffset, (saved?.locations?.get("speechSleepWordOffset") as? Number)?.toInt() ?: 0)
            Thread.sleep(1_000)
            assertEquals(paused, ReadAloudService.state.value)
        } finally {
            device.wakeUp()
        }
        val paused = ReadAloudService.state.value
        scene.onActivity { ReadAloudService.send(it, book.id, SpeechCommand.PLAY) }
        assertResumedFrom(paused)

        scene.onActivity { ReadAloudService.send(it, book.id, SpeechCommand.STOP) }
        awaitState { it.status == SpeechStatus.IDLE }
        scene.onActivity { ReadAloudService.send(it, book.id, SpeechCommand.START) }
        assertResumedFrom(paused)
        assertEquals(listOf(900_000L), selectedDurations)
    }

    @Test fun changingAndCancellingTimersKeepsNarrationPlaying() = withTextBook { book, _ ->
        val selectedDurations = mutableListOf<Long>()
        useShortCountdowns {
            selectedDurations += it.minutes * 60_000L
            if (it == SleepTimer.THIRTY) 15_000L else 35_000L
        }
        start(book)
        openTimer()
        click(By.text("30 minutes"))
        awaitState { it.sleepTimer == SleepTimer.THIRTY }
        openTimer()
        click(By.text("60 minutes"))
        awaitState { it.sleepTimer == SleepTimer.SIXTY }
        Thread.sleep(15_000)
        assertEquals(SleepTimer.SIXTY, ReadAloudService.state.value.sleepTimer)
        assertEquals(SpeechStatus.PLAYING, ReadAloudService.state.value.status)
        openTimer()
        click(By.text("Off"))
        awaitState { it.sleepTimer == SleepTimer.OFF }
        Thread.sleep(20_000)
        assertEquals(SpeechStatus.PLAYING, ReadAloudService.state.value.status)
        assertEquals(listOf(1_800_000L, 3_600_000L), selectedDurations)
    }

    @Test fun countdownDisplaysLiveInFloatingPillToolbarAndDialog() = withTextBook { book, _ ->
        useShortCountdowns { 25_000L }
        start(book)
        openTimer()
        click(By.text("15 minutes"))
        val active = awaitState { it.sleepTimer == SleepTimer.FIFTEEN && it.sleepTimerDeadlineMs != null }
        assertNotNull(active.sleepTimerDeadlineMs)

        val countdownPattern = Pattern.compile("\\d{2}:\\d{2}")
        val firstCountdown = requireNotNull(device.wait(Until.findObject(By.text(countdownPattern)), 5_000)) {
            "Missing sleep timer countdown in floating playback pill"
        }.text
        Thread.sleep(2_200)
        val secondCountdown = requireNotNull(device.wait(Until.findObject(By.text(countdownPattern)), 5_000)) {
            "Missing updated sleep timer countdown in floating playback pill"
        }.text
        assertTrue("Expected countdown to decrease: $firstCountdown -> $secondCountdown", secondCountdown < firstCountdown)

        val bannerPattern = Pattern.compile("Sleep timer · \\d{2}:\\d{2}")
        click(By.desc("Playback controls"))
        assertTrue("Missing countdown in playback menu", device.wait(Until.hasObject(By.text(bannerPattern)), 5_000))
        click(timerButton)
        assertTrue("Missing countdown in sleep timer dialog", device.wait(Until.hasObject(By.text(countdownPattern)), 5_000))
        click(By.text("Done"))

        device.pressBack()
        assertTrue("Missing countdown in reader toolbar", device.wait(Until.hasObject(By.text(bannerPattern)), 5_000))
        click(timerButton)
        click(By.text("Off"))
        awaitState { it.sleepTimer == SleepTimer.OFF && it.sleepTimerDeadlineMs == null }
        assertTrue(device.wait(Until.gone(By.text(bannerPattern)), 5_000))
    }

    @Test fun chapterTimerPausesBeforeSpeakingTheNextChapter() = withBook("epub", { file ->
        ZipInputStream(instrumentation.context.assets.open("harbour.epub")).use { original ->
            ZipOutputStream(file.outputStream()).use { output ->
                while (true) {
                    val entry = original.nextEntry ?: break
                    val bytes = original.readBytes()
                    output.putNextEntry(ZipEntry(entry.name))
                    if (entry.name == "start.xhtml") {
                        val text = "<html xmlns=\"http://www.w3.org/1999/xhtml\"><body><p>" +
                            "The sea was calm in the early morning, and the tide covered the smaller rocks. ".repeat(4) +
                            "We set sail along the coast.</p></body></html>"
                        output.write(text.toByteArray())
                    } else output.write(bytes)
                    output.closeEntry()
                }
            }
        }
    }) { book, _ ->
        start(book)
        awaitState { it.chapterTimerAvailable && it.passage?.href.toString().endsWith("start.xhtml") }
        openTimer()
        click(By.text("End of chapter"))
        awaitState { it.sleepTimer == SleepTimer.CHAPTER }
        val paused = awaitState(40_000) { it.status == SpeechStatus.PAUSED }
        assertEquals(SleepTimer.OFF, paused.sleepTimer)
        assertTrue(paused.passage?.href.toString().endsWith("quay.xhtml"))
        assertEquals(0, paused.wordOffset)
        Thread.sleep(800)
        assertEquals(paused, ReadAloudService.state.value)
        openTimer()
        assertFalse(device.hasObject(By.text("End of chapter")))
        click(By.text("Done"))
        click(By.desc("Playback controls"))
        click(By.desc("Resume"))
        assertResumedFrom(paused)
    }

    private fun assertResumedFrom(paused: SpeechState) {
        awaitState {
            if (it.status != SpeechStatus.PLAYING || it.passage == null) return@awaitState false
            assertEquals(paused.passage?.href, it.passage.href)
            assertEquals(paused.passage?.text?.highlight, it.passage.text.highlight)
            assertTrue("Narration restarted before the saved word", it.wordOffset >= paused.wordOffset)
            !requireWordRanges || it.wordOffset > paused.wordOffset
        }
    }

    private var durationOverride: ((SleepTimer) -> Long)? = null

    private fun useShortCountdowns(duration: (SleepTimer) -> Long) {
        durationOverride = ReadAloudService.sleepTimerDurationMillis
        assertEquals(900_000L, ReadAloudService.sleepTimerDurationMillis(SleepTimer.FIFTEEN))
        assertEquals(1_800_000L, ReadAloudService.sleepTimerDurationMillis(SleepTimer.THIRTY))
        assertEquals(3_600_000L, ReadAloudService.sleepTimerDurationMillis(SleepTimer.SIXTY))
        instrumentation.runOnMainSync { ReadAloudService.sleepTimerDurationMillis = duration }
    }

    private fun withTextBook(test: (Book, ActivityScenario<ReaderActivity>) -> Unit) =
        withBook("txt", { file ->
            file.writeText("Sleep timer test ${UUID.randomUUID()}.\n\n" + (1..24).joinToString("\n\n") { number ->
                "Number $number begins a long passage, " +
                    "the morning ferry crosses the bay and the lighthouse guides the ships into the harbor, ".repeat(22) +
                    "and now the next passage begins."
            })
        }, test)

    private fun withBook(
        extension: String,
        write: (File) -> Unit,
        test: (Book, ActivityScenario<ReaderActivity>) -> Unit,
    ) {
        val file = File.createTempFile("sleep-timer-", ".$extension", app.cacheDir)
        write(file)
        val book = try {
            runBlocking { app.library.import(Uri.fromFile(file)) }
        } finally {
            file.delete()
        }
        val speed = prefs.takeIf { it.contains("speed") }?.getFloat("speed", 1f)
        prefs.edit().putFloat("speed", 1f).apply()
        try {
            ActivityScenario.launch<ReaderActivity>(Intent(app, ReaderActivity::class.java)
                .putExtra(ReaderActivity.BOOK_ID, book.id)).use { scene ->
                try {
                    test(book, scene)
                } finally {
                    scene.onActivity { ReadAloudService.send(it, book.id, SpeechCommand.STOP) }
                }
            }
        } finally {
            instrumentation.runOnMainSync {
                durationOverride?.let { ReadAloudService.sleepTimerDurationMillis = it }
            }
            prefs.edit().apply {
                if (speed == null) remove("speed") else putFloat("speed", speed)
                remove(book.id)
            }.apply()
            runBlocking { app.library.removeFromShelf(setOf(book.id)) }
        }
    }

    private fun start(book: Book) {
        revealReaderControls(device)
        click(By.desc("Read aloud"))
        awaitState { it.bookId == book.id && it.status == SpeechStatus.PLAYING && it.passage != null }
    }

    private fun openTimer() {
        click(By.desc("Playback controls"))
        click(timerButton)
    }

    private fun click(selector: BySelector) {
        requireNotNull(device.wait(Until.findObject(selector), 10_000)) { "Missing $selector" }.click()
    }

    private fun awaitState(timeout: Long = 20_000, condition: (SpeechState) -> Boolean): SpeechState {
        val end = SystemClock.elapsedRealtime() + timeout
        do {
            val state = ReadAloudService.state.value
            check(state.status != SpeechStatus.ERROR) { state.message.orEmpty() }
            if (condition(state)) return state
            Thread.sleep(50)
        } while (SystemClock.elapsedRealtime() < end)
        val state = ReadAloudService.state.value
        error("Timed out waiting for playback. ${state.status}, ${state.passage?.href}, " +
            "word ${state.wordOffset}, timer ${state.sleepTimer}")
    }
}
