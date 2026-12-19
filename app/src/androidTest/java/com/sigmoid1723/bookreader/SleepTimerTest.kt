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
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.regex.Pattern
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
        device.wait(Until.gone(By.text("Done")), 3_000)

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

    @Test fun faderStepsDownAndRestoresAfterPauseAndOnCancel() = runBlocking(Dispatchers.Main) {
        assertEquals(15_000L, SleepTimerVolumeFader.effectiveFadeDurationMs(900_000L, 15_000L))
        assertEquals(4_000L, SleepTimerVolumeFader.effectiveFadeDurationMs(8_000L, 15_000L))
        assertEquals(0L, SleepTimerVolumeFader.effectiveFadeDurationMs(0L, 15_000L))
        assertEquals(10, SleepTimerVolumeFader.targetVolumeFor(10, 0, 4_000L, 4_000L))
        assertEquals(5, SleepTimerVolumeFader.targetVolumeFor(10, 0, 2_000L, 4_000L))
        assertEquals(0, SleepTimerVolumeFader.targetVolumeFor(10, 0, 0L, 4_000L))

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        try {
            val volume = RecordingVolumeControl(initialVolume = 10, maxVolume = 15)
            val fader = SleepTimerVolumeFader(volume, scope)
            assertTrue(fader.applyFade(4_000L))
            assertTrue(fader.applyFade(2_000L))
            assertTrue(fader.applyFade(1_000L))
            assertTrue(fader.applyFade(0L))
            assertEquals(0, volume.getVolume())
            assertTrue(volume.history.zipWithNext().all { (a, b) -> b <= a })

            val restored = CompletableDeferred<Unit>()
            fader.restoreAfterPause(delayMs = 80L) { restored.complete(Unit) }
            assertEquals(0, volume.getVolume())
            withTimeout(2_000) { restored.await() }
            assertEquals(10, volume.getVolume())

            assertTrue(fader.applyFade(4_000L))
            assertTrue(fader.applyFade(1_000L))
            assertTrue(volume.getVolume() < 10)
            fader.restoreImmediately()
            assertEquals(10, volume.getVolume())
        } finally {
            scope.cancel()
        }
    }

    @Test fun faderRespectsMutedFixedAndManualVolumeOverride() = runBlocking(Dispatchers.Main) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        try {
            val fixed = RecordingVolumeControl(initialVolume = 8, maxVolume = 15, fixed = true)
            val fixedFader = SleepTimerVolumeFader(fixed, scope)
            assertFalse(fixedFader.applyFade(4_000L))
            assertTrue(fixed.history.isEmpty())

            val muted = RecordingVolumeControl(initialVolume = 0, maxVolume = 15)
            val mutedFader = SleepTimerVolumeFader(muted, scope)
            assertFalse(mutedFader.applyFade(4_000L))
            mutedFader.restoreImmediately()
            assertEquals(0, muted.getVolume())
            assertTrue(muted.history.isEmpty())

            val manual = RecordingVolumeControl(initialVolume = 10, maxVolume = 15)
            val manualFader = SleepTimerVolumeFader(manual, scope)
            assertTrue(manualFader.applyFade(4_000L))
            assertTrue(manualFader.applyFade(2_000L))
            assertTrue(manual.getVolume() < 10)
            manual.setExternalVolume(13)
            assertFalse(manualFader.applyFade(1_000L))
            manualFader.restoreImmediately()
            assertEquals(13, manual.getVolume())
        } finally {
            scope.cancel()
        }
    }

    @Test fun sleepTimerDialogPersistsFadeOutAndSmartResumeOptions() = withTextBook { book, _ ->
        val hadFade = prefs.contains(ReadAloudPrefs.SLEEP_FADE_OUT)
        val oldFade = prefs.getBoolean(ReadAloudPrefs.SLEEP_FADE_OUT, true)
        val hadSmart = prefs.contains(ReadAloudPrefs.SMART_RESUME)
        val oldSmart = prefs.getBoolean(ReadAloudPrefs.SMART_RESUME, false)
        prefs.edit().remove(ReadAloudPrefs.SLEEP_FADE_OUT).remove(ReadAloudPrefs.SMART_RESUME).apply()
        try {
            assertTrue(ReadAloudPrefs.isSleepFadeOutEnabled(app))
            assertFalse(ReadAloudPrefs.isSmartResumeEnabled(app))

            start(book)
            openTimer()
            assertTrue(device.wait(Until.hasObject(By.text("Fade out volume")), 5_000))
            assertTrue(device.wait(Until.hasObject(By.text("Smart resume")), 5_000))

            click(By.text("Fade out volume"))
            awaitCondition { !ReadAloudPrefs.isSleepFadeOutEnabled(app) }
            assertTrue("Dialog should stay open when toggling options", device.hasObject(By.text("Done")))

            click(By.text("Smart resume"))
            awaitCondition { ReadAloudPrefs.isSmartResumeEnabled(app) }
            assertTrue("Dialog should stay open when toggling options", device.hasObject(By.text("Done")))

            click(By.text("Done"))
            openTimer()
            assertFalse(ReadAloudPrefs.isSleepFadeOutEnabled(app))
            assertTrue(ReadAloudPrefs.isSmartResumeEnabled(app))
            click(By.text("Done"))
        } finally {
            prefs.edit().apply {
                if (hadFade) putBoolean(ReadAloudPrefs.SLEEP_FADE_OUT, oldFade) else remove(ReadAloudPrefs.SLEEP_FADE_OUT)
                if (hadSmart) putBoolean(ReadAloudPrefs.SMART_RESUME, oldSmart) else remove(ReadAloudPrefs.SMART_RESUME)
            }.apply()
        }
    }

    @Test fun timedSleepTimerFadesVolumeAndRestoresAfterPauseAndCancel() = withTextBook { book, scene ->
        val hadFade = prefs.contains(ReadAloudPrefs.SLEEP_FADE_OUT)
        val oldFade = prefs.getBoolean(ReadAloudPrefs.SLEEP_FADE_OUT, true)
        val oldFactory = ReadAloudService.streamVolumeControlFactory
        val oldFadeDuration = ReadAloudService.sleepTimerFadeDurationMillis
        val volume = RecordingVolumeControl(initialVolume = 12, maxVolume = 15)
        prefs.edit().putBoolean(ReadAloudPrefs.SLEEP_FADE_OUT, true).apply()
        instrumentation.runOnMainSync {
            ReadAloudService.streamVolumeControlFactory = { volume }
            ReadAloudService.sleepTimerFadeDurationMillis = 15_000L
        }
        useShortCountdowns { 8_000L }
        try {
            start(book)
            openTimer()
            click(By.text("15 minutes"))
            awaitState { it.sleepTimer == SleepTimer.FIFTEEN }

            awaitCondition(10_000) {
                ReadAloudService.state.value.status == SpeechStatus.PLAYING && volume.getVolume() < 12
            }
            val fadedSteps = volume.history.toList()
            assertTrue("Expected volume to step down during fade: $fadedSteps", fadedSteps.any { it < 12 })

            awaitState(15_000) { it.status == SpeechStatus.PAUSED && it.sleepTimer == SleepTimer.OFF }
            awaitCondition(5_000) { volume.getVolume() == 12 }

            // Cancelling mid-fade restores volume immediately while playback continues.
            volume.clearHistory()
            scene.onActivity { ReadAloudService.send(it, book.id, SpeechCommand.PLAY) }
            awaitState { it.status == SpeechStatus.PLAYING }
            scene.onActivity { ReadAloudService.setSleepTimer(it, book.id, SleepTimer.FIFTEEN) }
            awaitState { it.sleepTimer == SleepTimer.FIFTEEN }
            awaitCondition(10_000) { volume.getVolume() < 12 }
            scene.onActivity { ReadAloudService.setSleepTimer(it, book.id, SleepTimer.OFF) }
            awaitState { it.sleepTimer == SleepTimer.OFF && it.status == SpeechStatus.PLAYING }
            awaitCondition(3_000) { volume.getVolume() == 12 }

            // Toggling Fade out volume off mid-fade restores volume immediately while timer keeps running.
            scene.onActivity { ReadAloudService.setSleepTimer(it, book.id, SleepTimer.FIFTEEN) }
            awaitState { it.sleepTimer == SleepTimer.FIFTEEN }
            awaitCondition(10_000) { volume.getVolume() < 12 }
            scene.onActivity { ReadAloudService.setSleepFadeOut(it, book.id, false) }
            awaitCondition(3_000) { volume.getVolume() == 12 }
            assertEquals(SleepTimer.FIFTEEN, ReadAloudService.state.value.sleepTimer)
            assertEquals(SpeechStatus.PLAYING, ReadAloudService.state.value.status)
        } finally {
            instrumentation.runOnMainSync {
                ReadAloudService.streamVolumeControlFactory = oldFactory
                ReadAloudService.sleepTimerFadeDurationMillis = oldFadeDuration
            }
            prefs.edit().apply {
                if (hadFade) putBoolean(ReadAloudPrefs.SLEEP_FADE_OUT, oldFade) else remove(ReadAloudPrefs.SLEEP_FADE_OUT)
            }.apply()
        }
    }

    @Test fun smartResumeRewindsOneSentenceAfterLongPauseAndRespectsSkips() = withBook("txt", { file ->
        file.writeText((1..10).joinToString("\n\n") { section ->
            "Section $section opens with a long sentence about coastal lighthouses and ferry crossings along the quiet harbor bay. " +
                "Section $section continues with a second long sentence describing steady tides and wooden docks in morning mist. " +
                "Section $section closes with a third long sentence noting returning boats and lanterns glowing near the stone seawall."
        })
    }) { book, scene ->
        val hadSmart = prefs.contains(ReadAloudPrefs.SMART_RESUME)
        val oldSmart = prefs.getBoolean(ReadAloudPrefs.SMART_RESUME, false)
        val oldThreshold = ReadAloudService.smartResumePauseThresholdMillis
        prefs.edit().putBoolean(ReadAloudPrefs.SMART_RESUME, true).apply()
        instrumentation.runOnMainSync { ReadAloudService.smartResumePauseThresholdMillis = 1_200L }
        try {
            start(book)

            // Short pause (< 1.2s) keeps the same sentence.
            awaitState {
                it.status == SpeechStatus.PLAYING &&
                    it.passage?.text?.highlight?.contains("second long sentence") == true
            }
            scene.onActivity { ReadAloudService.send(it, book.id, SpeechCommand.PAUSE) }
            val shortPaused = awaitState { it.status == SpeechStatus.PAUSED }
            val shortPausedHighlight = requireNotNull(shortPaused.passage?.text?.highlight)
            Thread.sleep(250)
            scene.onActivity { ReadAloudService.send(it, book.id, SpeechCommand.PLAY) }
            awaitState {
                it.status == SpeechStatus.PLAYING && it.passage?.text?.highlight == shortPausedHighlight
            }

            // Long pause (>= 1.2s) rewinds to the previous sentence.
            awaitState {
                it.status == SpeechStatus.PLAYING &&
                    (it.passage?.text?.highlight?.contains("second long sentence") == true ||
                        it.passage?.text?.highlight?.contains("third long sentence") == true)
            }
            scene.onActivity { ReadAloudService.send(it, book.id, SpeechCommand.PAUSE) }
            val longPaused = awaitState { it.status == SpeechStatus.PAUSED }
            val expectedPrev = previousSentencePrefix(requireNotNull(longPaused.passage?.text?.highlight))
            Thread.sleep(1_500)
            scene.onActivity { ReadAloudService.send(it, book.id, SpeechCommand.PLAY) }
            awaitState {
                it.status == SpeechStatus.PLAYING &&
                    it.passage?.text?.highlight?.contains(expectedPrev) == true
            }

            // Manual sentence skip while paused clears pending smart rewind.
            awaitState {
                it.status == SpeechStatus.PLAYING &&
                    it.passage?.text?.highlight?.contains("second long sentence") == true
            }
            scene.onActivity { ReadAloudService.send(it, book.id, SpeechCommand.PAUSE) }
            val beforeSkip = awaitState { it.status == SpeechStatus.PAUSED }
            val beforeSkipHighlight = requireNotNull(beforeSkip.passage?.text?.highlight)
            scene.onActivity { ReadAloudService.send(it, book.id, SpeechCommand.NEXT_SENTENCE) }
            val skippedState = awaitState {
                it.status == SpeechStatus.PAUSED &&
                    it.passage?.text?.highlight != null &&
                    it.passage.text.highlight != beforeSkipHighlight
            }
            val skippedHighlight = requireNotNull(skippedState.passage?.text?.highlight)
            Thread.sleep(1_500)
            scene.onActivity { ReadAloudService.send(it, book.id, SpeechCommand.PLAY) }
            awaitState {
                it.status == SpeechStatus.PLAYING && it.passage?.text?.highlight == skippedHighlight
            }

            // Cold stop & restart after long pause also rewinds one sentence.
            awaitState {
                it.status == SpeechStatus.PLAYING &&
                    (it.passage?.text?.highlight?.contains("second long sentence") == true ||
                        it.passage?.text?.highlight?.contains("third long sentence") == true)
            }
            scene.onActivity { ReadAloudService.send(it, book.id, SpeechCommand.PAUSE) }
            val pausedCold = awaitState { it.status == SpeechStatus.PAUSED }
            val pausedColdHighlight = requireNotNull(pausedCold.passage?.text?.highlight)
            val tapLocator = pausedCold.passage
            val expectedColdPrev = previousSentencePrefix(pausedColdHighlight)
            scene.onActivity { ReadAloudService.send(it, book.id, SpeechCommand.STOP) }
            awaitState { it.status == SpeechStatus.IDLE }
            Thread.sleep(1_500)
            scene.onActivity { ReadAloudService.send(it, book.id, SpeechCommand.START) }
            awaitState {
                it.status == SpeechStatus.PLAYING &&
                    it.passage?.text?.highlight?.contains(expectedColdPrev) == true
            }

            // Explicit sentence tap (non-null locator START) does not rewind.
            scene.onActivity { ReadAloudService.send(it, book.id, SpeechCommand.STOP) }
            awaitState { it.status == SpeechStatus.IDLE }
            Thread.sleep(1_500)
            scene.onActivity { ReadAloudService.send(it, book.id, SpeechCommand.START, tapLocator) }
            awaitState {
                it.status == SpeechStatus.PLAYING && it.passage?.text?.highlight == pausedColdHighlight
            }
        } finally {
            instrumentation.runOnMainSync { ReadAloudService.smartResumePauseThresholdMillis = oldThreshold }
            prefs.edit().apply {
                if (hadSmart) putBoolean(ReadAloudPrefs.SMART_RESUME, oldSmart) else remove(ReadAloudPrefs.SMART_RESUME)
            }.apply()
        }
    }

    private fun previousSentencePrefix(highlight: String): String {
        val section = requireNotNull(Regex("Section (\\d+)").find(highlight)?.groupValues?.get(1)?.toIntOrNull()) {
            "Unexpected highlight: $highlight"
        }
        return when {
            highlight.contains("continues with a second long sentence") -> "Section $section opens"
            highlight.contains("closes with a third long sentence") -> "Section $section continues"
            section > 1 && highlight.contains("opens with a long sentence") -> "Section ${section - 1} closes"
            else -> error("No prior sentence for highlight: $highlight")
        }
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
                remove(ReadAloudPrefs.pausedAtKey(book.id))
            }.apply()
            runBlocking { app.library.removeFromShelf(setOf(book.id)) }
        }
    }

    private fun start(book: Book) {
        ReadAloudService.clearError()
        revealReaderControls(device)
        click(By.desc("Read aloud"))
        awaitState { it.bookId == book.id && it.status == SpeechStatus.PLAYING && it.passage != null }
    }

    private fun openTimer() {
        click(By.desc("Playback controls"))
        click(timerButton)
    }

    private fun click(selector: BySelector) {
        val end = SystemClock.elapsedRealtime() + 10_000
        while (true) {
            val target = requireNotNull(device.wait(Until.findObject(selector), (end - SystemClock.elapsedRealtime()).coerceAtLeast(500))) {
                "Missing $selector"
            }
            try {
                target.click()
                return
            } catch (stale: StaleObjectException) {
                if (SystemClock.elapsedRealtime() >= end) throw stale
            }
        }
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
            "word ${state.wordOffset}, timer ${state.sleepTimer}, highlight '${state.passage?.text?.highlight}'")
    }

    private fun awaitCondition(timeout: Long = 10_000, condition: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + timeout
        while (SystemClock.elapsedRealtime() < end) {
            if (condition()) return
            Thread.sleep(40)
        }
        error("Timed out waiting for condition")
    }

    private class RecordingVolumeControl(
        initialVolume: Int,
        override val maxVolume: Int,
        private val fixed: Boolean = false,
        override val minVolume: Int = 0,
    ) : StreamVolumeControl {
        @Volatile private var currentVolume = initialVolume
        val history = CopyOnWriteArrayList<Int>()
        override val isVolumeFixed: Boolean get() = fixed

        override fun getVolume(): Int = currentVolume

        override fun setVolume(volume: Int): Boolean {
            if (fixed) return false
            val clamped = volume.coerceIn(minVolume, maxVolume)
            currentVolume = clamped
            history += clamped
            return true
        }

        fun setExternalVolume(volume: Int) {
            currentVolume = volume.coerceIn(minVolume, maxVolume)
        }

        fun clearHistory() {
            history.clear()
        }
    }
}
